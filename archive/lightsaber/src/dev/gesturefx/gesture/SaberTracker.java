package dev.gesturefx.gesture;

import static dev.gesturefx.tracking.Hand.*;

import dev.gesturefx.tracking.Hand;
import dev.gesturefx.tracking.ObjectDetector.Det;
import java.util.List;

/**
 * Decides when a hand is holding an elongated object and where its blade is.
 *
 * The object detector is slow (a few results per second), the hand tracker is fast (every frame). So a detection only
 * <i>locks</i> the object to the hand: where the object's near end is relative to the hand, in hand-sizes, and which
 * way it points relative to the knuckle line. Every video frame the blade is re-placed from the live hand pose, so it
 * follows the hand without lag. The lock expires if the detector stops confirming the object.
 *
 * The blade starts at the object's near end (the end towards the hand) and runs along it, so it is drawn over the object.
 */
public final class SaberTracker {
    /** bx,by = blade base (near end of the object), dx,dy = unit direction, length in pixels. */
    public record State(boolean active, double bx, double by, double dx, double dy, double size, Det object, double length) {
        public static final State OFF = new State(false, 0, 0, 0, -1, 1, null, 0);
    }

    private static final double HOLD_ON = 0.5;   // seconds of valid holding before the blade ignites
    private static final double LOCK_TTL = 1.8;  // seconds a lock survives without the detector confirming the object
    private static final double MEMORY = 0.6;    // seconds a lost hand is assumed to still be there

    // ---- the lock (object pose relative to the hand)
    private boolean lockValid;
    private double lockAge = 99, relX, relY, dirAng, knAng, lenUnits, lockSize, lockHx, lockHy;
    private Det lockDet;

    private double hold;
    private boolean active, smoothed;
    private double sbx, sby, sdx, sdy, slen;
    private List<Hand> memory = List.of();
    private double memoryAge = 99;
    private List<Det> lastDets = List.of();
    private String status = "NO HAND SEEN";

    /** Forget everything (called when the saber's mode is left). */
    public void reset() {
        lockValid = false;
        lockAge = 99;
        hold = 0;
        active = false;
        smoothed = false;
        lastDets = List.of();
        status = "OFF";
    }

    /** Short, human-readable reason for the current state, shown in the HUD. */
    public String status() {
        return status;
    }

    public State update(List<Hand> handsNow, List<Det> dets, double dt) {
        List<Hand> hands = handsNow;
        if (!handsNow.isEmpty()) {
            memory = handsNow;
            memoryAge = 0;
        } else {
            memoryAge += dt;
            if (memoryAge < MEMORY) hands = memory;
        }
        lockAge += dt;

        // ---- a new detector result: try to (re)lock the object to a hand
        boolean fresh = !dets.isEmpty() && dets != lastDets;
        if (!dets.isEmpty()) lastDets = dets;
        String why = hands.isEmpty() ? "NO HAND SEEN" : dets.isEmpty() ? "NO OBJECT IN VIEW" : "OBJECT NOT NEAR HAND";
        if (fresh) {
            outer:
            for (Hand h : hands) {
                double size = h.size(), cx = h.centerX(), cy = h.centerY(), pad = 0.5 * size;
                for (Det d : dets) {
                    int inside = 0;
                    for (int i = 0; i < 21; i++) {
                        if (h.x[i] > d.x1() - pad && h.x[i] < d.x2() + pad && h.y[i] > d.y1() - pad && h.y[i] < d.y2() + pad) inside++;
                    }
                    boolean centreIn = cx > d.x1() - pad && cx < d.x2() + pad && cy > d.y1() - pad && cy < d.y2() + pad;
                    double longest = Math.max(d.w(), d.h());
                    String tag = d.label() + String.format(" %.0f%%", d.score() * 100);
                    if (inside < 2 && !centreIn) { why = tag + " / HAND NOT ON IT"; continue; }
                    if (longest < 1.0 * size) { why = tag + " / TOO SMALL"; continue; }
                    if (longest > 9 * size) { why = tag + " / TOO BIG"; continue; }
                    lock(h, d);
                    break outer;
                }
            }
        }

        // ---- follow the live hand
        boolean found = false;
        double tx = 0, ty = 0, tdx = 0, tdy = -1, tlen = 0, tsize = 1;
        if (lockValid && lockAge < LOCK_TTL && !hands.isEmpty()) {
            Hand h = nearest(hands, lockHx, lockHy);
            double size = h.size();
            if (size > 0) {
                double rot = angleDiff(knuckleAngle(h), knAng);
                double c = Math.cos(rot), s = Math.sin(rot);
                tx = h.centerX() + (relX * c - relY * s) * size;
                ty = h.centerY() + (relX * s + relY * c) * size;
                double a = dirAng + rot;
                tdx = Math.cos(a);
                tdy = Math.sin(a);
                tlen = lenUnits * size;
                tsize = size;
                lockHx = h.centerX();
                lockHy = h.centerY();
                found = true;
            }
        }

        if (found) hold = Math.min(1.0, hold + dt);
        else hold = Math.max(0, hold - dt * 0.8);
        if (!active && hold >= HOLD_ON) active = true;
        if (active && hold <= 0) { active = false; smoothed = false; }

        if (active && lockDet != null) status = "ACTIVE / " + lockDet.label();
        else if (found && lockDet != null) status = String.format("HOLDING %s %.1f/%.1f S", lockDet.label(), hold, HOLD_ON);
        else status = why;

        if (!active || !found) return active ? current(tsize) : State.OFF;

        // light smoothing against landmark jitter; snap on the first frame
        if (!smoothed) {
            sbx = tx; sby = ty; sdx = tdx; sdy = tdy; slen = tlen;
            smoothed = true;
        } else {
            double a = 1 - Math.exp(-dt * 22);
            sbx += (tx - sbx) * a;
            sby += (ty - sby) * a;
            sdx += (tdx - sdx) * a;
            sdy += (tdy - sdy) * a;
            slen += (tlen - slen) * a;
            double n = Math.hypot(sdx, sdy);
            if (n > 1e-6) { sdx /= n; sdy /= n; }
        }
        return new State(true, sbx, sby, sdx, sdy, tsize, lockDet, slen);
    }

