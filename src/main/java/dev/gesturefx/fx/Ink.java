package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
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
        Stroke(Color c) { color = c; }
    }

    private List<Stroke> strokes = new ArrayList<>();
    private final Stroke[] current = new Stroke[dev.gesturefx.gesture.HandSlots.N];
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
        current[0] = current[1] = null;
    }

    public void setSize(int w, int h) {
        if (layer == null || layer.getWidth() != w || layer.getHeight() != h) {
            layer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            dirty = true;
        }
    }

    public void add(int slot, double x, double y) {
        Stroke c = current[slot];
        if (c == null) {
            c = new Stroke(color());
            strokes.add(c);
            current[slot] = c;
        }
        if (!c.pts.isEmpty()) { // light smoothing so hand jitter does not show
            double[] last = c.pts.get(c.pts.size() - 1);
            x = last[0] + (x - last[0]) * 0.55;
            y = last[1] + (y - last[1]) * 0.55;
        }
        c.pts.add(new double[] {x, y});
        curX = x;
        curY = y;
        curDown = true;
        curUntil = clock + 0.12;
        if (layer != null && !dirty) {
            Graphics2D lg = layerGraphics();
            int n = c.pts.size();
            seg(lg, c.pts.get(Math.max(0, n - 2)), c.pts.get(n - 1), c.color);
            lg.dispose();
        }
    }

    public void endStroke(int slot) {
        current[slot] = null;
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
            current[0] = current[1] = null;
            dirty = true;
        }
    }

    public void clear() {
        strokes.clear();
        current[0] = current[1] = null;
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
            int n = s.pts.size();
            if (n == 1) seg(lg, s.pts.get(0), s.pts.get(0), s.color);
            for (int i = 1; i < n; i++) seg(lg, s.pts.get(i - 1), s.pts.get(i), s.color);
        }
        lg.dispose();
        dirty = false;
    }

    private static void seg(Graphics2D g, double[] a, double[] b, Color c) {
        Line2D.Double line = new Line2D.Double(a[0], a[1], b[0], b[1]);
        Color core = new Color((c.getRed() + 255 * 3) / 4, (c.getGreen() + 255 * 3) / 4, (c.getBlue() + 255 * 3) / 4);
        float[] w = {20f, 11f, 5f};
        Color[] col = {new Color(c.getRed(), c.getGreen(), c.getBlue(), 28), new Color(c.getRed(), c.getGreen(), c.getBlue(), 70), core};
        for (int i = 0; i < 3; i++) {
            g.setColor(col[i]);
            g.setStroke(new BasicStroke(w[i], BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(line);
        }
    }
}
