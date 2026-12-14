package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Permanent glowing "air drawing". One stroke per hand, a single solid colour per stroke (cycled with a thumbs up).
 * Strokes stay until erased or cleared. Everything is cached in an image layer, so a large drawing costs one blit
 * per frame; the layer is only re-rendered after an erase or clear.
 */
public final class Ink {
    public static final Color[] PALETTE = {
        new Color(0, 229, 255), new Color(255, 64, 180), new Color(255, 213, 79),
        new Color(57, 255, 110), new Color(255, 140, 40), new Color(235, 240, 255)};
    public static final String[] NAMES = {"CYAN", "MAGENTA", "YELLOW", "GREEN", "ORANGE", "WHITE"};

    private static final class Stroke {
        final List<double[]> pts = new ArrayList<>();
        final Color color;
        boolean done;              // finished: lives in the cached layer instead of being drawn live
        boolean taperStart = true, taperEnd = true;
        double scale = 1;          // pen width factor (grows as the hand comes closer to the camera)
        Stroke(Color c) { color = c; }
    }

    private static final int CHUNK = 24;  // a live stroke this long is moved into the layer and continued
    private static final double RAMP = 30; // px over which a stroke's ends taper

    private List<Stroke> strokes = new ArrayList<>();
    private final Stroke[] current = new Stroke[dev.gesturefx.gesture.HandSlots.N];
    private final double[] penScale = new double[dev.gesturefx.gesture.HandSlots.N]; // smoothed width factor per hand
    private int colorIdx;
    private BufferedImage layer;
    private boolean dirty;
    private double clock;

    // transient overlays (pen tip, eraser, clear progress), valid for a moment after each call
    private double curX, curY, curUntil = -1;
    private boolean curDown;
    private double eraX, eraY, eraR, eraUntil = -1;
    private double proX, proY, proP, proUntil = -1;

    public Color color() { return PALETTE[colorIdx]; }

    public String colorName() { return NAMES[colorIdx]; }

    /** Next ink colour; the stroke being drawn (if any) ends so the new colour starts fresh. */
    public void nextColor() {
        colorIdx = (colorIdx + 1) % PALETTE.length;
        for (int i = 0; i < current.length; i++) endStroke(i);
    }

    public void setSize(int w, int h) {
        if (layer == null || layer.getWidth() != w || layer.getHeight() != h) {
            layer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            dirty = true;
        }
    }

    public void add(int slot, double x, double y, double widthScale) {
        Stroke c = current[slot];
        if (c == null) {
            penScale[slot] = widthScale; // a fresh stroke starts at the current size
            c = new Stroke(color());
            c.scale = widthScale;
            strokes.add(c);
            current[slot] = c;
        } else {
            penScale[slot] += (widthScale - penScale[slot]) * 0.25;
            if (Math.abs(penScale[slot] / c.scale - 1) > 0.12 && c.pts.size() > 1) { // width changed: continue in a new segment
                Stroke next = new Stroke(c.color);
                next.taperStart = false;
                next.scale = penScale[slot];
                next.pts.add(c.pts.get(c.pts.size() - 1));
                c.taperEnd = false;
                commit(c);
                strokes.add(next);
                current[slot] = next;
                c = next;
            }
        }
        curX = x;
        curY = y;
        curDown = true;
        curUntil = clock + 0.12;
        int n = c.pts.size();
        if (n > 0) {
            double[] last = c.pts.get(n - 1);
            if (Math.hypot(x - last[0], y - last[1]) < 1.5) return; // the hand is hovering: no new vertex
        }
        c.pts.add(new double[] {x, y});
        if (c.pts.size() > CHUNK) { // keep the live (re-drawn every frame) part short: bake it and carry on from its end
            Stroke next = new Stroke(c.color);
            next.taperStart = false;
            next.pts.add(c.pts.get(c.pts.size() - 1));
            c.taperEnd = false;
            commit(c);
            strokes.add(next);
            current[slot] = next;
        }
    }