    private State current(double size) { // hand briefly lost while lit: hold the last pose
        return smoothed ? new State(true, sbx, sby, sdx, sdy, size, lockDet, slen) : State.OFF;
    }

    private void lock(Hand h, Det d) {
        double size = h.size();
        double ax = h.x[PINKY_MCP] - h.x[INDEX_MCP], ay = h.y[PINKY_MCP] - h.y[INDEX_MCP];
        double len = Math.hypot(ax, ay);
        if (len < 1e-6) { ax = 0; ay = -1; } else { ax /= len; ay /= len; }
        // a clearly elongated box is nearly axis-aligned: its box axis beats the noisy knuckle line
        double aspect = Math.max(d.w(), d.h()) / Math.max(1, Math.min(d.w(), d.h()));
        boolean objectAxis = aspect > 2.2;
        if (objectAxis) {
            ax = d.w() > d.h() ? 1 : 0;
            ay = d.w() > d.h() ? 0 : 1;
        }
        // the blade points to the side where the object extends from the hand; default: up
        double dot = ax * (d.cx() - h.centerX()) + ay * (d.cy() - h.centerY());
        if (Math.abs(dot) < 0.25 * size) dot = -ay;
        if (dot < 0) { ax = -ax; ay = -ay; }
        double extent = objectAxis ? Math.max(d.w(), d.h()) : Math.abs(ax) * d.w() + Math.abs(ay) * d.h();
        double nearX = d.cx() - ax * extent / 2, nearY = d.cy() - ay * extent / 2;

        boolean first = !lockValid || lockAge > LOCK_TTL;
        lockValid = true;
        lockAge = 0;
        lockDet = d;
        lockSize = size;
        lockHx = h.centerX();
        lockHy = h.centerY();
        relX = (nearX - h.centerX()) / size;
        relY = (nearY - h.centerY()) / size;
        dirAng = Math.atan2(ay, ax);
        knAng = knuckleAngle(h);
        lenUnits = extent / size;
        if (first) smoothed = false;
    }

    private static Hand nearest(List<Hand> hands, double x, double y) {
        Hand best = hands.get(0);
        double bd = Double.MAX_VALUE;
        for (Hand h : hands) {
            double d = Math.hypot(h.centerX() - x, h.centerY() - y);
            if (d < bd) { bd = d; best = h; }
        }
        return best;
    }

    private static double knuckleAngle(Hand h) {
        return Math.atan2(h.y[PINKY_MCP] - h.y[INDEX_MCP], h.x[PINKY_MCP] - h.x[INDEX_MCP]);
    }

    private static double angleDiff(double a, double b) {
        double d = a - b;
        while (d > Math.PI) d -= 2 * Math.PI;
        while (d < -Math.PI) d += 2 * Math.PI;
        return d;
    }
}
