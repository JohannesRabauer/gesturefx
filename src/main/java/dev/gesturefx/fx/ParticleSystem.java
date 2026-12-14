package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.Rectangle;

/**
 * Fixed-capacity particle store: no per-frame allocation in update/render (sprites are cached, shapes reused), physics
 * in sub-steps of at most 1/60 s so the result does not depend on the frame rate.
 */
public final class ParticleSystem {
    private static final int MAX = 3000;
    private static final double MAX_STEP = 1.0 / 60;
    private static final Composite[] ALPHA = new Composite[33];

    static {
        for (int i = 0; i < ALPHA.length; i++) ALPHA[i] = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, i / 32f);
    }

    private final Particle[] ps = new Particle[MAX];
    private int n;
    private int phaseSeed = 12345;
    private int viewW, viewH;
    // render-cost governor: when drawing the particles takes longer than the budget, a stable random subset is skipped
    private static final double BUDGET_MS = 5.0;
    private double costMs, lod = 1;

    private final AffineTransform at = new AffineTransform();
    private final Line2D.Double line = new Line2D.Double();
    private final Ellipse2D.Double oval = new Ellipse2D.Double();
    private final Path2D.Float quad = new Path2D.Float();
    private final BasicStroke[] strokes = new BasicStroke[200];

    public void add(Particle p) {
        if (n >= MAX) return;
        phaseSeed = phaseSeed * 1103515245 + 12345;
        p.phase = ((phaseSeed >>> 8) & 0xFFFF) / 65536f * 6.2832f;
        ps[n++] = p;
    }

    /** Add a particle that was "born" {@code age} seconds ago, so per-frame emission spreads over the frame instead of clumping. */
    public void add(Particle p, double age) {
        if (age > 0 && !p.update(age)) return;
        add(p);
    }

    /** Frame size, so particles that left the picture for good are dropped instead of simulated and drawn. */
    public void viewport(int w, int h) {
        viewW = w;
        viewH = h;
    }

    public int count() {
        return n;
    }

    /** Removes every particle within r of (x, y) except the immune ones. @return how many were removed */
    public int erase(double x, double y, double r) {
        double r2 = r * r;
        int w = 0;
        for (int i = 0; i < n; i++) {
            Particle p = ps[i];
            double dx = p.x - x, dy = p.y - y;
            if (!p.immune && dx * dx + dy * dy <= r2) continue;
            ps[w++] = p;
        }
        int removed = n - w;
        for (int i = w; i < n; i++) ps[i] = null;
        n = w;
        return removed;
    }

    public void update(double dt) {
        int steps = Math.max(1, Math.min(8, (int) Math.ceil(dt / MAX_STEP - 1e-9)));
        double sdt = dt / steps;
        int w = 0;
        for (int i = 0; i < n; i++) {
            Particle p = ps[i];
            boolean alive = true;
            for (int s = 0; s < steps && alive; s++) alive = p.update(sdt);
            if (alive && gone(p)) alive = false;
            if (alive) ps[w++] = p;
        }
        for (int i = w; i < n; i++) ps[i] = null;
        n = w;
    }

    private boolean gone(Particle p) {
        if (viewW == 0 || p.shape == Particle.Shape.RING) return false;
        return (p.y > viewH + 160 && p.vy > 0 && p.gravity >= 0) || (p.y < -160 && p.vy < 0 && p.gravity <= 0)
            || (p.x < -300 && p.vx < 0) || (p.x > viewW + 300 && p.vx > 0);
    }

    private BasicStroke stroke(double w) {
        int k = Math.max(1, Math.min(strokes.length - 1, (int) Math.round(w * 2)));
        if (strokes[k] == null) strokes[k] = new BasicStroke(k / 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        return strokes[k];
    }

    private static Composite alpha(double a) {
        return ALPHA[Math.max(0, Math.min(32, (int) Math.round(a * 32)))];
    }

    /** Fraction of particles currently drawn (1 = all); drops when the last frames' cost exceeded the budget. */
    public double detail() {
        return lod;
    }

    public void render(Graphics2D g) {
        if (n == 0) return;
        long t0 = System.nanoTime();
        if (costMs > BUDGET_MS * 1.15) lod = Math.max(0.2, lod * 0.92);
        else if (costMs < BUDGET_MS * 0.75) lod = Math.min(1, lod * 1.04 + 0.005);
        double keep = lod * 6.2832; // compared with each particle's fixed random phase
        Rectangle vb = g.getClipBounds(); // no clip set: nothing is culled
        double x0 = vb == null ? -1e9 : vb.x - 120, y0 = vb == null ? -1e9 : vb.y - 120;
        double x1 = vb == null ? 1e9 : vb.x + vb.width + 120, y1 = vb == null ? 1e9 : vb.y + vb.height + 120;
        for (int i = 0; i < n; i++) {
            Particle p = ps[i];
            if (p.shape != Particle.Shape.RING && (p.x < x0 || p.x > x1 || p.y < y0 || p.y > y1)) continue;
            if (p.phase > keep && p.shape != Particle.Shape.RING) continue;
            double a = p.alpha();
            if (a < 0.03) continue;
            double s = p.scaledSize();
            if (s <= 0.2) continue;
            switch (p.shape) {
                case CIRCLE -> {
                    int rgb = p.rgb();
                    if (p.trail > 0) streak(g, p, rgb, s, a);
                    g.setComposite(alpha(a));
                    Sprites.Sprite sp = Sprites.get(Sprites.GLOW, 0, rgb, s * 1.4);
                    g.drawImage(sp.img(), (int) Math.round(p.x - sp.half()), (int) Math.round(p.y - sp.half()), null);
                }
                case STAR, HEART -> {
                    int rgb = p.rgb();
                    if (p.trail > 0) streak(g, p, rgb, s * 0.6, a);
                    g.setComposite(alpha(a));
                    boolean star = p.shape == Particle.Shape.STAR;
                    int bin;
                    if (star) {
                        double u = (p.rot % (Math.PI / 2)) / (Math.PI / 2);
                        bin = (int) Math.round((u < 0 ? u + 1 : u) * Sprites.STAR_BINS) % Sprites.STAR_BINS;
                    } else {
                        bin = Math.max(0, Math.min(Sprites.HEART_BINS - 1, (int) Math.round(p.rot / 0.125) + Sprites.HEART_BINS / 2));
                    }
                    Sprites.Sprite sp = Sprites.get(star ? Sprites.STAR : Sprites.HEART, bin, rgb, s);
                    g.drawImage(sp.img(), (int) Math.round(p.x - sp.half()), (int) Math.round(p.y - sp.half()), null);
                }
                case RECT -> confetti(g, p, s, a);
                case RING -> ring(g, p, s, a);
            }
        }
        g.setComposite(AlphaComposite.SrcOver);
        costMs += ((System.nanoTime() - t0) / 1e6 - costMs) * 0.3;
    }

    /** Fading motion streak behind a fast particle: two segments, the tail thinner and fainter. */
    private void streak(Graphics2D g, Particle p, int rgb, double s, double a) {
        double sp = Math.hypot(p.vx, p.vy);
        if (sp < 80) return;
        double k = p.trail, mx = p.x - p.vx * k * 0.5, my = p.y - p.vy * k * 0.5, tx = p.x - p.vx * k, ty = p.y - p.vy * k;
        Color c = new Color(rgb);
        g.setColor(c);
        g.setComposite(alpha(a * 0.55));
        g.setStroke(stroke(Math.max(1, s * 1.1)));
        line.setLine(p.x, p.y, mx, my);
        g.draw(line);
        g.setComposite(alpha(a * 0.22));
        g.setStroke(stroke(Math.max(1, s * 0.7)));
        line.setLine(mx, my, tx, ty);
        g.draw(line);
    }

    private void confetti(Graphics2D g, Particle p, double s, double a) {
        double cf = Math.cos(p.flutter), ac = Math.abs(cf);
        // fake 3D tumble: thickness follows |cos|; sheets facing away are darker
        int tb = Math.min(2, (int) (ac * 3)), sb = (cf > 0 ? 2 : 0) + (ac > 0.5 ? 1 : 0);
        double u = (p.rot % Math.PI) / Math.PI;
        int rb = (int) Math.round((u < 0 ? u + 1 : u) * Sprites.CONF_BINS) % Sprites.CONF_BINS;
        Sprites.Sprite sp = Sprites.get(Sprites.CONFETTI, rb * 12 + tb * 4 + sb, p.color.getRGB() & 0xFFFFFF, s / 2);
        g.setComposite(alpha(a));
        g.drawImage(sp.img(), (int) Math.round(p.x - sp.half()), (int) Math.round(p.y - sp.half()), null);
    }

    /** Shockwave ring: coloured body with a bright core line; thins and fades as it expands (one wide soft halo stroke cost 3x the rest). */
    private void ring(Graphics2D g, Particle p, double s, double a) {
        if (s > 4000) return;
        double t = p.t();
        a *= Math.pow(Math.max(0, t), 1.1); // ease out instead of a plateau then cliff
        double w = Math.max(1.5, s * 0.055 * (0.45 + 0.55 * t));
        if (viewW > 0) { // ring has grown past the farthest corner of the frame: nothing of it is visible
            double fx = Math.max(p.x, viewW - p.x), fy = Math.max(p.y, viewH - p.y);
            if (s - w * 3 > Math.hypot(fx, fy)) return;
        }
        oval.setFrame(p.x - s, p.y - s, 2 * s, 2 * s);
        Color c = p.color;
        g.setColor(c);
        if (s < 200 && lod > 0.5) { // soft halo only while the ring is small: a wide stroke on a screen-sized ring costs several ms
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            g.setComposite(alpha(a * 0.2));
            g.setStroke(stroke(w * 2.8));
            g.draw(oval);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        }
        g.setComposite(alpha(a * 0.9));
        g.setStroke(stroke(w));
        g.draw(oval);
        if (s < 250 && lod > 0.5) {
            g.setColor(Sprites.mix(c, Color.WHITE, 0.65f)); // hot core line
            g.setComposite(alpha(a * 0.75));
            g.setStroke(stroke(Math.max(1, w * 0.35)));
            g.draw(oval);
        }
    }
}
