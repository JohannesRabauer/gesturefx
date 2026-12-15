package dev.gesturefx.music;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/**
 * A tiny software instrument, no samples and no libraries: a polyphonic lead synth (detuned band-limited saws + sub,
 * low-pass filter, ping-pong delay) and a drum machine with a 16-step sequencer (kick, snare, hats, clap, bass). The
 * game loop only sets a few volatile controls; everything audible is generated on the audio thread (or by
 * {@link #render} when testing offline), so a slow frame never makes a click.
 */
public final class SynthEngine implements AutoCloseable {
    public static final int RATE = 44100;
    public static final int MAX_VOICES = 4;
    /** Layers of the drum machine, in the order the fingers switch them on. */
    public static final String[] LAYERS = {"KICK", "SNARE", "HATS", "CLAP + OPEN HAT", "BASS"};

    /** What the lead synth should play right now (immutable snapshot, replaced as a whole). */
    public record Lead(double[] freq, double gain, double bright, double pan) {
        public static final Lead OFF = new Lead(new double[0], 0, 0.5, 0);
    }

    private volatile Lead lead = Lead.OFF;
    private volatile int level;          // 0 = drums stopped, 1..5 = layers on
    private volatile double bpm = 100;
    private volatile double bassHz = 55;
    private volatile int step = -1;      // current 16th step for the visuals, -1 when stopped
    private volatile long stepSerial;    // counts steps, so a repeated step number is still seen as new
    private final float volume = (float) Double.parseDouble(System.getProperty("gesturefx.volume", "0.8"));

    private SourceDataLine line;
    private Thread thread;
    private volatile boolean running;
    private String error;

    // ---- control (any thread)
    public void setLead(Lead l) { lead = l == null ? Lead.OFF : l; }
    public void setDrums(int level, double bpm) { this.level = Math.max(0, Math.min(5, level)); this.bpm = Math.max(50, Math.min(180, bpm)); }
    public void setBassHz(double hz) { bassHz = hz; }
    public int step() { return step; }
    public long stepSerial() { return stepSerial; }
    public int level() { return level; }
    public double bpm() { return bpm; }
    public String error() { return error; }
    public boolean isRunning() { return running; }

    /** Opens the default audio output. @return false (and {@link #error()}) when there is none. */
    public synchronized boolean start() {
        if (running) return true;
        try {
            AudioFormat fmt = new AudioFormat(RATE, 16, 2, true, false);
            line = AudioSystem.getSourceDataLine(fmt);
            line.open(fmt, RATE / 10 * 4); // ~100 ms ring buffer: the controls are heard within about that time
            line.start();
        } catch (LineUnavailableException | IllegalArgumentException | SecurityException e) {
            error = "NO AUDIO OUTPUT";
            return false;
        }
        running = true;
        thread = new Thread(this::run, "gesturefx-audio");
        thread.setDaemon(true);
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
        return true;
    }

