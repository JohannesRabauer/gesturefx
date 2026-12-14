package dev.gesturefx.gesture;

import dev.gesturefx.tracking.Hand;
import java.util.List;

/** Two hands that were far apart come together fast = clap. Returns the clap position or null. */
public final class ClapDetector {
    private double lastFar = -99, lastClap = -99, lastSeen = -99, lastD = 99, lastX, lastY;

    public double[] update(List<Hand> hands, double now) {
        if (hands.size() < 2) { // palms touching often hides one hand from the tracker: a fast approach followed by a loss counts too
            if (lastD < 2.6 && now - lastFar < 0.8 && now - lastSeen < 0.25 && now - lastClap > 0.8) {
                lastClap = now;
                lastD = 99;
                return new double[] {lastX, lastY};
            }
            return null;
        }
        lastSeen = now;
        Hand a = hands.get(0), b = hands.get(1);
        double d = Double.MAX_VALUE;
        for (int i = 0; i < hands.size(); i++) { // with several people: the closest pair of hands is the clap candidate
            for (int j = i + 1; j < hands.size(); j++) {
                Hand p = hands.get(i), q = hands.get(j);
                double dij = Math.hypot(p.centerX() - q.centerX(), p.centerY() - q.centerY()) / ((p.size() + q.size()) / 2);
                if (dij < d) { d = dij; a = p; b = q; }
            }
        }
        lastD = d;
        lastX = (a.centerX() + b.centerX()) / 2;
        lastY = (a.centerY() + b.centerY()) / 2;
        if (d > 2.0) lastFar = now;
        if (d < 2.0 && now - lastFar < 0.8 && now - lastClap > 0.8) {
            lastClap = now;
            return new double[] {(a.centerX() + b.centerX()) / 2, (a.centerY() + b.centerY()) / 2};
        }
        return null;
    }
}
