package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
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
                p.maxLife = p.life = 0.25 + rnd.nextDouble() * 0.35;
                p.color = rnd.nextBoolean() ? new Color(255, 170, 60) : new Color(255, 240, 200);
                ps.add(p);
            }
        }
    }

    public void render(Graphics2D g) {
        if (!isOn()) return;
        double flick = 1 + 0.12 * Math.sin(clock * 90) + 0.06 * Math.sin(clock * 37);
        for (int bi = 0; bi < 2; bi++) {
            double[] b = beam[bi];
            double power = pw[bi];
            if (power < 0.02) continue;
            Line2D.Double line = new Line2D.Double(b[0], b[1], b[2], b[3]);
            double[] w = {7.5, 4.2, 2.2, 1.0};
            float[] a = {0.16f, 0.32f, 0.75f, 1f};
            Color[] c = {new Color(255, 40, 40), new Color(255, 70, 60), new Color(255, 130, 110), new Color(255, 235, 230)};
            for (int k = 0; k < 4; k++) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (a[k] * power)));
                g.setColor(c[k]);
                g.setStroke(new BasicStroke((float) (unit * w[k] * flick * power), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(line);
            }
            // muzzle flash at the eye and impact flare at the end
            for (int e = 0; e < 2; e++) {
                double cx = e == 0 ? b[0] : b[2], cy = e == 0 ? b[1] : b[3];
                float r = (float) (unit * (e == 0 ? 4.5 : 7) * power * flick);
                g.setComposite(AlphaComposite.SrcOver);
                g.setPaint(new RadialGradientPaint((float) cx, (float) cy, r, new float[] {0f, 1f},
                    new Color[] {new Color(255, 200, 180, 220), new Color(255, 40, 40, 0)}));
                g.fill(new java.awt.geom.Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
            }
            g.setPaint(null);
        }
        g.setComposite(AlphaComposite.SrcOver);
    }
}
