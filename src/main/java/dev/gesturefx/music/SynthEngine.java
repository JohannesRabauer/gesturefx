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
    public static final String[] LAYERS = {"KICK", "SNARE", "HATS", "CLAP + PERC", "BASS"};
    /** Beat styles: the left hand picks one by its sideways position. */
    public static final String[] STYLES = {"HOUSE", "BOOM BAP", "BREAK", "TRAP"};

    // 16 steps per row: x = strong, o = medium, g = ghost note. Rows: kick, snare, closed hat, open hat, clap, perc.
    private static final String[][] PAT = {
        {"x...x...x...x...", "....x.......x...", "g.o.g.o.g.o.g.o.", "..x...x...x...x.", "....x.......x...", "..g...o...g..o.."},
        {"x......o..x.....", "....x.......x...", "x.o.x.o.x.o.x.o.", "..............x.", "....o.......o...", ".....g.g....g..g"},
        {"x.........x.....", "....x..g.g..x..g", "xoxoxoxoxoxoxoxo", "......x.......x.", "....x.......x...", "..g..g..g..g..g."},
        {"x.....x...xx....", "........x.......", "xoxoxoxoxoxoxxxx", "..............x.", "........x.......", "...g.......g...."}};
    // bass notes per style as frequency ratios of the tonic (0 = rest) and their decay speed (high = short pluck)
    private static final double[][] BASS = {
        {0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1.5, 0, 0, 0, 1.335, 0},
        {1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1.189, 0, 0, 0, 1.335, 0},
        {1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1.335, 0, 0},
        {1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1.189, 0, 0, 0, 0, 0}};
    private static final double[] BASS_DEC = {9, 6, 7, 3.2};

    /**
     * What the lead synth should play right now (immutable snapshot, replaced as a whole). With {@code arp} the
     * frequencies are played one after the other in time with the beat instead of together.
     */
    public record Lead(double[] freq, double gain, double bright, double pan, boolean arp, double vibrato, double echo) {
        public Lead(double[] freq, double gain, double bright, double pan) { this(freq, gain, bright, pan, false, 0, 0.4); }
        public static final Lead OFF = new Lead(new double[0], 0, 0.5, 0);
    }

    private volatile Lead lead = Lead.OFF;
    private volatile int level;          // 0 = drums stopped, 1..5 = layers on
    private volatile double bpm = 100;
    private volatile double bassHz = 55;
    private volatile int style;
    private volatile double swing;       // 0..1
    private volatile boolean fillReq;
    private volatile boolean filling;
    private volatile int arpNote = -1;   // index of the arpeggio note that sounds now, for the visuals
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
    public void setGroove(int style, double swing) { this.style = Math.max(0, Math.min(STYLES.length - 1, style)); this.swing = Math.max(0, Math.min(1, swing)); }
    /** Plays a drum fill (a short snare/tom roll and a crash) at the next 16th. */
    public void fill() { if (level > 0) fillReq = true; }
    public boolean filling() { return filling; }
    public int style() { return style; }
    public int arpNote() { return arpNote; }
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
        double age, vel, hz, ph, lp, hp, dec;
        boolean on;
    }

    private final Voice[] voices = new Voice[MAX_VOICES];
    private final Drum[] drums = new Drum[32];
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
    private int bar, fillCount, arpIdx;
    private boolean crashNext, arpTrig;
    private double arpClock, arpGate, arpF, lfo, duck;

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

    /** Master mix: the lead is scaled down and the drum bus up so that a beat is as present as the synth. */
    private static final double LEAD_GAIN = Double.parseDouble(System.getProperty("gesturefx.leadGain", "0.38"));
    private static final double DRUM_GAIN = Double.parseDouble(System.getProperty("gesturefx.drumGain", "2.8"));

    /** Renders {@code frames} stereo frames of interleaved floats into out (also used by the offline test). */
    public void render(float[] out, int frames) {
        final Lead l = lead;
        final int lvl = level;
        final double bpmNow = bpm;
        final double stepLen = RATE * 60.0 / bpmNow / 4.0;
        final double sw = swing * 0.33;
        final int div = bpmNow <= 105 ? 1 : 2; // arpeggio speed: 16ths when slow, 8ths when fast
        final double targetCut = 450 + 5200 * l.bright() * l.bright();
        final double aUp = 1 - Math.exp(-1.0 / (RATE * 0.012)), aDown = 1 - Math.exp(-1.0 / (RATE * 0.18)), aFast = 1 - Math.exp(-1.0 / (RATE * 0.05));
        final double glide = 1 - Math.exp(-1.0 / (RATE * 0.014));
        final double cutA = 1 - Math.exp(-1.0 / (RATE * 0.03));
        final boolean arpMode = l.arp() && l.freq().length > 0 && l.gain() > 0;
        final double wet = 0.15 + 0.5 * l.echo();
        for (int n = 0; n < frames; n++) {
            // ---- sequencer
            if (lvl > 0) {
                if (nextStepIn <= 0) {
                    if (fillReq && !filling) { fillReq = false; filling = true; fillCount = 0; }
                    if (crashNext) { crashNext = false; trig(7, 0.9, 0, 3); trig(0, 1.0, 0, 0); }
                    if (filling) {
                        fireFill(fillCount++);
                        if (fillCount >= 6) { filling = false; crashNext = true; }
                    } else {
                        fire(seq, lvl);
                    }
                    if (seq % div == 0) arpTrig = true;
                    step = seq;
                    stepSerial++;
                    nextStepIn += stepLen * (1 + (seq % 2 == 0 ? sw : -sw)); // swing: the off-beat 16ths come late
                    seq = (seq + 1) & 15;
                    if (seq == 0) bar++;
                }
                nextStepIn -= 1;
            } else {
                seq = 0;
                bar = 0;
                nextStepIn = 0;
                step = -1;
                filling = false;
                fillReq = false;
                crashNext = false;
            }

            // ---- arpeggio clock (on its own when no beat is running)
            if (arpMode) {
                if (lvl <= 0) {
                    arpClock -= 1;
                    if (arpClock <= 0) { arpTrig = true; arpClock += stepLen * div; }
                }
                if (arpTrig) {
                    arpIdx = (arpIdx + 1) % l.freq().length;
                    arpF = l.freq()[arpIdx];
                    arpNote = arpIdx;
                    arpGate = stepLen * div * 0.62;
                    voices[0].gain *= 0.2; // re-articulate
                    voices[0].f = arpF;
                }
                arpTrig = false;
                if (arpGate > 0) arpGate -= 1;
            } else {
                arpTrig = false;
                arpGate = 0;
                arpClock = 0;
                arpNote = -1;
            }

            // ---- lead
            cutoff += (targetCut - cutoff) * cutA;
            panNow += (l.pan() - panNow) * cutA;
            double fk = 2 * Math.sin(Math.PI * Math.min(0.45, cutoff / RATE));
            lfo += 2 * Math.PI * 5.6 / RATE;
            if (lfo > 2 * Math.PI) lfo -= 2 * Math.PI;
            double vib = l.vibrato() > 0.001 ? Math.pow(2, l.vibrato() * Math.sin(lfo) / 12) : 1;
            duck *= 0.99985; // about 150 ms to recover
            double lead = 0;
            for (int v = 0; v < MAX_VOICES; v++) {
                Voice vo = voices[v];
                boolean on = arpMode ? (v == 0 && arpGate > 0) : (v < l.freq().length && l.gain() > 0);
                double tg = on ? l.gain() / (arpMode ? 1 : Math.sqrt(Math.max(1, l.freq().length))) : 0;
                vo.gain += (tg - vo.gain) * (tg > vo.gain ? aUp : (arpMode ? aFast : aDown));
                if (vo.gain < 1e-5 && !on) continue;
                if (on && !arpMode) {
                    double tf = l.freq()[v];
                    vo.f = vo.f <= 0 ? tf : vo.f + (tf - vo.f) * glide;
                }
                double f = vo.f * vib;
                double dt1 = f / RATE, dt2 = f * 1.0045 / RATE;
                vo.ph1 += dt1; if (vo.ph1 >= 1) vo.ph1 -= 1;
                vo.ph2 += dt2; if (vo.ph2 >= 1) vo.ph2 -= 1;
                vo.ph3 += dt1 * 0.5; if (vo.ph3 >= 1) vo.ph3 -= 1;
                double s = saw(vo.ph1, dt1) + 0.8 * saw(vo.ph2, dt2) + 0.5 * Math.sin(2 * Math.PI * vo.ph3);
                // state-variable low pass
                vo.lp1 += fk * vo.lp2;
                double hp = s - vo.lp1 - 0.45 * vo.lp2;
                vo.lp2 += fk * hp;
                lead += vo.lp1 * vo.gain * LEAD_GAIN;
            }
            lead *= 1 - 0.35 * duck;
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
            double oL = ll + wl * wet, oR = lr + wr * wet;

            // ---- drums
            double d = 0;
            for (Drum dr2 : drums) if (dr2.on) d += drum(dr2);
            oL += d * DRUM_GAIN;
            oR += d * DRUM_GAIN;

            out[2 * n] = (float) Math.tanh(oL * volume);
            out[2 * n + 1] = (float) Math.tanh(oR * volume);
        }
        clock += frames / (double) RATE;
    }

    private static double saw(double p, double dt) { // PolyBLEP saw: no harsh aliasing
        double v = 2 * p - 1;
        if (p < dt) { double t = p / dt; v -= t + t - t * t - 1; }
        else if (p > 1 - dt) { double t = (p - 1) / dt; v -= t * t + t + t + 1; }
        return v;
    }

    private void trig(int type, double vel, double hz, double dec) {
        Drum d = drums[drumNext];
        drumNext = (drumNext + 1) % drums.length;
        if (type == 0) duck = 1; // the synth ducks under every kick so that the beat cuts through
        d.type = type; d.vel = vel; d.hz = hz; d.dec = dec; d.age = 0; d.ph = 0; d.lp = 0; d.hp = 0; d.on = true;
    }

    private static double weight(char c) { return c == 'x' ? 1.0 : c == 'o' ? 0.55 : c == 'g' ? 0.28 : 0; }

    /** One step of the groove of the current style; the layers come in with the level. */
    private void fire(int s, int lvl) {
        String[] p = PAT[style];
        int st = style;
        double h = 0.9 + 0.1 * (0.5 + 0.5 * noise()); // a little human variation
        boolean lastBar = (bar & 3) == 3;
        double w;
        if ((w = weight(p[0].charAt(s))) > 0 && lvl >= 1) trig(0, w * (0.85 + 0.15 * w) * h, 0, 0);
        if (lvl >= 1 && lastBar && s == 11 && st != 3) trig(0, 0.7, 0, 0);
        if ((w = weight(p[1].charAt(s))) > 0 && lvl >= 2) trig(1, 0.9 * Math.max(w, 0.45) * h, 0, 0);
        if (lvl >= 2 && lastBar && (s == 14 || s == 15)) trig(1, 0.45 + 0.15 * (s - 14), 0, 0);
        if ((w = weight(p[2].charAt(s))) > 0 && lvl >= 3) trig(2, 0.7 * w * h, 0, 0);
        if (lvl >= 4) {
            if ((w = weight(p[3].charAt(s))) > 0) trig(3, 0.6 * w * h, 0, 0);
            if ((w = weight(p[4].charAt(s))) > 0) trig(4, 0.65 * Math.max(w, 0.5) * h, 0, 0);
            if ((w = weight(p[5].charAt(s))) > 0) trig(8, 0.9 * w * h, 0, 0);
            if (s == 0 && (bar & 3) == 0) trig(7, 0.5, 0, 3.5);
        }
        double r = BASS[st][s];
        if (lvl >= 5 && r > 0) trig(5, (s == 0 ? 0.95 : 0.8) * h, bassHz * r, BASS_DEC[st]);
    }

    /** The fill: a snare roll that grows, then two toms; a crash follows on the next step. */
    private void fireFill(int c) {
        switch (c) {
            case 0 -> trig(1, 0.5, 0, 0);
            case 1 -> trig(1, 0.6, 0, 0);
            case 2 -> trig(1, 0.75, 0, 0);
            case 3 -> { trig(1, 0.85, 0, 0); trig(6, 0.7, 230, 0); }
            case 4 -> trig(6, 0.95, 175, 0);
            default -> trig(6, 1.0, 130, 0);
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
            case 6 -> { // tom
                if (t > 0.4) { d.on = false; return 0; }
                d.ph += d.hz * (0.72 + 0.28 * Math.exp(-t * 14)) / RATE;
                s = Math.sin(2 * Math.PI * d.ph) * Math.exp(-t * 8) * 1.0 + (t < 0.01 ? noise() * 0.25 : 0);
            }
            case 7 -> { // crash: bright noise with a long tail
                if (t > 1.6) { d.on = false; return 0; }
                double n = noise();
                d.hp += 0.62 * (n - d.hp);
                s = (n - d.hp) * Math.exp(-t * d.dec) * 0.75;
            }
            case 8 -> { // perc: a short woody tick
                if (t > 0.1) { d.on = false; return 0; }
                d.ph += 1480.0 / RATE;
                s = Math.sin(2 * Math.PI * d.ph) * Math.exp(-t * 55) * 0.55;
            }
            default -> { // bass: sine + a little saw, plucked (long and round for the trap style)
                if (t > 5.0 / d.dec) { d.on = false; return 0; }
                d.ph += d.hz / RATE;
                if (d.ph >= 1) d.ph -= 1;
                s = (Math.sin(2 * Math.PI * d.ph) + 0.25 * (2 * d.ph - 1)) * Math.exp(-t * d.dec) * 0.95;
            }
        }
        return s * d.vel;
    }
}
