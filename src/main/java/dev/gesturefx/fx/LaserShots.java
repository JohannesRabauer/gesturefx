package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Laser bolts fired from a finger gun: a bright streak shoots out of the fingertip to the edge of the picture and the
 * beam then retracts into the muzzle. Each shot is independent, so several can be in the air at once.
 */
final class LaserShots {
    static final double LIFE = 0.34;
    private static final double TRAVEL = 0.07;  // seconds for the bolt head to reach the end
    private static final double HOLD = 0.10;    // the tail starts to retract after this

    private static final class Shot {
        double x0, y0, x1, y1, age, unit;
    }

    private final List<Shot> shots = new ArrayList<>();
    // continuous beams (finger gun held up), one per hand slot
    private final double[] pw = new double[dev.gesturefx.gesture.HandSlots.N];
    private final double[][] beam = new double[dev.gesturefx.gesture.HandSlots.N][5]; // x0, y0, x1, y1, unit
    private double clock;
    private final Line2D.Double line = new Line2D.Double();
    private static final BasicStroke[] CACHE = new BasicStroke[96];

    /** @param unit base beam width in pixels (the thickest glow pass is 11 units) */
    void fire(double x0, double y0, double x1, double y1, double unit) {
        Shot s = new Shot();
        s.x0 = x0;
        s.y0 = y0;
        s.x1 = x1;
        s.y1 = y1;
        s.unit = unit;
        shots.add(s);
    }

    /** Holds the beam of {@code slot}: on = keep it lit from (x0, y0) to (x1, y1); off = fade it out. */
    void hold(int slot, boolean on, double x0, double y0, double x1, double y1, double unit, double dt) {
        pw[slot] = Math.max(0, Math.min(1, pw[slot] + (on ? 1 : -1) * dt / (on ? 0.06 : 0.12)));
        if (on) {
            double[] b = beam[slot];
            b[0] = x0; b[1] = y0; b[2] = x1; b[3] = y1; b[4] = unit;
        }
    }

    boolean isOn() {
        if (!shots.isEmpty()) return true;
        for (double p : pw) if (p > 0.02) return true;
        return false;
    }

    void update(double dt) {
        clock += dt;
        for (Shot s : shots) s.age += dt;
        shots.removeIf(s -> s.age >= LIFE);
    }

    private static BasicStroke stroke(double w) {
        int k = Math.max(1, Math.min(CACHE.length - 1, (int) Math.round(w * 2)));
        if (CACHE[k] == null) CACHE[k] = new BasicStroke(k / 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        return CACHE[k];
    }

    private static void blob(Graphics2D g, int rgb, double cx, double cy, double r, double alpha) {
        Sprites.Sprite sp = Sprites.get(Sprites.GLOW, 0, rgb, r);
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.max(0, Math.min(1, alpha))));
        g.drawImage(sp.img(), (int) Math.round(cx - sp.half()), (int) Math.round(cy - sp.half()), null);
    }

    void render(Graphics2D g) {
        if (!isOn()) return;
        double[] w = {11, 5.6, 2.8, 1.0};
        float[] a = {0.14f, 0.34f, 0.85f, 1f};
        Color[] c = {new Color(0, 150, 255), new Color(40, 200, 255), new Color(150, 238, 255), new Color(255, 255, 255)};
        double flick = 1 + 0.10 * Math.sin(clock * 90) + 0.05 * Math.sin(clock * 37);
        for (int i = 0; i < pw.length; i++) {
            if (pw[i] < 0.02) continue;
            double[] b = beam[i];
            line.setLine(b[0], b[1], b[2], b[3]);
            for (int k = 0; k < w.length; k++) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (a[k] * pw[i])));
                g.setColor(c[k]);
                g.setStroke(stroke(b[4] * w[k] * flick * pw[i]));
                g.draw(line);
            }
            double len = Math.hypot(b[2] - b[0], b[3] - b[1]);
            for (int k = 0; k < 3; k++) { // energy pulses running along the beam
                double f = (clock * 1.9 + k / 3.0 + i * 0.17) % 1.0;
                blob(g, 0x80D8FF, b[0] + (b[2] - b[0]) * f, b[1] + (b[3] - b[1]) * f, b[4] * 3.2 * pw[i], 0.55 * pw[i] * Math.sin(Math.PI * f));
            }
            blob(g, 0x40C8FF, b[0], b[1], b[4] * 8 * pw[i] * flick, 0.85 * pw[i]);
            blob(g, 0xFFFFFF, b[0], b[1], b[4] * 3.4 * pw[i] * flick, 0.95 * pw[i]);
            blob(g, 0x30B8FF, b[2], b[3], b[4] * 12 * pw[i] * flick, 0.8 * pw[i]);
            blob(g, 0xE8FAFF, b[2], b[3], b[4] * 4.5 * pw[i] * flick, 0.95 * pw[i]);
        }
        for (Shot s : shots) {
            double u = s.age / LIFE, fade = Math.pow(1 - u, 0.8);
            double head = Math.min(1, s.age / TRAVEL);
            double tail = Math.max(0, Math.min(1, (s.age - HOLD) / (LIFE - HOLD)));
            tail = tail * tail; // starts slowly, then snaps back
            double dx = s.x1 - s.x0, dy = s.y1 - s.y0;
            double ax = s.x0 + dx * tail, ay = s.y0 + dy * tail, bx = s.x0 + dx * head, by = s.y0 + dy * head;
            line.setLine(ax, ay, bx, by);
            double thick = 0.35 + 0.65 * (1 - u);
            for (int k = 0; k < w.length; k++) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (a[k] * fade)));
                g.setColor(c[k]);
                g.setStroke(stroke(s.unit * w[k] * thick));
                g.draw(line);
            }
            double muzzle = Math.max(0, 1 - s.age / 0.18);
            if (muzzle > 0) {
                blob(g, 0x40C8FF, s.x0, s.y0, s.unit * 9 * muzzle + 2, 0.9 * muzzle);
                blob(g, 0xFFFFFF, s.x0, s.y0, s.unit * 4 * muzzle + 1, muzzle);
            }
            if (head >= 1) { // flare where the bolt lands
                double f = Math.max(0, 1 - (s.age - TRAVEL) / 0.24);
                blob(g, 0x30B8FF, s.x1, s.y1, s.unit * 14 * f + 2, 0.85 * f);
                blob(g, 0xE8FAFF, s.x1, s.y1, s.unit * 5 * f + 1, f);
            }
        }
        g.setComposite(AlphaComposite.SrcOver);
    }
}
