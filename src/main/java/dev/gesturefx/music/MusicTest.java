package dev.gesturefx.music;

import java.io.ByteArrayInputStream;
import java.io.File;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

/**
 * Offline check of the instruments (no sound card needed): renders a short song to a WAV file and prints levels, the
 * dominant pitch of single notes and the drum step count. Usage: MusicTest out.wav
 */
public final class MusicTest {
    private static float[] render(SynthEngine e, double seconds) {
        int frames = (int) (seconds * SynthEngine.RATE);
        float[] all = new float[frames * 2], blk = new float[1024];
        for (int done = 0; done < frames; ) {
            int n = Math.min(512, frames - done);
            e.render(blk, n);
            System.arraycopy(blk, 0, all, done * 2, n * 2);
            done += n;
        }
        return all;
    }

    /** Dominant frequency (Hz) of the left channel by autocorrelation. */
    private static double pitch(float[] x, int from, int len) {
        int best = 0;
        double bv = 0;
        for (int lag = 50; lag < 1000; lag++) {
            double s = 0;
            for (int i = 0; i + lag < len; i += 2) s += x[2 * (from + i)] * x[2 * (from + i + lag)];
            if (s > bv) { bv = s; best = lag; }
        }
        return SynthEngine.RATE / (double) best;
    }

    private static double rms(float[] x) {
        double sum = 0;
        for (float v : x) sum += v * v;
        return Math.sqrt(sum / x.length);
    }

    private static void stats(String name, float[] x) {
        double peak = 0, sum = 0;
        boolean nan = false;
        for (float v : x) { if (Float.isNaN(v) || Float.isInfinite(v)) nan = true; peak = Math.max(peak, Math.abs(v)); sum += v * v; }
        System.out.printf("%-26s peak %.2f  rms %.3f  %s%n", name, peak, Math.sqrt(sum / x.length), nan ? "NaN!" : "ok");
    }

