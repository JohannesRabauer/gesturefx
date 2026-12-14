package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

/** A glowing blade on top of whatever the hand is holding: ignites, flickers, leaves a swing trail, throws sparks. */
public final class Saber {
    private static final float[] HUES = {0.58f, 0.36f, 0.99f, 0.78f}; // blue, green, red, purple
    private static final double TRAIL_SECONDS = 0.18; // swing trail length in time, so it looks the same at any frame rate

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
        trail.addFirst(new double[] {ex, ey, tx, ty, clock});
        while (trail.size() > 2 && clock - trail.peekLast()[4] > TRAIL_SECONDS) trail.removeLast();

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
                p.trail = 0.05f;
                p.endScale = 0.3f;
                p.maxLife = p.life = 0.3 + rnd.nextDouble() * 0.3;
                p.color = Color.getHSBColor(hue, 0.3f, 1f);
                p.colorEnd = Color.getHSBColor(hue, 0.9f, 0.7f);
                ps.add(p, rnd.nextDouble() * dt);
            }
        }
    }

    private final Path2D.Double quad = new Path2D.Double();

    private static BasicStroke stroke(double w) {
        return new BasicStroke((float) w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    }

    private static void blob(Graphics2D g, int rgb, double cx, double cy, double r, double alpha) {
        Sprites.Sprite sp = Sprites.get(Sprites.GLOW, 0, rgb, r);
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.max(0, Math.min(1, alpha))));
        g.drawImage(sp.img(), (int) Math.round(cx - sp.half()), (int) Math.round(cy - sp.half()), null);
    }

    public void render(Graphics2D g) {
        if (ignite <= 0.01 || trail.isEmpty()) return;
        Color glow = Color.getHSBColor(hue, 0.9f, 1f);
        int glowRgb = glow.getRGB() & 0xFFFFFF;
        double flick = 1 + 0.05 * Math.sin(clock * 58) + 0.03 * Math.sin(clock * 131);

        // swing trail: the area the blade swept, as thin quads between consecutive blade positions. Big jumps between
        // samples (a slow frame) are split into several steps along the arc so the sweep stays round, not a flat fan.
        g.setColor(glow);
        double[] prev = null;
        for (double[] cur : trail) {
            if (prev != null) {
                double age = clock - cur[4], fade = Math.max(0, 1 - age / TRAIL_SECONDS);
                double a0 = Math.atan2(prev[3] - prev[1], prev[2] - prev[0]), a1 = Math.atan2(cur[3] - cur[1], cur[2] - cur[0]);
                double da = a1 - a0;
                while (da > Math.PI) da -= 2 * Math.PI;
                while (da < -Math.PI) da += 2 * Math.PI;
                double l0 = Math.hypot(prev[2] - prev[0], prev[3] - prev[1]), l1 = Math.hypot(cur[2] - cur[0], cur[3] - cur[1]);
                int steps = Math.max(1, Math.min(8, (int) Math.ceil(Math.abs(da) / 0.09)));
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (0.30 * fade * fade)));
                double px = prev[2], py = prev[3];
                for (int k = 1; k <= steps; k++) {
                    double u = (double) k / steps, an = a0 + da * u, ln = l0 + (l1 - l0) * u;
                    double ox = prev[0] + (cur[0] - prev[0]) * u, oy = prev[1] + (cur[1] - prev[1]) * u;
                    double qx = ox + Math.cos(an) * ln, qy = oy + Math.sin(an) * ln;
                    quad.reset();
                    quad.moveTo(prev[0] + (cur[0] - prev[0]) * (u - 1.0 / steps), prev[1] + (cur[1] - prev[1]) * (u - 1.0 / steps));
                    quad.lineTo(px, py);
                    quad.lineTo(qx, qy);
                    quad.lineTo(ox, oy);
                    quad.closePath();
                    g.fill(quad);
                    px = qx;
                    py = qy;
                }
            }
            prev = cur;
        }

        // blade: wide soft bloom, bright coloured body, white core
        Line2D.Double blade = new Line2D.Double(ex, ey, tx, ty);
        double[] w = {13.0, 8.5, 5.4, 3.0, 1.5};
        float[] a = {0.05f, 0.11f, 0.24f, 0.62f, 1f};
        Color[] c = {glow, glow, glow, glow, Color.WHITE};
        for (int k = 0; k < w.length; k++) {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, a[k]));
            g.setColor(c[k]);
            g.setStroke(stroke(thick * w[k] * flick));
            g.draw(blade);
        }
        // glow at the hilt and the tip
        blob(g, glowRgb, ex, ey, thick * 5.5, 0.8);
        blob(g, 0xFFFFFF, ex, ey, thick * 2.2, 0.7);
        if (ignite > 0.3) {
            blob(g, glowRgb, tx, ty, thick * 6.5 * flick, 0.55 * ignite);
            blob(g, 0xFFFFFF, tx, ty, thick * 2.6, 0.7 * ignite);
        }
        g.setComposite(AlphaComposite.SrcOver);
    }
}
