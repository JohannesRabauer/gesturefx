package dev.gesturefx.gesture;

/**
 * Leaky-integrator debounce. Each gesture accumulates evidence while it is seen (reaching 1.0 after {@code riseSeconds})
 * and loses it while it is not (empty after {@code fallSeconds}). A gesture becomes active at 1.0 and stays active until
 * its evidence drops below 0.35. So a mis-detection that lasts a fraction of a second never fires, and a short
 * tracking dropout never switches an effect off.
 */
public final class GestureStabilizer {
    private static final double ENTER = 1.0, EXIT = 0.35;

    private final double rise, fall;
    private final double[] score = new double[Gesture.values().length];
    private Gesture active = Gesture.NONE;
    private double held;
    private boolean justActivated;

    public GestureStabilizer(double riseSeconds, double fallSeconds) {
        this.rise = riseSeconds;
        this.fall = fallSeconds;
    }

    public void update(Gesture raw, double dt) {
        justActivated = false;
        for (Gesture g : Gesture.values()) {
            if (g == Gesture.NONE) continue;
            int i = g.ordinal();
            score[i] = g == raw ? Math.min(1.25, score[i] + dt / rise) : Math.max(0, score[i] - dt / fall);
        }
        if (active != Gesture.NONE && score[active.ordinal()] < EXIT) {
            active = Gesture.NONE;
            held = 0;
        }
        Gesture best = Gesture.NONE;
        double bestScore = ENTER;
        for (Gesture g : Gesture.values()) {
            if (g == Gesture.NONE || g == active) continue;
            if (score[g.ordinal()] >= bestScore) {
                best = g;
                bestScore = score[g.ordinal()];
            }
        }
        if (best != Gesture.NONE && (active == Gesture.NONE || score[best.ordinal()] > score[active.ordinal()])) {
            active = best;
            held = 0;
            justActivated = true;
        }
        if (active != Gesture.NONE) held += dt;
    }

    public Gesture active() { return active; }

    public double heldSeconds() { return held; }

    public boolean justActivated() { return justActivated; }
}
