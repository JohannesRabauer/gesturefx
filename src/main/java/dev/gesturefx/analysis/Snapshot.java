package dev.gesturefx.analysis;

/** Immutable copy of everything the HUD draws, so the UI thread never reads half-updated state. */
public record Snapshot(
    boolean present,
    double[] emotion, int dominant,
    double yaw, double pitch, double roll,
    double gazeX, double gazeY, String gazeLabel, double eyeContact, double[][] gazeTrail,
    boolean eyesClosed, int blinkTotal, double blinkRate, double ear, double earBase, float[] earHistory,
    double mouth, double smile, double brow,
    float[][] heat, float heatMax,
    float[][] timeline) {

    public static Snapshot empty() {
        return new Snapshot(false, new double[7], 4, 0, 0, 0, 0.5, 0.5, "NO FACE", 0, new double[0][],
            false, 0, 0, 0, 0, new float[0], 0, 0, 0, new float[18][32], 0, new float[0][]);
    }
}
