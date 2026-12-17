package dev.gesturefx.gesture;

import static dev.gesturefx.tracking.Hand.*;

import dev.gesturefx.tracking.Hand;

/**
 * Geometric rules over the 21 hand landmarks. No learning, fully deterministic.
 * <p>
 * A finger counts as extended from two cues that are blended into one score: the joint bend angles (PIP + DIP, taken
 * from the 3D landmarks, so a hand turned toward the camera does not look curled just because its fingers are
 * foreshortened) and the old wrist-distance ratio (tip vs PIP). The thumb blends how far its tip is from the index
 * knuckle, how straight its IP joint is, and the old tip/IP distance ratio to the pinky base.
 * <p>
 * An instance carries a little state (last extended flags) so every decision has hysteresis: a feature must pass the
 * enter threshold to switch on and fall below a lower exit threshold to switch off. Use one instance per hand slot and
 * call {@link #reset()} when the hand is lost.
 */
public final class GestureRecognizer {
    /** Weight of the (noisy) depth landmark in 3D lengths and angles; 1 = trust it like x/y, 0 = pure 2D. */
    static final double ZW = Double.parseDouble(System.getProperty("gesturefx.zWeight", "0.6"));

    // finger extension score: enter above ENTER, stay until below EXIT
    private static final double FINGER_ENTER = 0.60, FINGER_EXIT = 0.40;
    private static final double THUMB_ENTER = 0.55, THUMB_EXIT = 0.40;
    /** A finger gun needs the thumb clearly out, not just a loose thumb beside a pointing finger. */
    private static final double GUN_ENTER = 0.70, GUN_EXIT = 0.52;

    private static final int[][] FINGERS = {
        {INDEX_MCP, INDEX_PIP, INDEX_DIP, INDEX_TIP}, {MIDDLE_MCP, MIDDLE_PIP, MIDDLE_DIP, MIDDLE_TIP},
        {RING_MCP, RING_PIP, RING_DIP, RING_TIP}, {PINKY_MCP, PINKY_PIP, PINKY_DIP, PINKY_TIP}};

    private final boolean[] ext = new boolean[4];
    private final double[] score = new double[4];
    private boolean thumbOut, thumbUp, pinch, gun;

    /** Fingers (index..pinky) that were extended at the last {@link #classify}; index 0 = index finger. */
    public boolean[] extended() { return ext.clone(); }

    /** Number of extended fingers among index, middle, ring and pinky at the last {@link #classify}. */
    public int fingersUp() {
        int n = 0;
        for (boolean e : ext) if (e) n++;
        return n;
    }

    /** True when the thumb stuck out at the last {@link #classify}. */
    public boolean thumbOut() { return thumbOut; }

    public void reset() {
        java.util.Arrays.fill(ext, false);
        thumbOut = thumbUp = pinch = gun = false;
    }

    public Gesture classify(Hand h) {
        double size = size3(h);
        for (int f = 0; f < 4; f++) {
            double s = fingerScore(h, FINGERS[f]);
            ext[f] = s > (ext[f] ? FINGER_EXIT : FINGER_ENTER);
        }
        boolean index = ext[0], middle = ext[1], ring = ext[2], pinky = ext[3];
        for (int f = 0; f < 4; f++) score[f] = fingerScore(h, FINGERS[f]);
        // peace is forgiving: a half-raised middle finger still counts when ring and pinky are clearly folded
        if (!middle && !ring && !pinky && score[0] > 0.5 && score[1] > 0.42 && score[2] < 0.35 && score[3] < 0.35) {
            middle = true;
            ext[1] = true;
        }
        double ts = thumbScore(h, size);
        thumbOut = ts > (thumbOut ? THUMB_EXIT : THUMB_ENTER);
        gun = ts > (gun ? GUN_EXIT : GUN_ENTER);
        int four = (index ? 1 : 0) + (middle ? 1 : 0) + (ring ? 1 : 0) + (pinky ? 1 : 0);

        double pd = dist3(h, THUMB_TIP, INDEX_TIP, 0.5 * ZW) / size;
        pinch = pd < (pinch ? 0.40 : 0.30) && indexCurl(h) < (pinch ? 135 : 120); // a fist's tucked thumb also touches the index tip
        if (pinch) {
            if (middle && ring && pinky) return Gesture.OK_SIGN;
            if (!middle && !ring && !pinky) return Gesture.PINCH;
        }
        boolean up = four == 0 && thumbOut && thumbPointsUp(h, size, thumbUp);
        thumbUp = up;
        if (four == 0) return up ? Gesture.THUMBS_UP : Gesture.FIST;
        if (four == 4) return Gesture.OPEN_PALM;
        if (index && middle && !ring && !pinky) return Gesture.PEACE;
        if (index && pinky && !middle && !ring) return thumbOut ? Gesture.LOVE : Gesture.ROCK;
        if (index && !middle && !ring && !pinky) return gun ? Gesture.FINGER_GUN : Gesture.POINT;
        return Gesture.NONE;
    }

