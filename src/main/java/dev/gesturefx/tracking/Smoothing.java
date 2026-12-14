package dev.gesturefx.tracking;

/**
 * Landmark smoothing settings (One Euro filter), tunable with -D flags. {@code -Dgesturefx.smooth=false} turns it off.
 * Speeds are in "hand sizes / face widths per second", so values hold at any distance from the camera.
 */
public final class Smoothing {
    private Smoothing() {}

    private static double d(String k, double def) { return Double.parseDouble(System.getProperty("gesturefx." + k, String.valueOf(def))); }

    public static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("gesturefx.smooth", "true"));
    public static final double HAND_MIN_CUTOFF = d("smooth.handMinCutoff", 1.0);
    public static final double HAND_BETA = d("smooth.handBeta", 3.0);
    public static final double FACE_MIN_CUTOFF = d("smooth.faceMinCutoff", 1.0);
    public static final double FACE_BETA = d("smooth.faceBeta", 3.0);
    public static final double D_CUTOFF = d("smooth.dCutoff", 1.0);
}
