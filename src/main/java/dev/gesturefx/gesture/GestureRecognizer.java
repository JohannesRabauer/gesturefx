package dev.gesturefx.gesture;

import static dev.gesturefx.tracking.Hand.*;

import dev.gesturefx.tracking.Hand;

/**
 * Plain geometric rules over the 21 hand landmarks. No learning, fully deterministic.
 * A finger counts as extended when its tip is clearly farther from the wrist than its middle joint,
 * which is independent of hand rotation and size.
 */
public final class GestureRecognizer {

    public Gesture classify(Hand h) {
        boolean index = extended(h, INDEX_PIP, INDEX_TIP);
        boolean middle = extended(h, MIDDLE_PIP, MIDDLE_TIP);
        boolean ring = extended(h, RING_PIP, RING_TIP);
        boolean pinky = extended(h, PINKY_PIP, PINKY_TIP);
        boolean thumb = h.dist(THUMB_TIP, PINKY_MCP) > h.dist(THUMB_IP, PINKY_MCP) * 1.15;
        int four = (index ? 1 : 0) + (middle ? 1 : 0) + (ring ? 1 : 0) + (pinky ? 1 : 0);

        boolean pinch = h.dist(THUMB_TIP, INDEX_TIP) < 0.30 * h.size();
        if (pinch) {
            if (middle && ring && pinky) return Gesture.OK_SIGN;
            if (!middle && !ring && !pinky) return Gesture.PINCH;
        }
        if (four == 0) {
            return thumb && thumbPointsUp(h) ? Gesture.THUMBS_UP : Gesture.FIST;
        }
        if (four == 4) return Gesture.OPEN_PALM;
        if (index && middle && !ring && !pinky) return Gesture.PEACE;
        if (index && pinky && !middle && !ring) return thumb ? Gesture.LOVE : Gesture.ROCK;
        if (index && !middle && !ring && !pinky) return thumb ? Gesture.FINGER_GUN : Gesture.POINT;
        return Gesture.NONE;
    }

    private static boolean extended(Hand h, int pip, int tip) {
        return h.dist(WRIST, tip) > h.dist(WRIST, pip) * 1.15;
    }

    /** Thumb tip is above its base and above all knuckles, and the thumb is more vertical than horizontal. */
    private static boolean thumbPointsUp(Hand h) {
        double size = h.size();
        double knuckleTop = Math.min(Math.min(h.y[INDEX_MCP], h.y[MIDDLE_MCP]), Math.min(h.y[RING_MCP], h.y[PINKY_MCP]));
        boolean above = h.y[THUMB_TIP] < knuckleTop - 0.25 * size;
        boolean vertical = (h.y[THUMB_MCP] - h.y[THUMB_TIP]) > 0.8 * Math.abs(h.x[THUMB_TIP] - h.x[THUMB_MCP]);
        return above && vertical;
    }
}
