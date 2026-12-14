package dev.gesturefx.tracking;

/** One tracked face: detector box + 5 keypoints, 478-point mesh (incl. irises), emotion probabilities. */
public final class Face {
    public static final String[] EMOTIONS = {"ANGRY", "DISGUST", "FEAR", "HAPPY", "NEUTRAL", "SAD", "SURPRISE"};

    public double bx, by, bw, bh;
    public final double[] kx = new double[5], ky = new double[5]; // right eye, left eye, nose, mouth R, mouth L
    public float detScore;

    // tracker bookkeeping
    boolean trackOk, needEmotion;
    int strikes;

    public boolean hasMesh;
    public float meshScore;
    public final double[] x = new double[478], y = new double[478], z = new double[478]; // frame pixels

    /** Softmax over EMOTIONS (raw, unsmoothed). */
    public final float[] emotion = new float[7];

    public double dist(int a, int b) {
        return Math.hypot(x[a] - x[b], y[a] - y[b]);
    }
}
