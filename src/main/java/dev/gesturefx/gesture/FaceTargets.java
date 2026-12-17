package dev.gesturefx.gesture;

import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.Hand;

/**
 * Where do beams and fireballs land? Helpers that treat each face as an ellipse: ray tests (shots go straight and end on
 * the first face they cross) and the guess which face belongs to the shooting hand (it is never a target).
 */
public final class FaceTargets {
    private FaceTargets() {}

    public static double cx(Face f) { return f.bx + f.bw / 2; }
    public static double cy(Face f) { return f.by + f.bh / 2; }

    /** Distance along the normalised direction where the ray enters the face, or -1 (also -1 when it starts inside). */
    public static double enter(double x, double y, double dx, double dy, Face f) {
        double[] t = chord(x, y, dx, dy, f);
        return t == null ? -1 : t[0];
    }

    /** {entry, exit} distances of the ray through the face ellipse, null if it misses or starts inside. */
    public static double[] chord(double x, double y, double dx, double dy, Face f) {
        double rx = f.bw * 0.56, ry = f.bh * 0.6;
        if (rx < 1 || ry < 1) return null;
        double ox = (x - cx(f)) / rx, oy = (y - cy(f)) / ry, ddx = dx / rx, ddy = dy / ry;
        double a = ddx * ddx + ddy * ddy, b = 2 * (ox * ddx + oy * ddy), c = ox * ox + oy * oy - 1;
        if (a < 1e-12 || c < 0) return null;
        double disc = b * b - 4 * a * c;
        if (disc < 0) return null;
        double s = Math.sqrt(disc), t1 = (-b - s) / (2 * a), t2 = (-b + s) / (2 * a);
        return t1 < 0 ? null : new double[] {t1, t2};
    }

    /** The face that belongs to the hand: simply the nearest one (a hand is attached to the person it is closest to). -1 when there is no face. */
    public static int owner(Hand hd, Face[] faces) {
        int best = -1;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < faces.length; i++) {
            Face f = faces[i];
            if (f == null) continue;
            double d = Math.hypot(hd.centerX() - cx(f), hd.centerY() - cy(f));
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** Distance from (x, y) along the normalised direction to the edge of the picture. */
    public static double edgeDistance(double x, double y, double dx, double dy, int w, int h) {
        double t = 1e9;
        if (dx > 1e-9) t = Math.min(t, (w - x) / dx); else if (dx < -1e-9) t = Math.min(t, -x / dx);
        if (dy > 1e-9) t = Math.min(t, (h - y) / dy); else if (dy < -1e-9) t = Math.min(t, -y / dy);
        return Math.max(0, t);
    }

    /**
     * The first face (other than {@code skip}) that the ray hits.
     * @return {t where the beam should end (just inside the face), index} or null
     */
    public static double[] firstHit(double x, double y, double dx, double dy, Face[] faces, int skip) {
        double len = Math.hypot(dx, dy);
        if (len < 1e-9) return null;
        dx /= len;
        dy /= len;
        double bt = Double.MAX_VALUE;
        double[] out = null;
        for (int i = 0; i < faces.length; i++) {
            Face f = faces[i];
            if (f == null || i == skip) continue;
            double[] c = chord(x, y, dx, dy, f);
            if (c != null && c[0] < bt) { bt = c[0]; out = new double[] {c[0] + 0.2 * (c[1] - c[0]), i}; }
        }
        return out;
    }

    /** The nearest face (other than {@code skip}) within {@code radius} of the point, or -1. */
    public static int nearest(double x, double y, Face[] faces, int skip, double radiusFaceHeights) {
        int best = -1;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < faces.length; i++) {
            Face f = faces[i];
            if (f == null || i == skip) continue;
            double d = Math.hypot(x - cx(f), y - cy(f));
            if (d < radiusFaceHeights * f.bh && d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** Moves a point out of a face (used so a fireball flying "into the screen" does not explode on the thrower's own face). */
    public static double[] avoid(double x, double y, Face f, double towardsX) {
        if (f == null) return new double[] {x, y};
        double nx = (x - cx(f)) / (f.bw * 0.75), ny = (y - cy(f)) / (f.bh * 0.8);
        if (nx * nx + ny * ny >= 1) return new double[] {x, y};
        double side = towardsX >= cx(f) ? 1 : -1;
        return new double[] {cx(f) + side * f.bw * 0.95, y};
    }
}