    public void endStroke(int slot) {
        Stroke c = current[slot];
        current[slot] = null;
        if (c != null) commit(c);
    }

    /** Move a finished stroke into the cached layer. */
    private void commit(Stroke s) {
        if (s.done) return;
        s.done = true;
        if (layer != null && !dirty) {
            Graphics2D lg = layerGraphics();
            drawStroke(lg, s);
            lg.dispose();
        } else {
            dirty = true;
        }
    }

    /** Remove ink within radius r of (x, y); strokes are split where they are cut. */
    public void erase(double x, double y, double r) {
        List<Stroke> out = new ArrayList<>(strokes.size());
        boolean changed = false;
        for (Stroke s : strokes) {
            boolean hit = false;
            for (double[] p : s.pts) {
                if (Math.hypot(p[0] - x, p[1] - y) <= r) { hit = true; break; }
            }
            if (!hit) { out.add(s); continue; }
            changed = true;
            Stroke part = new Stroke(s.color);
            for (double[] p : s.pts) {
                if (Math.hypot(p[0] - x, p[1] - y) <= r) {
                    if (!part.pts.isEmpty()) { out.add(part); part = new Stroke(s.color); }
                } else {
                    part.pts.add(p);
                }
            }
            if (!part.pts.isEmpty()) out.add(part);
        }
        eraX = x;
        eraY = y;
        eraR = r;
        eraUntil = clock + 0.12;
        if (changed) {
            strokes = out;
            for (Stroke st : strokes) st.done = true;
            java.util.Arrays.fill(current, null);
            dirty = true;
        }
    }

    public void clear() {
        strokes.clear();
        java.util.Arrays.fill(current, null);
        dirty = true;
    }

    public void clearProgress(double x, double y, double p) {
        proX = x;
        proY = y;
        proP = p;
        proUntil = clock + 0.12;
    }

    public void update(double dt) {
        clock += dt;
    }

