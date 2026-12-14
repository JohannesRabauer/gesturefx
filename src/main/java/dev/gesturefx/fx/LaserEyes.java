package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Line2D;
import java.util.Random;

/** Red beams from both irises towards where the person is looking. Ramps up quickly and flickers. */
public final class LaserEyes {
    private final double[] pw = new double[2]; // 0..1 per eye
    private double clock;
    private final double[][] beam = new double[2][4]; // x0, y0, x1, y1
    private double unit = 4;

    public boolean isOn() {
        return pw[0] > 0.02 || pw[1] > 0.02;
    }

    /**
     * @param irisX/irisY iris centres (2 each); (targetX, targetY) the gaze point in frame pixels
     */
    public void update(boolean active, double[] irisX, double[] irisY, boolean[] open, double targetX, double targetY, double faceH,
                       double minReach, double dt, ParticleSystem ps, Random rnd) {
        clock += dt;
        for (int i = 0; i < 2; i++) { // each eye fires only while it is open
            boolean on = active && irisX != null && open != null && open[i];
            pw[i] = Math.max(0, Math.min(1, pw[i] + (on ? 1 : -1) * dt / (on ? 0.10 : 0.12)));
        }
        if (!active || irisX == null) return;
        unit = Math.max(2.5, faceH * 0.022);
        for (int i = 0; i < 2; i++) {
            if (open == null || !open[i]) continue;
            double dx = targetX - irisX[i], dy = targetY - irisY[i];
            double len = Math.hypot(dx, dy);
            if (len < 1) { dx = 0; dy = 1; len = 1; }
            double reach = Math.max(len, minReach);
            beam[i][0] = irisX[i];
            beam[i][1] = irisY[i];
            beam[i][2] = irisX[i] + dx / len * reach;
            beam[i][3] = irisY[i] + dy / len * reach;
            // impact sparks
            for (int k = 0; k < 2 && pw[i] > 0.4; k++) {
                Particle p = new Particle();
                p.shape = Particle.Shape.CIRCLE;
                p.x = beam[i][2];
                p.y = beam[i][3];
                double a = rnd.nextDouble() * Math.PI * 2, v = 80 + rnd.nextDouble() * 260;
                p.vx = Math.cos(a) * v;
                p.vy = Math.sin(a) * v;
                p.drag = 2.2;
                p.gravity = 200;
                p.size = 2 + rnd.nextDouble() * 3;
                p.trail = 0.045f;
                p.endScale = 0.3f;
                p.maxLife = p.life = 0.25 + rnd.nextDouble() * 0.35;
                p.color = rnd.nextBoolean() ? new Color(255, 190, 80) : new Color(255, 245, 215);
                p.colorEnd = new Color(190, 50, 20);
                ps.add(p, rnd.nextDouble() * dt);
            }
        }
    }

    private static final BasicStroke[] CACHE = new BasicStroke[64];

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

    public void render(Graphics2D g) {
        if (!isOn()) return;
        double flick = 1 + 0.10 * Math.sin(clock * 90) + 0.05 * Math.sin(clock * 37);
        // wide bloom first, then the hot body, then a white-hot core; each stroke is one translucent layer
        double[] w = {11, 5.6, 2.8, 1.0};
        float[] a = {0.12f, 0.32f, 0.80f, 1f};
        Color[] c = {new Color(255, 40, 35), new Color(255, 80, 70), new Color(255, 150, 130), new Color(255, 240, 235)};
        for (int bi = 0; bi < 2; bi++) {
            double[] b = beam[bi];
            double power = pw[bi];
            if (power < 0.02) continue;
            Line2D.Double line = new Line2D.Double(b[0], b[1], b[2], b[3]);
            for (int k = 0; k < w.length; k++) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (a[k] * power)));
                g.setColor(c[k]);
                g.setStroke(stroke(unit * w[k] * flick * power));
                g.draw(line);
            }
            // energy pulses running along the beam
            double len = Math.hypot(b[2] - b[0], b[3] - b[1]);
            for (int k = 0; k < 3; k++) {
                double f = (clock * 1.7 + k / 3.0 + bi * 0.17) % 1.0;
                blob(g, 0xFF9080, b[0] + (b[2] - b[0]) * f, b[1] + (b[3] - b[1]) * f, unit * 3.2 * power, 0.55 * power * Math.sin(Math.PI * f));
            }
            // muzzle flash at the eye and a bigger flare where the beam lands
            blob(g, 0xFF5040, b[0], b[1], unit * 6 * power * flick, 0.85 * power);
            blob(g, 0xFFE0D0, b[0], b[1], unit * 2.6 * power * flick, 0.9 * power);
            blob(g, 0xFF3020, b[2], b[3], unit * 12 * power * flick, 0.8 * power);
            blob(g, 0xFFE8D8, b[2], b[3], unit * 4.5 * power * flick, 0.95 * power);
        }
        g.setComposite(AlphaComposite.SrcOver);
    }
}