    /** PIP + DIP bend of the index finger in degrees (a tight fist is ~150+, a pinch ~70-100). */
    private static double indexCurl(Hand h) {
        return angle(h, INDEX_MCP, INDEX_PIP, INDEX_PIP, INDEX_TIP) + 0.5 * angle(h, WRIST, INDEX_MCP, INDEX_MCP, INDEX_PIP);
    }

    /** 0..1, high = extended. Blend of the PIP+DIP bend angles and the tip/PIP wrist-distance ratio. */
    private static double fingerScore(Hand h, int[] j) {
        // long baselines (MCP->PIP vs PIP->TIP, wrist->MCP vs MCP->PIP) keep the angles stable under landmark noise
        double bendPip = angle(h, j[0], j[1], j[1], j[3]);
        double bendMcp = angle(h, WRIST, j[0], j[0], j[1]);
        double curl = bendPip + 0.5 * bendMcp; // ~0-30 straight finger, ~150 in a fist
        double ratio = dist3(h, WRIST, j[3]) / Math.max(1e-6, dist3(h, WRIST, j[1]));
        double sA = clamp01((125 - curl) / 85);
        double sR = clamp01((ratio - 0.95) / 0.45);
        return 0.6 * sA + 0.4 * sR;
    }

    /** 0..1, high = thumb sticks out of the fist/palm. */
    private static double thumbScore(Hand h, double size) {
        double spread = thumbToPalm(h) / size;                  // tucked thumb: tip lies on the palm / over the fingers
        double ipBend = angle(h, THUMB_MCP, THUMB_IP, THUMB_IP, THUMB_TIP); // straight thumb ~0-25 deg
        double legacy = dist3(h, THUMB_TIP, PINKY_MCP) / Math.max(1e-6, dist3(h, THUMB_IP, PINKY_MCP));
        double sS = clamp01((spread - 0.30) / 0.40);
        double sB = clamp01((80 - ipBend) / 50);
        double sL = clamp01((legacy - 0.95) / 0.30);
        return 0.45 * sS + 0.2 * sB + 0.35 * sL;
    }

    /** Thumb axis within ~55 deg (enter) / 70 deg (stay) of image-up, and climbing at least 0.4 hand sizes. */
    private static boolean thumbPointsUp(Hand h, double size, boolean was) {
        double dx = h.x[THUMB_TIP] - h.x[THUMB_MCP], dy = h.y[THUMB_TIP] - h.y[THUMB_MCP];
        double fromUp = Math.toDegrees(Math.atan2(Math.abs(dx), -dy)); // 0 = straight up, >90 = pointing down
        double rise = -dy / size; // how far the thumb climbs, relative to the hand
        return fromUp < (was ? 70 : 55) && rise > (was ? 0.25 : 0.40);
    }

    // ---------------------------------------------------------------- geometry

    /** Thumb tip to the palm centre (mean of wrist and the index/middle/pinky knuckles), 3D. */
    private static double thumbToPalm(Hand h) {
        int[] ids = {WRIST, INDEX_MCP, MIDDLE_MCP, PINKY_MCP};
        double cx = 0, cy = 0, cz = 0;
        for (int i : ids) { cx += h.x[i] / 4; cy += h.y[i] / 4; cz += h.z[i] / 4; }
        double dz = ZW * (h.z[THUMB_TIP] - cz);
        return Math.sqrt(sq(h.x[THUMB_TIP] - cx) + sq(h.y[THUMB_TIP] - cy) + dz * dz);
    }

    private static double dist3(Hand h, int a, int b) { return dist3(h, a, b, ZW); }

    private static double dist3(Hand h, int a, int b, double zw) {
        double dz = zw * (h.z[a] - h.z[b]);
        return Math.sqrt(sq(h.x[a] - h.x[b]) + sq(h.y[a] - h.y[b]) + dz * dz);
    }

    /** Wrist to middle knuckle in 3D (the model's z is in the same pixel units as x/y): stable under tilt. */
    private static double size3(Hand h) {
        return Math.max(1, dist3(h, WRIST, MIDDLE_MCP));
    }

    /** Bend between segment a1->a2 and b1->b2 in degrees: 0 = straight on, 180 = folded back. */
    private static double angle(Hand h, int a1, int a2, int b1, int b2) {
        double ux = h.x[a2] - h.x[a1], uy = h.y[a2] - h.y[a1], uz = ZW * (h.z[a2] - h.z[a1]);
        double vx = h.x[b2] - h.x[b1], vy = h.y[b2] - h.y[b1], vz = ZW * (h.z[b2] - h.z[b1]);
        double nu = Math.sqrt(ux * ux + uy * uy + uz * uz), nv = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (nu < 1e-6 || nv < 1e-6) return 0;
        double c = (ux * vx + uy * vy + uz * vz) / (nu * nv);
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, c))));
    }

    private static double clamp01(double v) { return v < 0 ? 0 : Math.min(v, 1); }
    private static double sq(double v) { return v * v; }
}
