package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A lightning stream between two points (the fingertips of two pointing hands). The bolt is rebuilt about 25 times a
 * second by midpoint displacement, so it crackles; a second strand and a few side branches make it look alive.
 */
public final class Lightning {
    private double pw, clock, regen, flash = 1;
    private double x0, y0, x1, y1, unit = 2.5;
    private final Random rnd = new Random(11);
    private final List<double[]> strands = new ArrayList<>(); // flattened x,y pairs; first entry of each is the width factor
    private final Path2D.Double path = new Path2D.Double();
    private static final BasicStroke[] CACHE = new BasicStroke[96];

    public boolean isOn() { return pw > 0.02; }

    /** Keeps the bolt lit between the two points, or lets it fade out. */
    public void hold(boolean on, double ax, double ay, double bx, double by, double unit, double dt) {
        pw = Math.max(0, Math.min(1, pw + (on ? 1 : -1) * dt / (on ? 0.05 : 0.16)));
        if (on) { x0 = ax; y0 = ay; x1 = bx; y1 = by; this.unit = unit; }
    }

    private void bolt(List<double[]> out, double ax, double ay, double bx, double by, double disp, int depth) {
        if (depth == 0) { out.add(new double[] {bx, by}); return; }
        double mx = (ax + bx) / 2, my = (ay + by) / 2, dx = bx - ax, dy = by - ay, len = Math.hypot(dx, dy) + 1e-9;
        double off = (rnd.nextDouble() - 0.5) * 2 * disp;
        mx += -dy / len * off;
        my += dx / len * off;
        bolt(out, ax, ay, mx, my, disp * 0.55, depth - 1);
        bolt(out, mx, my, bx, by, disp * 0.55, depth - 1);
    }

    private double[] strand(double ax, double ay, double bx, double by, double disp, int depth, double width) {
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[] {ax, ay});
        bolt(pts, ax, ay, bx, by, disp, depth);
        double[] a = new double[1 + pts.size() * 2];
        a[0] = width;
        for (int i = 0; i < pts.size(); i++) { a[1 + 2 * i] = pts.get(i)[0]; a[2 + 2 * i] = pts.get(i)[1]; }
        return a;
    }

    private void rebuild() {
        strands.clear();
        double len = Math.hypot(x1 - x0, y1 - y0);
        if (len < 12) return;
        double[] main = strand(x0, y0, x1, y1, len * 0.13, 6, 1.0);
        strands.add(main);
        strands.add(strand(x0, y0, x1, y1, len * 0.09, 6, 0.55));
        int n = (main.length - 1) / 2;
        double ang = Math.atan2(y1 - y0, x1 - x0);
        for (int b = 0; b < 4; b++) { // side branches that fork off the main bolt
            int k = 8 + rnd.nextInt(Math.max(1, n - 16));
            double bx = main[1 + 2 * k], by = main[2 + 2 * k];
            double a = ang + (rnd.nextBoolean() ? 1 : -1) * (0.35 + rnd.nextDouble() * 0.8), l = len * (0.08 + rnd.nextDouble() * 0.16);
            strands.add(strand(bx, by, bx + Math.cos(a) * l, by + Math.sin(a) * l, l * 0.22, 4, 0.4));
        }
    }

    /** Rebuilds the bolt and throws sparks. */
    void update(double dt, ParticleSystem ps) {
        clock += dt;
        if (pw < 0.02) return;
        regen -= dt;
        if (regen <= 0) {
            regen = 0.04;
            rebuild();
            flash = 0.75 + 0.25 * rnd.nextDouble();
        }
        if (strands.isEmpty()) return;
        double[] m = strands.get(0);
        int n = (m.length - 1) / 2;
        for (int k = 0; k < 2; k++) {
            if (rnd.nextDouble() > dt * 60) continue;
            int i = rnd.nextInt(n);
            Particle p = new Particle();
            p.shape = Particle.Shape.CIRCLE;
            p.x = m[1 + 2 * i];
            p.y = m[2 + 2 * i];
            double a = rnd.nextDouble() * Math.PI * 2, v = 60 + rnd.nextDouble() * 240;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v;
            p.drag = 2.4;
            p.gravity = 160;
            p.size = 1.6 + rnd.nextDouble() * 2.4;
            p.trail = 0.04f;
            p.endScale = 0.3f;
            p.maxLife = p.life = 0.2 + rnd.nextDouble() * 0.3;
            p.color = rnd.nextBoolean() ? new Color(170, 210, 255) : Color.WHITE;
            p.colorEnd = new Color(90, 60, 230);
            ps.add(p);
        }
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
        if (pw < 0.02 || strands.isEmpty()) return;
        double[] w = {11, 5.2, 2.4, 1.0};
        float[] a = {0.16f, 0.38f, 0.9f, 1f};
        Color[] c = {new Color(120, 70, 255), new Color(90, 160, 255), new Color(190, 228, 255), Color.WHITE};
        double power = pw * flash;
        for (double[] s : strands) {
            path.reset();
            path.moveTo(s[1], s[2]);
            for (int i = 3; i < s.length; i += 2) path.lineTo(s[i], s[i + 1]);
            for (int k = 0; k < w.length; k++) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.min(1, a[k] * power * (s[0] > 0.9 ? 1 : 0.8))));
                g.setColor(c[k]);
                g.setStroke(stroke(unit * w[k] * s[0] * pw));
                g.draw(path);
            }
        }
        double flick = 0.85 + 0.15 * Math.sin(clock * 70);
        for (double[] e : new double[][] {{x0, y0}, {x1, y1}}) { // the fingertips glow
            blob(g, 0x6A5CFF, e[0], e[1], unit * 11 * pw * flick, 0.85 * power);
            blob(g, 0xDCEEFF, e[0], e[1], unit * 4.2 * pw * flick, 0.95 * power);
        }
        blob(g, 0x6A5CFF, (x0 + x1) / 2, (y0 + y1) / 2, Math.hypot(x1 - x0, y1 - y0) * 0.32, 0.12 * power); // light cast on the picture
        g.setComposite(AlphaComposite.SrcOver);
    }
}
