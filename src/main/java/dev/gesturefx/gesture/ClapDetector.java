package dev.gesturefx.gesture;

import dev.gesturefx.tracking.Hand;
import java.util.List;

/**
 * Two hands pressed together (a clap, or folded / praying hands) = one clap event, returned as its position.
 * Fires once per "together" episode and re-arms when the hands separate again. Palms that touch often make the
 * tracker lose one hand, so a hand count dropping from two to fewer right after they were close counts as well.
 */
public final class ClapDetector {
    private static final double TOUCH = 1.3;   // centre distance in hand sizes that counts as "pressed together"
    private static final double APART = 2.0;   // farther than this re-arms the detector
    private static final double LOST_NEAR = 1.9; // hands this close just before one disappears = they met

    private boolean armed = true;
    private double lastClap = -99, lastBothSeen = -99, lastD = 99, lastX, lastY, apartSince = -99;

    public double[] update(List<Hand> hands, double now) {
        if (hands.size() < 2) {
            if (now - lastBothSeen > 0.6 && now - apartSince > 0.6) armed = true; // hands gone for a while
            if (armed && lastD < LOST_NEAR && now - lastBothSeen < 0.3 && now - lastClap > 1.0) {
                return fire(now, lastX, lastY);
            }
            return null;
        }
        Hand a = hands.get(0), b = hands.get(1);
        double d = Double.MAX_VALUE;
        for (int i = 0; i < hands.size(); i++) { // with several people: the closest pair of hands is the candidate
            for (int j = i + 1; j < hands.size(); j++) {
                Hand p = hands.get(i), q = hands.get(j);
                double dij = Math.hypot(p.centerX() - q.centerX(), p.centerY() - q.centerY()) / ((p.size() + q.size()) / 2);
                if (dij < d) { d = dij; a = p; b = q; }
            }
        }
        lastBothSeen = now;
        lastD = d;
        lastX = (a.centerX() + b.centerX()) / 2;
        lastY = (a.centerY() + b.centerY()) / 2;
        if (d > APART) { armed = true; apartSince = now; }
        if (armed && d < TOUCH && now - lastClap > 1.0) return fire(now, lastX, lastY);
        return null;
    }

    private double[] fire(double now, double x, double y) {
        lastClap = now;
        armed = false;
        lastD = 99;
        return new double[] {x, y};
    }
}
