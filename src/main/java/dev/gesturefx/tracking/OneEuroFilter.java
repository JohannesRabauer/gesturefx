package dev.gesturefx.tracking;

/**
 * One Euro filter (Casiez, Roussel, Vogel; CHI 2012): a low-pass whose cutoff rises with the signal's speed, so it
 * steadies jitter at rest and adds little lag on fast moves. Time-step aware (uses the real frame {@code dt}).
 * <p>
 * Speed is measured in units of {@code scale} per second, so {@code beta} does not depend on the absolute size of the
 * signal (pass the hand size / face width as the scale to make the filter independent of camera distance).
 */
public final class OneEuroFilter {
    private final double minCutoff, beta, dCutoff;
    private double xHat, dxHat;
    private boolean primed;

    /** @param minCutoff Hz; lower = steadier at rest. @param beta cutoff gain per (scale unit / s). @param dCutoff Hz for the speed estimate */
    public OneEuroFilter(double minCutoff, double beta, double dCutoff) {
        this.minCutoff = minCutoff;
        this.beta = beta;
        this.dCutoff = dCutoff;
    }

    public void reset() { primed = false; }

    private static double alpha(double cutoff, double dt) {
        double tau = 1 / (2 * Math.PI * cutoff);
        return 1 / (1 + tau / dt);
    }

    public double filter(double x, double dt, double scale) {
        dt = Math.max(1e-3, Math.min(0.25, dt));
        if (!primed) {
            primed = true;
            xHat = x;
            dxHat = 0;
            return x;
        }
        double dx = (x - xHat) / dt / Math.max(1e-9, scale);
        dxHat += alpha(dCutoff, dt) * (dx - dxHat);
        double cutoff = minCutoff + beta * Math.abs(dxHat);
        xHat += alpha(cutoff, dt) * (x - xHat);
        return xHat;
    }

    /** A bank of independent filters for an array of coordinates, filtered in place. */
    public static final class Bank {
        private final OneEuroFilter[] f;

        public Bank(int n, double minCutoff, double beta, double dCutoff) {
            f = new OneEuroFilter[n];
            for (int i = 0; i < n; i++) f[i] = new OneEuroFilter(minCutoff, beta, dCutoff);
        }

        public void reset() { for (OneEuroFilter e : f) e.reset(); }

        public void apply(double[] v, double dt, double scale) {
            for (int i = 0; i < f.length; i++) v[i] = f[i].filter(v[i], dt, scale);
        }
    }
}
