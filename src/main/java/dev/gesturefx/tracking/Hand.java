package dev.gesturefx.tracking;

/** One tracked hand: 21 MediaPipe landmarks in frame pixel coordinates. */
public final class Hand {
    public static final int WRIST = 0;
    public static final int THUMB_CMC = 1, THUMB_MCP = 2, THUMB_IP = 3, THUMB_TIP = 4;
    public static final int INDEX_MCP = 5, INDEX_PIP = 6, INDEX_DIP = 7, INDEX_TIP = 8;
    public static final int MIDDLE_MCP = 9, MIDDLE_PIP = 10, MIDDLE_DIP = 11, MIDDLE_TIP = 12;
    public static final int RING_MCP = 13, RING_PIP = 14, RING_DIP = 15, RING_TIP = 16;
    public static final int PINKY_MCP = 17, PINKY_PIP = 18, PINKY_DIP = 19, PINKY_TIP = 20;

    /** Skeleton edges, for the debug overlay. */
    public static final int[][] BONES = {
        {0, 1}, {1, 2}, {2, 3}, {3, 4}, {0, 5}, {5, 6}, {6, 7}, {7, 8},
        {5, 9}, {9, 10}, {10, 11}, {11, 12}, {9, 13}, {13, 14}, {14, 15}, {15, 16},
        {13, 17}, {17, 18}, {18, 19}, {19, 20}, {0, 17}};

    public final double[] x = new double[21];
    public final double[] y = new double[21];
    public final double[] z = new double[21];
    public final float score;

    public Hand(float score) {
        this.score = score;
    }

    public double dist(int a, int b) {
        return Math.hypot(x[a] - x[b], y[a] - y[b]);
    }

    /** Wrist to middle-finger base: a scale reference that is stable across poses. */
    public double size() {
        return dist(WRIST, MIDDLE_MCP);
    }

    public double centerX() {
        return (x[WRIST] + x[MIDDLE_MCP]) / 2;
    }

    public double centerY() {
        return (y[WRIST] + y[MIDDLE_MCP]) / 2;
    }
}