    @Override
    public synchronized void close() {
        running = false;
        if (thread != null) {
            try { thread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            thread = null;
        }
        if (line != null) {
            line.stop();
            line.close();
            line = null;
        }
    }

    private void run() {
        final int frames = 512;
        float[] mix = new float[frames * 2];
        byte[] out = new byte[frames * 4];
        while (running) {
            render(mix, frames);
            for (int i = 0; i < frames * 2; i++) {
                int v = Math.round(Math.max(-1f, Math.min(1f, mix[i])) * 32767);
                out[2 * i] = (byte) v;
                out[2 * i + 1] = (byte) (v >> 8);
            }
            line.write(out, 0, out.length); // blocks until there is room: this paces the thread
        }
    }

    // ================================================================== DSP (audio thread)

    private static final class Voice {
        double f, ph1, ph2, ph3, gain, lp1, lp2;
    }

    private static final class Drum {
        int type; // 0 kick, 1 snare, 2 closed hat, 3 open hat, 4 clap, 5 bass
        double age, vel, hz, ph, lp, hp;
        boolean on;
    }

    private final Voice[] voices = new Voice[MAX_VOICES];
    private final Drum[] drums = new Drum[20];
    private int drumNext;
    private final float[] delayL = new float[(int) (RATE * 0.31)], delayR = new float[(int) (RATE * 0.47)];
    private int dl, dr;
    private double fbL, fbR;
    private double cutoff = 1500, panNow;
    private long seed = 0x9E3779B97F4A7C15L;
    private double nextStepIn;   // samples until the next 16th
    private int seq;
    private double clock;
    private double leadMeter;

    {
        for (int i = 0; i < MAX_VOICES; i++) voices[i] = new Voice();
        for (int i = 0; i < drums.length; i++) drums[i] = new Drum();
    }

    private double noise() {
        seed ^= seed << 13;
        seed ^= seed >>> 7;
        seed ^= seed << 17;
        return (seed >> 11) * (1.0 / (1L << 52));
    }

    /** Renders {@code frames} stereo frames of interleaved floats into out (also used by the offline test). */
    public void render(float[] out, int frames) {
        final Lead l = lead;
        final int lvl = level;
        final double stepLen = RATE * 60.0 / bpm / 4.0;
        final double targetCut = 450 + 5200 * l.bright() * l.bright();
        final double aUp = 1 - Math.exp(-1.0 / (RATE * 0.012)), aDown = 1 - Math.exp(-1.0 / (RATE * 0.18));
        final double glide = 1 - Math.exp(-1.0 / (RATE * 0.014));
        final double cutA = 1 - Math.exp(-1.0 / (RATE * 0.03));
        for (int n = 0; n < frames; n++) {
            // ---- sequencer
            if (lvl > 0) {
                if (nextStepIn <= 0) {
                    fire(seq, lvl);
                    step = seq;
                    stepSerial++;
                    seq = (seq + 1) & 15;
                    nextStepIn += stepLen;
                }
                nextStepIn -= 1;
            } else {
                seq = 0;
                nextStepIn = 0;
                step = -1;
            }

            // ---- lead
            cutoff += (targetCut - cutoff) * cutA;
            panNow += (l.pan() - panNow) * cutA;
            double fk = 2 * Math.sin(Math.PI * Math.min(0.45, cutoff / RATE));
            double lead = 0;
            for (int v = 0; v < MAX_VOICES; v++) {
                Voice vo = voices[v];
                boolean on = v < l.freq().length && l.gain() > 0;
                double tg = on ? l.gain() / Math.sqrt(Math.max(1, l.freq().length)) : 0;
                vo.gain += (tg - vo.gain) * (tg > vo.gain ? aUp : aDown);
                if (vo.gain < 1e-5 && !on) continue;
                if (on) {
                    double tf = l.freq()[v];
                    vo.f = vo.f <= 0 ? tf : vo.f + (tf - vo.f) * glide;
                }
                double dt1 = vo.f / RATE, dt2 = vo.f * 1.0045 / RATE;
                vo.ph1 += dt1; if (vo.ph1 >= 1) vo.ph1 -= 1;
                vo.ph2 += dt2; if (vo.ph2 >= 1) vo.ph2 -= 1;
                vo.ph3 += dt1 * 0.5; if (vo.ph3 >= 1) vo.ph3 -= 1;
                double s = saw(vo.ph1, dt1) + 0.8 * saw(vo.ph2, dt2) + 0.5 * Math.sin(2 * Math.PI * vo.ph3);
                // state-variable low pass
                vo.lp1 += fk * vo.lp2;
                double hp = s - vo.lp1 - 0.45 * vo.lp2;
                vo.lp2 += fk * hp;
                lead += vo.lp1 * vo.gain * 0.5;
            }
            leadMeter = Math.max(Math.abs(lead), leadMeter * 0.9995);
            double pl = Math.cos((panNow + 1) * Math.PI / 4), pr = Math.sin((panNow + 1) * Math.PI / 4);
            double ll = lead * pl, lr = lead * pr;

            // ---- delay on the lead
            double wl = delayL[dl], wr = delayR[dr];
            fbL += (wr - fbL) * 0.35; // dark repeats, cross-fed: ping-pong
            fbR += (wl - fbR) * 0.35;
            delayL[dl] = (float) (ll * 0.6 + fbL * 0.42);
            delayR[dr] = (float) (lr * 0.6 + fbR * 0.42);
            if (++dl >= delayL.length) dl = 0;
            if (++dr >= delayR.length) dr = 0;
            double oL = ll + wl * 0.35, oR = lr + wr * 0.35;

            // ---- drums
            double d = 0;
            for (Drum dr2 : drums) if (dr2.on) d += drum(dr2);
            oL += d * 0.9;
            oR += d * 0.9;

            out[2 * n] = (float) Math.tanh(oL * volume * 0.8);
            out[2 * n + 1] = (float) Math.tanh(oR * volume * 0.8);
        }
        clock += frames / (double) RATE;
    }

    private static double saw(double p, double dt) { // PolyBLEP saw: no harsh aliasing
        double v = 2 * p - 1;
        if (p < dt) { double t = p / dt; v -= t + t - t * t - 1; }
        else if (p > 1 - dt) { double t = (p - 1) / dt; v -= t * t + t + t + 1; }
        return v;
    }

    private void trig(int type, double vel, double hz) {
        Drum d = drums[drumNext];
        drumNext = (drumNext + 1) % drums.length;
        d.type = type; d.vel = vel; d.hz = hz; d.age = 0; d.ph = 0; d.lp = 0; d.hp = 0; d.on = true;
    }

    /** The pattern: which layer plays on which of the 16 steps (a classic minor-key groove). */
    private void fire(int s, int lvl) {
        boolean beat = s % 4 == 0;
        if (lvl >= 1 && (s == 0 || s == 8 || (lvl >= 4 && s == 10) || (lvl >= 5 && s == 6))) trig(0, beat ? 1.0 : 0.8, 0);
        if (lvl >= 2 && (s == 4 || s == 12)) trig(1, 0.9, 0);
        if (lvl >= 3 && s % 2 == 0) trig(2, s % 4 == 2 ? 0.65 : 0.4, 0);
        if (lvl >= 4 && s == 14) trig(3, 0.55, 0);
        if (lvl >= 4 && (s == 4 || s == 12)) trig(4, 0.6, 0);
        if (lvl >= 5) {
            double r = bassHz;
            switch (s) {
                case 0 -> trig(5, 0.95, r);
                case 3 -> trig(5, 0.7, r);
                case 6 -> trig(5, 0.75, r * 1.5);
                case 8 -> trig(5, 0.9, r);
                case 10 -> trig(5, 0.7, r * 1.189);
                case 14 -> trig(5, 0.75, r * 1.335);
                default -> { }
            }
        }
    }

    private double drum(Drum d) {
        double t = d.age / RATE;
        d.age++;
        double s;
        switch (d.type) {
            case 0 -> { // kick: sine falling from 160 to 48 Hz
                if (t > 0.45) { d.on = false; return 0; }
                double f = 48 + 112 * Math.exp(-t * 28);
                d.ph += f / RATE;
                s = Math.sin(2 * Math.PI * d.ph) * Math.exp(-t * 7.5) * 1.15 + (t < 0.004 ? noise() * 0.4 : 0);
            }
            case 1 -> { // snare: body + band-passed noise
                if (t > 0.28) { d.on = false; return 0; }
                d.ph += 185.0 / RATE;
                double n = noise();
                d.hp += 0.55 * (n - d.hp); // crude high-pass of the noise
                s = Math.sin(2 * Math.PI * d.ph) * Math.exp(-t * 24) * 0.55 + (n - d.hp) * Math.exp(-t * 16) * 0.95;
            }
            case 2, 3 -> { // hats: high-passed noise
                double dec = d.type == 2 ? 55 : 11;
                if (t > (d.type == 2 ? 0.12 : 0.5)) { d.on = false; return 0; }
                double n = noise();
                d.hp += 0.82 * (n - d.hp);
                s = (n - d.hp) * Math.exp(-t * dec) * 0.55;
            }
            case 4 -> { // clap: three quick noise bursts then a tail
                if (t > 0.3) { d.on = false; return 0; }
                double n = noise();
                d.hp += 0.6 * (n - d.hp);
                double env = (t % 0.011 < 0.006 && t < 0.033) ? 1 : 0;
                env = env * Math.exp(-(t % 0.011) * 120) + Math.exp(-t * 20) * 0.45;
                s = (n - d.hp) * env * 0.8;
            }
            default -> { // bass: sine + a little saw, plucked
                if (t > 0.34) { d.on = false; return 0; }
                d.ph += d.hz / RATE;
                if (d.ph >= 1) d.ph -= 1;
                s = (Math.sin(2 * Math.PI * d.ph) + 0.25 * (2 * d.ph - 1)) * Math.exp(-t * 6.5) * 0.85;
            }
        }
        return s * d.vel;
    }
}
