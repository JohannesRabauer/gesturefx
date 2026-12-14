package dev.gesturefx.gesture;

import dev.gesturefx.tracking.Hand;
import java.util.List;

/** Two hands that were far apart come together fast = clap. Returns the clap position or null. */
public final class ClapDetector {
    private double lastFar = -99, lastClap = -99;

    public double[] update(List<Hand> hands, double now) {
        if (hands.size() < 2) return null;
        Hand a = hands.get(0), b = hands.get(1);
        double size = (a.size() + b.size()) / 2;
        double d = Math.hypot(a.centerX() - b.centerX(), a.centerY() - b.centerY()) / size;
        if (d > 3.2) lastFar = now;
        if (d < 1.5 && now - lastFar < 0.45 && now - lastClap > 1.0) {
            lastClap = now;
            return new double[] {(a.centerX() + b.centerX()) / 2, (a.centerY() + b.centerY()) / 2};
        }
        return null;
    }
}