    public static void main(String[] a) throws Exception {
        SynthEngine e = new SynthEngine();
        // 1. silence
        stats("idle", render(e, 0.3));
        // 2. single notes: the pitch must match the note
        for (int step : new int[] {0, 5, 7, 10}) {
            double hz = MusicStage.stepHz(step);
            e.setLead(new SynthEngine.Lead(new double[] {hz}, 0.9, 1.0, 0));
            render(e, 0.5);
            float[] x = render(e, 0.4);
            System.out.printf("note %-4s wanted %.1f Hz, measured %.1f Hz (the sub oscillator one octave down reads as half)%n", MusicStage.label(step), hz, pitch(x, 4000, 4096));
        }
        e.setLead(SynthEngine.Lead.OFF);
        render(e, 0.6);
        // 3. drums: a pattern at 120 BPM has 8 steps per second at level 3
        e.setDrums(5, 120);
        long s0 = e.stepSerial();
        float[] d = render(e, 4.0);
        stats("drums level 5", d);
        System.out.printf("steps in 4 s at 120 BPM: %d (expected ~32)%n", e.stepSerial() - s0);
        e.setDrums(0, 120);
        render(e, 1.0);
        // 3b. balance: loudness of the synth against every beat style (RMS over 6 s, after a warm-up)
        for (int style = 0; style < SynthEngine.STYLES.length; style++) {
            SynthEngine b = new SynthEngine();
            b.setGroove(style, 0);
            b.setDrums(3, 110);
            render(b, 1.0);
            double dRms = rms(render(b, 6.0));
            b.setDrums(5, 110);
            render(b, 1.0);
            double d5 = rms(render(b, 6.0));
            System.out.printf("style %-9s drums rms: level3 %.3f  level5 %.3f%n", SynthEngine.STYLES[style], dRms, d5);
        }
        for (int n = 1; n <= 4; n++) {
            SynthEngine b = new SynthEngine();
            double[] f = new double[n];
            for (int i = 0; i < n; i++) f[i] = MusicStage.stepHz(5 + new int[] {0, 1, 3, 5}[i]);
            b.setLead(new SynthEngine.Lead(f, 0.9, 0.6, 0));
            render(b, 1.0);
            System.out.printf("lead with %d notes rms %.3f%n", n, rms(render(b, 3.0)));
        }
        { // arpeggio: notes must change over time and stay quiet between them
            SynthEngine b = new SynthEngine();
            b.setDrums(0, 120);
            b.setLead(new SynthEngine.Lead(new double[] {MusicStage.stepHz(5), MusicStage.stepHz(6), MusicStage.stepHz(8)}, 0.9, 0.6, 0, true, 0.3, 0.7));
            render(b, 0.5);
            int changes = 0, last = -2;
            for (int i = 0; i < 40; i++) { render(b, 0.05); if (b.arpNote() != last) { changes++; last = b.arpNote(); } }
            System.out.println("arpeggio note changes in 2 s at 120 BPM: " + changes + " (expected ~8)");
        }
        { // fill: starts on request and ends by itself
            SynthEngine b = new SynthEngine();
            b.setDrums(3, 120);
            render(b, 1.0);
            b.fill();
            boolean saw = false;
            for (int i = 0; i < 40; i++) { render(b, 0.05); saw |= b.filling(); }
            System.out.println("fill started: " + saw + ", still filling after 2 s: " + b.filling());
        }
        // 4. the demo song: drums come in one layer at a time under a melody of chords
        SynthEngine s = new SynthEngine();
        int[][] melody = {{5, 1}, {7, 1}, {6, 1}, {5, 1}, {3, 2}, {4, 2}, {5, 3}, {7, 3}, {10, 1}, {8, 1}, {7, 2}, {5, 3}};
        java.io.ByteArrayOutputStream pcm = new java.io.ByteArrayOutputStream();
        float peak = 0;
        double t = 0, dt = 512.0 / SynthEngine.RATE;
        float[] blk = new float[1024];
        int total = (int) (24 * SynthEngine.RATE / 512);
        for (int b = 0; b < total; b++, t += dt) {
            int lvl = (int) Math.min(5, t / 3.0);
            s.setDrums(lvl, 100 + 20 * Math.min(1, t / 20));
            int k = (int) (t / 0.5) % melody.length;
            if (t < 1.5) s.setLead(SynthEngine.Lead.OFF);
            else {
                int[] m = melody[k];
                int n = m[1];
                double[] f = n == 1 ? new double[] {MusicStage.stepHz(m[0])} : n == 2 ? new double[] {MusicStage.stepHz(m[0]), MusicStage.stepHz(m[0] + 3)}
                    : new double[] {MusicStage.stepHz(m[0]), MusicStage.stepHz(m[0] + 1), MusicStage.stepHz(m[0] + 3)};
                s.setLead(new SynthEngine.Lead(f, 0.9, 0.35 + 0.6 * (0.5 + 0.5 * Math.sin(t * 0.7)), Math.sin(t * 0.5) * 0.5));
            }
            s.render(blk, 512);
            for (int i = 0; i < 1024; i++) {
                peak = Math.max(peak, Math.abs(blk[i]));
                int v = Math.round(Math.max(-1f, Math.min(1f, blk[i])) * 32767);
                pcm.write(v & 0xFF);
                pcm.write((v >> 8) & 0xFF);
            }
        }
        System.out.printf("demo song: peak %.2f%n", peak);
        if (a.length > 0) {
            byte[] bytes = pcm.toByteArray();
            AudioFormat fmt = new AudioFormat(SynthEngine.RATE, 16, 2, true, false);
            AudioSystem.write(new AudioInputStream(new ByteArrayInputStream(bytes), fmt, bytes.length / 4), AudioFileFormat.Type.WAVE, new File(a[0]));
            System.out.println("wrote " + a[0]);
        }
    }
}
