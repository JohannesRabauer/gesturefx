package dev.gesturefx.gesture;

import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.Hand;

/**
 * Is a hand pressed against a head? Fingertips and the palm are compared with the face box in face units, so it works at
 * any distance: the zone covers the hair, forehead, temples and eyes, down to the nose.
 */
public final class HeadTouch {
    private HeadTouch() {}

    private static final int[] POINTS = {Hand.INDEX_TIP, Hand.MIDDLE_TIP, Hand.RING_TIP, Hand.PINKY_TIP, Hand.THUMB_TIP};

    /** Any fingertip or the palm centre inside the head zone. */
    public static boolean touches(Hand h, Face f) {
        return any(h, f, -1.9, 0.45, 1.35);
    }

    /** Any fingertip or the palm centre over the eyes (the eye tracker can no longer be trusted then). */
    public static boolean coversEyes(Hand h, Face f) {
        return any(h, f, -0.75, 0.35, 1.0);
    }

    private static boolean any(Hand h, Face f, double top, double bottom, double side) {
        if (f == null || f.bw < 1 || f.bh < 1) return false;
        double cx = f.bx + f.bw / 2, cy = f.by + f.bh / 2;
        if (in(h.centerX(), h.centerY(), f, cx, cy, top, bottom, side)) return true;
        for (int p : POINTS) if (in(h.x[p], h.y[p], f, cx, cy, top, bottom, side)) return true;
        return false;
    }

    private static boolean in(double x, double y, Face f, double cx, double cy, double top, double bottom, double side) {
        double nx = (x - cx) / (f.bw / 2), ny = (y - cy) / (f.bh / 2);
        return Math.abs(nx) < side && ny > top && ny < bottom;
    }
}
