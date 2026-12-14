package dev.gesturefx;

import dev.gesturefx.tracking.OneEuroFilter;
import dev.gesturefx.tracking.Smoothing;
import java.util.Random;

/**
 * Synthetic check of the landmark smoothing (no camera): jitter at rest and lag on moves, with and without the filter.
 * Usage: SmoothTest [fps] [noise as fraction of size]   (honours -Dgesturefx.smooth.* flags)
 */
public final class SmoothTest {
    static double minC = Smoothing.HAND_MIN_CUTOFF, beta = Smoothing.HAND_BETA, dC = Smoothing.D_CUTOFF;

    public static void main(String[] a) {
        double fps = a.length > 0 ? Double.parseDouble(a[0]) : 30;
        double noise = a.length > 1 ? Double.parseDouble(a[1]) : 0.015;
        double dt = 1 / fps;
        System.out.printf("minCutoff=%.2f Hz  beta=%.2f  dCutoff=%.2f Hz  fps=%.0f  noise sigma=%.1f%% of size%n", minC, beta, dC, fps, noise * 100);
        for (double size : new double[] {40, 100, 250}) {
            Random r = new Random(1);
            OneEuroFilter f = new OneEuroFilter(minC, beta, dC);
            int n = 3000;
            double s1 = 0, s2 = 0, o1 = 0, o2 = 0;
            for (int i = 0; i < n; i++) {
                double raw = 500 + r.nextGaussian() * noise * size;
                double out = f.filter(raw, dt, size);
                if (i >= 100) { s1 += (raw - 500) * (raw - 500); s2 += (out - 500) * (out - 500); }
            }
            double sr = Math.sqrt(s1 / (n - 100)) / size * 100, sf = Math.sqrt(s2 / (n - 100)) / size * 100;
            System.out.printf("size %3.0f px: rest jitter std raw %.2f%% -> filtered %.2f%% of size (%.0f%% less)%n", size, sr, sf, 100 * (1 - sf / sr));
        }
        System.out.println("lag on a constant-speed ramp, noise-free steady state (frames; raw = 0), size 100 px:");
        for (double v : new double[] {0.1, 0.3, 1, 2, 4, 8}) {
            OneEuroFilter f = new OneEuroFilter(minC, beta, dC);
            double size = 100, x = 0, out = 0;
            for (int i = 0; i < 300; i++) { x = i * v * size * dt; out = f.filter(x, dt, size); }
            double lagPx = x - out;
            System.out.printf("  speed %.1f sizes/s (%.0f px/s): lag %.2f frames = %.1f ms (%.1f px)%n", v, v * size, lagPx / (v * size * dt), lagPx / (v * size) * 1000, lagPx);
        }
        System.out.println("sine, amplitude 1 size, size 100 px, noisy: phase delay (frames) / amplitude kept");
        for (double hz : new double[] {0.25, 0.5, 1, 2}) {
            Random r = new Random(2);
            OneEuroFilter f = new OneEuroFilter(minC, beta, dC);
            int n = (int) (fps * 40);
            double size = 100;
            double[] truth = new double[n], out = new double[n];
            for (int i = 0; i < n; i++) {
                truth[i] = 100 * Math.sin(2 * Math.PI * hz * i * dt);
                out[i] = f.filter(truth[i] + r.nextGaussian() * noise * size, dt, size);
            }
            int best = 0; double bestErr = 1e18;
            for (int d = 0; d <= 15; d++) {
                double e = 0;
                for (int i = 100; i < n; i++) e += (out[i] - truth[i - d]) * (out[i] - truth[i - d]);
                if (e < bestErr) { bestErr = e; best = d; }
            }
            double mx = 0;
            for (int i = 100; i < n; i++) mx = Math.max(mx, Math.abs(out[i]));
            System.out.printf("  %.2f Hz: delay ~%d frames (%.0f ms), amplitude %.0f%%, rms error vs truth %.2f%% of size%n", hz, best, best * dt * 1000, mx, Math.sqrt(bestErr / (n - 100)));
        }
    }
}