    public void render(Graphics2D g) {
        if (layer != null) {
            if (dirty) redraw();
            g.setComposite(AlphaComposite.SrcOver);
            g.drawImage(layer, 0, 0, null);
        }
        g.setComposite(AlphaComposite.SrcOver);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        for (Stroke st : strokes) {
            if (!st.done) drawStroke(g, st); // strokes still being written
        }
        if (clock < curUntil) { // pen tip in the current colour
            g.setColor(Color.WHITE);
            g.fill(new Ellipse2D.Double(curX - 3.5, curY - 3.5, 7, 7));
            g.setColor(color());
            g.setStroke(new BasicStroke(2.5f));
            g.draw(new Ellipse2D.Double(curX - 11, curY - 11, 22, 22));
        }
        if (clock < eraUntil) { // eraser: a white ring the size of the erased area
            g.setColor(new Color(255, 255, 255, 40));
            g.fill(new Ellipse2D.Double(eraX - eraR, eraY - eraR, 2 * eraR, 2 * eraR));
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {8f, 6f}, 0f));
            g.draw(new Ellipse2D.Double(eraX - eraR, eraY - eraR, 2 * eraR, 2 * eraR));
        }
        if (clock < proUntil) { // hold-to-clear progress ring
            double r = 44;
            g.setStroke(new BasicStroke(7f));
            g.setColor(new Color(255, 255, 255, 60));
            g.draw(new Ellipse2D.Double(proX - r, proY - r, 2 * r, 2 * r));
            g.setColor(new Color(255, 90, 90));
            g.setStroke(new BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Arc2D.Double(proX - r, proY - r, 2 * r, 2 * r, 90, -360 * Math.min(1, proP), Arc2D.OPEN));
        }
    }

    // ------------------------------------------------------------------ layer drawing

    private Graphics2D layerGraphics() {
        Graphics2D lg = layer.createGraphics();
        lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return lg;
    }

    private void redraw() {
        Graphics2D lg = layerGraphics();
        lg.setComposite(AlphaComposite.Clear);
        lg.fillRect(0, 0, layer.getWidth(), layer.getHeight());
        lg.setComposite(AlphaComposite.SrcOver);
        for (Stroke s : strokes) {
            if (s.done) drawStroke(lg, s);
        }
        lg.dispose();
        dirty = false;
    }

    // glow passes, widest first: width, alpha; the last pass is the bright core
    private static final float[] W = {24f, 14f, 7.5f, 3.4f};
    private static final int[] A = {24, 58, 140, 255};

    private double[] fx = new double[256], fy = new double[256], fl = new double[256]; // flattened curve + arc length
    private int fn;

    private void flat(double x, double y) {
        if (fn == fx.length) {
            fx = java.util.Arrays.copyOf(fx, fn * 2);
            fy = java.util.Arrays.copyOf(fy, fn * 2);
            fl = java.util.Arrays.copyOf(fl, fn * 2);
        }
        fx[fn] = x;
        fy[fn] = y;
        fl[fn] = fn == 0 ? 0 : fl[fn - 1] + Math.hypot(x - fx[fn - 1], y - fy[fn - 1]);
        fn++;
    }

    /**
     * Stroke as a smooth curve: centripetal Catmull-Rom through the points (so a 10 Hz hand trace stays round instead of
     * angular), flattened to a polyline, drawn as ONE path per pass (no overlapping caps, so no beads in the glow), with
     * the two ends tapering in width.
     */
    private void drawStroke(Graphics2D g, Stroke s) {
        int n = s.pts.size();
        if (n == 0) return;
        Color c = s.color;
        double sc = s.scale;
        if (n == 1) {
            double[] p = s.pts.get(0);
            for (int k = 0; k < W.length; k++) {
                g.setColor(pass(c, k));
                double r = W[k] * sc * 0.5;
                g.fill(new Ellipse2D.Double(p[0] - r, p[1] - r, 2 * r, 2 * r));
            }
            return;
        }
        fn = 0;
        flat(s.pts.get(0)[0], s.pts.get(0)[1]);
        for (int i = 0; i < n - 1; i++) {
            double[] p1 = s.pts.get(i), p2 = s.pts.get(i + 1);
            double[] p0 = i > 0 ? s.pts.get(i - 1) : new double[] {2 * p1[0] - p2[0], 2 * p1[1] - p2[1]};
            double[] p3 = i + 2 < n ? s.pts.get(i + 2) : new double[] {2 * p2[0] - p1[0], 2 * p2[1] - p1[1]};
            double len = Math.hypot(p2[0] - p1[0], p2[1] - p1[1]);
            int sub = (int) Math.max(2, Math.min(10, Math.ceil(len / 8)));
            double t0 = 0, t1 = t0 + Math.sqrt(Math.hypot(p1[0] - p0[0], p1[1] - p0[1])), t2 = t1 + Math.sqrt(len),
                t3 = t2 + Math.sqrt(Math.hypot(p3[0] - p2[0], p3[1] - p2[1]));
            for (int k = 1; k <= sub; k++) {
                double t = t1 + (t2 - t1) * k / sub;
                double[] pt = catmull(p0, p1, p2, p3, t0, t1, t2, t3, t);
                flat(pt[0], pt[1]);
            }
        }
        double total = fl[fn - 1];
        double r0 = s.taperStart ? RAMP : 0, r1 = s.done && s.taperEnd ? RAMP : 0;
        boolean ramps = total > (r0 + r1) * 1.3 && (r0 > 0 || r1 > 0);
        for (int k = 0; k < W.length; k++) {
            g.setColor(pass(c, k));
            if (!ramps) { // short stroke: round ends, unless it continues a baked chunk (butt ends meet without a doubled-alpha dot)
                g.setStroke(new BasicStroke((float) (W[k] * sc), s.taperStart && s.taperEnd ? BasicStroke.CAP_ROUND : BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL));
                g.draw(path(0, fn - 1, 0, total));
                continue;
            }
            // body at full width, ends as short pieces with growing/shrinking width
            double bs = r0, be = total - r1;
            g.setStroke(new BasicStroke((float) (W[k] * sc), BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL)); // vertices are ~8 px apart: bevel joins are invisible and far cheaper than round
            g.draw(path(0, fn - 1, bs, be));
            for (int e = 0; e < 2; e++) {
                double len = e == 0 ? r0 : r1;
                if (len == 0) continue; // butt end: a chunk joint or the live pen tip
                int pieces = 3;
                for (int q = 0; q < pieces; q++) {
                    double u0 = (double) q / pieces, u1 = (double) (q + 1) / pieces;
                    double a0 = e == 0 ? u0 * len : total - len + (1 - u1) * len;
                    double a1 = e == 0 ? u1 * len + 0.5 : total - len + (1 - u0) * len + 0.5;
                    double u = (q + 0.5) / pieces; // 0 at the very tip, 1 at the body (q counts from the tip)
                    float wd = (float) Math.max(1.2, W[k] * sc * (0.28 + 0.72 * u));
                    g.setStroke(new BasicStroke(wd, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.draw(path(0, fn - 1, a0, Math.min(total, a1)));
                }
            }
        }
    }

    private final java.awt.geom.Path2D.Double pathBuf = new java.awt.geom.Path2D.Double();

    /** Part of the flattened polyline between arc lengths [from, to]. */
    private java.awt.geom.Path2D.Double path(int i0, int i1, double from, double to) {
        java.awt.geom.Path2D.Double p = pathBuf;
        p.reset();
        boolean started = false;
        for (int i = i0; i < i1; i++) {
            double l0 = fl[i], l1 = fl[i + 1];
            if (l1 < from || l0 > to) continue;
            double a = l1 > l0 ? Math.max(0, (from - l0) / (l1 - l0)) : 0, b = l1 > l0 ? Math.min(1, (to - l0) / (l1 - l0)) : 1;
            double ax = fx[i] + (fx[i + 1] - fx[i]) * a, ay = fy[i] + (fy[i + 1] - fy[i]) * a;
            double bx = fx[i] + (fx[i + 1] - fx[i]) * b, by = fy[i] + (fy[i + 1] - fy[i]) * b;
            if (!started) { p.moveTo(ax, ay); started = true; }
            p.lineTo(bx, by);
        }
        if (!started) { p.moveTo(fx[i0], fy[i0]); p.lineTo(fx[i0] + 0.01, fy[i0]); }
        return p;
    }

    private static double[] catmull(double[] p0, double[] p1, double[] p2, double[] p3, double t0, double t1, double t2, double t3, double t) {
        double[] r = new double[2];
        for (int d = 0; d < 2; d++) {
            double a1 = lerp(p0[d], p1[d], t0, t1, t), a2 = lerp(p1[d], p2[d], t1, t2, t), a3 = lerp(p2[d], p3[d], t2, t3, t);
            double b1 = lerp(a1, a2, t0, t2, t), b2 = lerp(a2, a3, t1, t3, t);
            r[d] = lerp(b1, b2, t1, t2, t);
        }
        return r;
    }

    private static double lerp(double a, double b, double ta, double tb, double t) {
        return tb - ta < 1e-9 ? a : a + (b - a) * (t - ta) / (tb - ta);
    }

    private static Color pass(Color c, int k) {
        if (k == W.length - 1) { // core: the colour pushed towards white
            return new Color((c.getRed() + 255 * 3) / 4, (c.getGreen() + 255 * 3) / 4, (c.getBlue() + 255 * 3) / 4, A[k]);
        }
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), A[k]);
    }
}
