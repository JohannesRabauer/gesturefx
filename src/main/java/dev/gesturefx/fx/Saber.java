package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

/** A glowing blade on top of whatever the hand is holding: ignites, flickers, leaves a swing trail, throws sparks. */
public final class Saber {
    private static final float[] HUES = {0.58f, 0.36f, 0.99f, 0.78f}; // blue, green, red, purple
    private static final int TRAIL = 7;

    private double ignite;           // 0..1 blade extension
    private boolean on;
    private double ex, ey, tx, ty, thick;
    private float hue = HUES[0];
    private double clock;
    private final Deque<double[]> trail = new ArrayDeque<>();
    private int hueIdx = -1;

    public boolean isOn() {
        return on || ignite > 0.01;
    }

    /**
     * @param emitterX/Y where the blade starts (end of the held object)
     * @param dirX/Y     unit blade direction
     * @param length     full blade length in pixels
     * @param thickness  base width unit in pixels
     */
    public void update(boolean active, double emitterX, double emitterY, double dirX, double dirY, double length,
                       double thickness, double dt, ParticleSystem ps, Random rnd) {
        clock += dt;
        if (active && !on) {
            hueIdx = (hueIdx + 1 + rnd.nextInt(3)) % HUES.length; // new colour on every ignition
            hue = HUES[hueIdx];
            trail.clear();
        }
        on = active;
        ignite += (active ? 1 : -1.8) * dt / 0.28;
        ignite = Math.max(0, Math.min(1, ignite));
        if (ignite <= 0) return;
        double ease = 1 - Math.pow(1 - ignite, 3);
        double nx = emitterX + dirX * length * ease, ny = emitterY + dirY * length * ease;
        double speed = Math.hypot(nx - tx, ny - ty) / Math.max(dt, 1e-3);
        if (active) {
            ex = emitterX;
            ey = emitterY;
        }
        tx = nx;
        ty = ny;
        thick = thickness;
        trail.addFirst(new double[] {ex, ey, tx, ty});
        while (trail.size() > TRAIL) trail.removeLast();

        if (active && speed > 700 && ignite > 0.95) { // sparks when swung fast
            for (int i = 0; i < 3; i++) {
                Particle p = new Particle();
                p.shape = Particle.Shape.CIRCLE;
                p.x = tx;
                p.y = ty;
                double a = rnd.nextDouble() * Math.PI * 2, v = 60 + rnd.nextDouble() * 200;
                p.vx = Math.cos(a) * v;
                p.vy = Math.sin(a) * v;
                p.drag = 2;
                p.size = 2 + rnd.nextDouble() * 2;
                p.maxLife = p.life = 0.3 + rnd.nextDouble() * 0.3;
                p.color = Color.getHSBColor(hue, 0.3f, 1f);
                ps.add(p);
            }
        }
    }

    public void render(Graphics2D g) {
        if (ignite <= 0.01 || trail.isEmpty()) return;
        Color glow = Color.getHSBColor(hue, 0.9f, 1f);
        double flick = 1 + 0.05 * Math.sin(clock * 58) + 0.03 * Math.sin(clock * 131);

        // swing trail: translucent quads between consecutive blade positions
        double[] prev = null;
        int i = 0;
        for (double[] cur : trail) {
            if (prev != null) {
                Path2D.Double q = new Path2D.Double();
                q.moveTo(prev[0], prev[1]);
                q.lineTo(prev[2], prev[3]);
                q.lineTo(cur[2], cur[3]);
                q.lineTo(cur[0], cur[1]);
                q.closePath();
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (0.20 * (1 - i / (double) TRAIL))));
                g.setColor(glow);
                g.fill(q);
            }
            prev = cur;
            i++;
        }

        // emitter glow
        float r = (float) (thick * 3.2);
        g.setComposite(AlphaComposite.SrcOver);
        g.setPaint(new RadialGradientPaint((float) ex, (float) ey, r, new float[] {0f, 1f},
            new Color[] {new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), 150), new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), 0)}));
        g.fill(new java.awt.geom.Ellipse2D.Double(ex - r, ey - r, 2 * r, 2 * r));
        g.setPaint(null);

        // blade: wide soft halos, bright coloured body, white core
        Line2D.Double blade = new Line2D.Double(ex, ey, tx, ty);
        double[] w = {7.0, 4.6, 2.8, 1.5};
        float[] a = {0.10f, 0.20f, 0.55f, 1f};
        Color[] c = {glow, glow, glow, Color.WHITE};
        for (int k = 0; k < 4; k++) {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, a[k]));
            g.setColor(c[k]);
            g.setStroke(new BasicStroke((float) (thick * w[k] * flick), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(blade);
        }
        g.setComposite(AlphaComposite.SrcOver);
    }
}
