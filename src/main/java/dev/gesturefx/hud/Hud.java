package dev.gesturefx.hud;

import dev.gesturefx.analysis.EventLog;
import dev.gesturefx.analysis.Snapshot;
import dev.gesturefx.tracking.Face;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.List;

/** Draws the glass dashboard on top of the video, in window coordinates (crisp at any size). */
public final class Hud {
    /** Per-frame facts that are not part of the face snapshot. */
    public record Info(double fps, double latencyMs, int hands, String gesture, double time, boolean calm,
                       int mode, boolean faceOn, boolean overlayOn, boolean guideOn,
                       String modeHint, String vcamStatus,
                       int people, int peopleSeen, String timing) {
        /** Without the debug timing line. */
        public Info(double fps, double latencyMs, int hands, String gesture, double time, boolean calm,
                    int mode, boolean faceOn, boolean overlayOn, boolean guideOn,
                    String modeHint, String vcamStatus, int people, int peopleSeen) {
            this(fps, latencyMs, hands, gesture, time, calm, mode, faceOn, overlayOn, guideOn, modeHint, vcamStatus, people, peopleSeen, null);
        }

        /** Single-person form (previews). */
        public Info(double fps, double latencyMs, int hands, String gesture, double time, boolean calm,
                    int mode, boolean faceOn, boolean overlayOn, boolean guideOn,
                    String modeHint, String vcamStatus) {
            this(fps, latencyMs, hands, gesture, time, calm, mode, faceOn, overlayOn, guideOn, modeHint, vcamStatus, 1, 1, null);
        }

        /** Hand tracking is on whenever a gesture group is selected. */
        public boolean handsOn() { return mode >= 0; }
    }

    /** Number of top-bar toggle buttons: 0-3 = gesture groups (radio), 4 = face, 5 = overlay, 6 = guide. */
    public static final int BUTTONS = 7;
    private final java.awt.geom.Rectangle2D.Double[] buttonRects = new java.awt.geom.Rectangle2D.Double[BUTTONS];
    private volatile int hover = -1;
    private volatile boolean buttonsShown;

    /** @return index of the toggle button under the point, or -1 (only while the HUD is drawn). */
    public int buttonAt(double x, double y) {
        if (!buttonsShown) return -1;
        for (int i = 0; i < BUTTONS; i++) {
            java.awt.geom.Rectangle2D.Double r = buttonRects[i];
            if (r != null && r.contains(x, y)) return i;
        }
        return -1;
    }

    public void setHover(int index) {
        hover = index;
    }

    private double s = 1; // layout scale (1.0 at 720p)

    public void draw(Graphics2D g, int W, int H, Snapshot sn, List<EventLog.Item> events, Info info) {
        buttonsShown = false;
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        s = Math.max(0.85, Math.min(1.6, H / 720.0));

        double m = 16 * s, colW = 292 * s;
        topBar(g, W, m, info, sn);

        // left column
        double y = 60 * s;
        double h1 = emotionPanel(g, m, y, colW, sn);
        double needG = (34 + 17 * info.modeHint().split("\\s+/\\s+").length) * s;
        double gazeH = 36 * s + (colW - 28 * s) * 9 / 16 + 52 * s;
        // a group with many gestures (MUSIC) gets the room of the gaze map, so that none is cut off at the bottom
        boolean showGaze = y + h1 + 10 * s + gazeH + 10 * s + needG <= H - 28 * s;
        double h2 = showGaze ? gazePanel(g, m, y + h1 + 10 * s, colW, sn) : 0;
        double gy = y + h1 + h2 + (showGaze ? 20 : 10) * s;
        double hg = groupPanel(g, m, gy, colW, info);

        // right column
        double rx = W - m - colW;
        y = 60 * s;
        y += headPanel(g, rx, y, colW, sn) + 10 * s;
        y += blinkPanel(g, rx, y, colW, sn) + 10 * s;
        y += signalsPanel(g, rx, y, colW, sn) + 10 * s;
        logPanel(g, rx, y, colW, Math.max(110 * s, H - y - m), events, info.time());

        // bottom centre
        double tx = m + colW + 12 * s, tw = rx - 12 * s - tx;
        if (tw > 300 * s) timelinePanel(g, tx, H - m - 146 * s, tw, 130 * s, sn);
        hints(g, W / 2.0, H - 8 * s);
        if (info.faceOn() && !info.guideOn() && tw > 300 * s) faceStrip(g, tx + tw / 2, H - m - 156 * s);
        if (info.guideOn()) guide(g, W, H, info);
    }

    // ------------------------------------------------------------------ top bar

    private void topBar(Graphics2D g, int W, double m, Info info, Snapshot sn) {
        double y = 34 * s;
        g.setFont(Theme.bold(22 * s));
        g.setColor(new Color(0, 0, 0, 160));
        g.drawString("GESTUREFX", (float) (m + 1), (float) (y + 1));
        g.setColor(Theme.PRIMARY);
        g.drawString("GESTUREFX", (float) m, (float) y);
        double x = m + g.getFontMetrics().stringWidth("GESTUREFX") + 10 * s;
        g.setFont(Theme.label(13 * s));
        g.setColor(Theme.FG);
        g.drawString("// VISION", (float) x, (float) y);
        x += g.getFontMetrics().stringWidth("// VISION") + 16 * s;

        double pulse = info.calm() ? 1 : 0.55 + 0.45 * Math.sin(info.time() * 4);
        g.setColor(Theme.alpha(Theme.ALERT, pulse));
        g.fillOval((int) x, (int) (y - 10 * s), (int) (9 * s), (int) (9 * s));
        g.setColor(Theme.FG);
        g.drawString("LIVE", (float) (x + 15 * s), (float) y);
        x += 15 * s + g.getFontMetrics().stringWidth("LIVE") + 22 * s;

        // toggle buttons: [1] HANDS  [2] FACE  [3] OVERLAY, each with an explicit ON / OFF word
        String[] names = {"HAPPY", "HERO", "DRAW", "MUSIC", "FACE", "OVERLAY", "GUIDE"};
        boolean[] on = {info.mode() == 0, info.mode() == 1, info.mode() == 2, info.mode() == 3, info.faceOn(), info.overlayOn(), info.guideOn()};
        Color[] accent = {Theme.MAGENTA, Theme.ALERT, Theme.PRIMARY, Theme.AMBER, new Color(180, 140, 255), Theme.CYAN, Theme.FG};
        g.setFont(Theme.label(13 * s));
        FontMetrics fm = g.getFontMetrics();
        double bx = x, bh = 28 * s, by = 17 * s;
        for (int i = 0; i < BUTTONS; i++) {
            String label = (i + 1) + " " + names[i];
            String state = on[i] ? "ON" : "OFF";
            double bw = fm.stringWidth(label) + fm.stringWidth("OFF") + 30 * s;
            buttonRects[i] = new java.awt.geom.Rectangle2D.Double(bx, by, bw, bh);
            boolean hov = hover == i;
            RoundRectangle2D.Double shape = new RoundRectangle2D.Double(bx, by, bw, bh, 9 * s, 9 * s);
            glass(g, bx, by, bw, bh, 9 * s);
            if (on[i]) {
                g.setColor(Theme.alpha(accent[i], hov ? 0.30 : 0.18));
                g.fill(shape);
            } else if (hov) {
                g.setColor(new Color(255, 255, 255, 30));
                g.fill(shape);
            }
            g.setColor(on[i] ? accent[i] : (hov ? Theme.FG : Theme.BORDER));
            g.setStroke(new BasicStroke((float) (hov || on[i] ? 1.6 * s : 1)));
            g.draw(shape);
            g.setStroke(new BasicStroke(1f));
            g.setColor(on[i] ? Theme.FG : Theme.MUTED);
            g.drawString(label, (float) (bx + 12 * s), (float) (by + bh / 2 + 4.5 * s));
            g.setColor(on[i] ? accent[i] : Theme.MUTED);
            g.drawString(state, (float) (bx + bw - 12 * s - fm.stringWidth(state)), (float) (by + bh / 2 + 4.5 * s));
            bx += bw + 6 * s;
            if (i == 3) bx += 8 * s; // visual gap between the gesture groups and the toggles
        }
        buttonsShown = true;
        double limit = bx + 4 * s;

        // status chips, right aligned; drop the least important ones when the window is narrow
        String[] chips = {
            String.format("FPS %.0f", info.fps()),
            String.format("LAT %.0f MS", info.latencyMs()),
            "HANDS " + (info.handsOn() ? String.valueOf(info.hands()) : "OFF"),
            sn.present() ? "FACE LOCKED" : "NO FACE",
            "GESTURE " + (info.handsOn() ? info.gesture().toUpperCase() : "OFF"),
            "VCAM " + info.vcamStatus().toUpperCase(),
            "PEOPLE " + info.peopleSeen() + " (MAX " + info.people() + ")"};
        Color vt = info.vcamStatus().startsWith("ON") ? Theme.PRIMARY : info.vcamStatus().startsWith("ERROR") ? Theme.ALERT : Theme.MUTED;
        Color[] tint = {Theme.FG, Theme.FG, Theme.FG, sn.present() ? Theme.PRIMARY : Theme.ALERT, Theme.CYAN, vt, info.peopleSeen() > 0 ? Theme.PRIMARY : Theme.MUTED};
        int[] priority = {4, 5, 3, 0, 6, 2, 1}; // draw order from the right
        double right = W - m;
        boolean[] show = new boolean[chips.length];
        double need = 0;
        for (int i : priority) {
            double w = fm.stringWidth(chips[i]) + 20 * s + 8 * s;
            if (right - need - w < limit) continue;
            need += w;
            show[i] = true;
        }
        for (int i = chips.length - 1; i >= 0; i--) {
            if (!show[i]) continue;
            double w = fm.stringWidth(chips[i]) + 20 * s, h = 26 * s;
            double cx = right - w;
            glass(g, cx, 18 * s, w, h, 8 * s);
            g.setColor(tint[i]);
            g.drawString(chips[i], (float) (cx + 10 * s), (float) (18 * s + h / 2 + 4.5 * s));
            right = cx - 8 * s;
        }
        if (info.timing() != null) { // debug (D): per-stage milliseconds, right-aligned under the chips
            g.setFont(Theme.label(11 * s));
            g.setColor(Theme.MUTED);
            g.drawString(info.timing(), (float) (W - m - g.getFontMetrics().stringWidth(info.timing())), (float) (62 * s));
        }
    }

    // ------------------------------------------------------------------ left column

    private double emotionPanel(Graphics2D g, double x, double y, double w, Snapshot sn) {
        double h = 262 * s;
        panel(g, x, y, w, h, "EMOTION", Theme.MAGENTA);
        double px = x + 14 * s, pw = w - 28 * s;

        String dom = sn.present() ? Face.EMOTIONS[sn.dominant()] : "NO FACE";
        g.setFont(Theme.bold(30 * s));
        g.setColor(sn.present() ? Theme.EMOTION[sn.dominant()] : Theme.MUTED);
        g.drawString(dom, (float) px, (float) (y + 64 * s));
        if (sn.present()) {
            g.setFont(Theme.font(20 * s));
            g.setColor(Theme.FG);
            String pct = String.format("%.0f%%", sn.emotion()[sn.dominant()] * 100);
            g.drawString(pct, (float) (px + pw - g.getFontMetrics().stringWidth(pct)), (float) (y + 62 * s));
        }

        double ry = y + 84 * s, rowH = 24 * s;
        for (int i = 0; i < 7; i++) {
            boolean top = sn.present() && i == sn.dominant();
            double v = sn.present() ? sn.emotion()[i] : 0;
            g.setFont(Theme.font(13 * s));
            g.setColor(top ? Theme.FG : Theme.MUTED);
            g.drawString(Face.EMOTIONS[i], (float) px, (float) (ry + i * rowH + 11 * s));
            bar(g, px + 76 * s, ry + i * rowH + 2 * s, pw - 76 * s - 44 * s, 10 * s, v, Theme.EMOTION[i]);
            String p = String.format("%3.0f%%", v * 100);
            g.setColor(top ? Theme.FG : Theme.MUTED);
            g.drawString(p, (float) (px + pw - g.getFontMetrics().stringWidth(p)), (float) (ry + i * rowH + 11 * s));
        }
        return h;
    }

    private double gazePanel(Graphics2D g, double x, double y, double w, Snapshot sn) {
        double mapW = w - 28 * s, mapH = mapW * 9 / 16;
        double h = 36 * s + mapH + 52 * s;
        panel(g, x, y, w, h, "GAZE  /  ATTENTION", Theme.CYAN);
        double mx = x + 14 * s, my = y + 38 * s;

        // screen map
        g.setColor(new Color(0, 0, 0, 110));
        g.fill(new RoundRectangle2D.Double(mx, my, mapW, mapH, 6 * s, 6 * s));
        int gw = 32, gh = 18;
        double cw = mapW / gw, ch = mapH / gh;
        if (sn.heatMax() > 0.02f) {
            for (int j = 0; j < gh; j++) {
                for (int i = 0; i < gw; i++) {
                    double t = sn.heat()[j][i] / sn.heatMax();
                    if (t < 0.05) continue;
                    g.setColor(heatColor(t));
                    g.fill(new RoundRectangle2D.Double(mx + i * cw + 0.5, my + j * ch + 0.5, cw - 1, ch - 1, 2, 2));
                }
            }
        }
        g.setStroke(new BasicStroke((float) Math.max(1, s * 0.8)));
        g.setColor(new Color(255, 255, 255, 22));
        for (int k = 1; k < 4; k++) {
            g.draw(new java.awt.geom.Line2D.Double(mx + mapW * k / 4, my, mx + mapW * k / 4, my + mapH));
            g.draw(new java.awt.geom.Line2D.Double(mx, my + mapH * k / 4, mx + mapW, my + mapH * k / 4));
        }
        // attention zone (centre)
        g.setColor(Theme.alpha(Theme.PRIMARY, 0.55));
        g.setStroke(new BasicStroke((float) Math.max(1, s), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10,
            new float[] {(float) (4 * s), (float) (4 * s)}, 0));
        g.draw(new RoundRectangle2D.Double(mx + mapW * 0.2, my + mapH * 0.18, mapW * 0.6, mapH * 0.64, 4, 4));
        g.setStroke(new BasicStroke(1f));
        g.setColor(Theme.alpha(Theme.CYAN, 0.7));
        g.draw(new RoundRectangle2D.Double(mx, my, mapW, mapH, 6 * s, 6 * s));

        if (sn.present()) {
            double[][] tr = sn.gazeTrail();
            for (int i = 1; i < tr.length; i++) {
                g.setColor(Theme.alpha(Theme.CYAN, 0.55 * i / tr.length));
                g.setStroke(new BasicStroke((float) (2 * s), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(new java.awt.geom.Line2D.Double(mx + tr[i - 1][0] * mapW, my + tr[i - 1][1] * mapH,
                    mx + tr[i][0] * mapW, my + tr[i][1] * mapH));
            }
            double gx = mx + sn.gazeX() * mapW, gy = my + sn.gazeY() * mapH, r = 8 * s;
            g.setColor(Theme.alpha(Theme.CYAN, 0.25));
            g.fill(new java.awt.geom.Ellipse2D.Double(gx - r * 1.8, gy - r * 1.8, r * 3.6, r * 3.6));
            g.setColor(Theme.CYAN);
            g.setStroke(new BasicStroke((float) (1.6 * s)));
            g.draw(new java.awt.geom.Ellipse2D.Double(gx - r, gy - r, 2 * r, 2 * r));
            g.draw(new java.awt.geom.Line2D.Double(gx - r * 1.7, gy, gx - r * 0.5, gy));
            g.draw(new java.awt.geom.Line2D.Double(gx + r * 0.5, gy, gx + r * 1.7, gy));
            g.draw(new java.awt.geom.Line2D.Double(gx, gy - r * 1.7, gx, gy - r * 0.5));
            g.draw(new java.awt.geom.Line2D.Double(gx, gy + r * 0.5, gx, gy + r * 1.7));
            g.setStroke(new BasicStroke(1f));
        }

        double ty = my + mapH + 20 * s;
        g.setFont(Theme.font(13 * s));
        g.setColor(Theme.MUTED);
        g.drawString("LOOKING", (float) mx, (float) ty);
        g.setFont(Theme.bold(15 * s));
        g.setColor(Theme.CYAN);
        g.drawString(sn.gazeLabel(), (float) (mx + 64 * s), (float) ty);
        g.setFont(Theme.font(13 * s));
        g.setColor(Theme.MUTED);
        String ec = String.format("EYE CONTACT %.0f%%", sn.eyeContact() * 100);
        g.drawString(ec, (float) (mx + mapW - g.getFontMetrics().stringWidth(ec)), (float) ty);
        bar(g, mx, ty + 8 * s, mapW, 6 * s, sn.eyeContact(), Theme.PRIMARY);
        return h;
    }

    // ------------------------------------------------------------------ right column

    private double headPanel(Graphics2D g, double x, double y, double w, Snapshot sn) {
        double h = 124 * s;
        panel(g, x, y, w, h, "HEAD POSE", Theme.PRIMARY);
        String[] names = {"YAW", "PITCH", "ROLL"};
        double[] vals = {sn.yaw(), sn.pitch(), sn.roll()};
        for (int i = 0; i < 3; i++) {
            double ry = y + 50 * s + i * 26 * s;
            g.setFont(Theme.font(13 * s));
            g.setColor(Theme.MUTED);
            g.drawString(names[i], (float) (x + 14 * s), (float) (ry + 4 * s));
            double bx = x + 70 * s, bw = w - 70 * s - 64 * s;
            double v = sn.present() ? vals[i] : 0;
            centerBar(g, bx, ry - 6 * s, bw, 10 * s, v / 45.0, Theme.PRIMARY);
            String t = sn.present() ? String.format("%+4.0f\u00B0", v) : "  --";
            g.setColor(Theme.FG);
            g.drawString(t, (float) (x + w - 14 * s - g.getFontMetrics().stringWidth(t)), (float) (ry + 4 * s));
        }
        return h;
    }

    private double blinkPanel(Graphics2D g, double x, double y, double w, Snapshot sn) {
        double h = 146 * s;
        panel(g, x, y, w, h, "BLINK  /  EYES", Theme.AMBER);
        double px = x + 14 * s;
        g.setFont(Theme.bold(40 * s));
        g.setColor(Theme.FG);
        String rate = sn.present() ? String.format("%.0f", sn.blinkRate()) : "--";
        g.drawString(rate, (float) px, (float) (y + 80 * s));
        double rw = g.getFontMetrics().stringWidth(rate);
        g.setFont(Theme.label(13 * s));
        g.setColor(Theme.MUTED);
        g.drawString("BLINKS / MIN", (float) (px + rw + 8 * s), (float) (y + 80 * s));

        g.setFont(Theme.font(13 * s));
        g.drawString("TOTAL " + sn.blinkTotal(), (float) px, (float) (y + 100 * s));
        String st = !sn.present() ? "NO FACE" : sn.eyesClosed() ? "EYES CLOSED" : "EYES OPEN";
        Color sc = !sn.present() ? Theme.MUTED : sn.eyesClosed() ? Theme.ALERT : Theme.PRIMARY;
        g.setColor(sc);
        g.drawString(st, (float) (x + w - 14 * s - g.getFontMetrics().stringWidth(st)), (float) (y + 100 * s));

        // EAR sparkline with blink threshold
        double sx = px, sy = y + 108 * s, sw = w - 28 * s, sh = 28 * s;
        g.setColor(new Color(0, 0, 0, 90));
        g.fill(new RoundRectangle2D.Double(sx, sy, sw, sh, 4 * s, 4 * s));
        float[] e = sn.earHistory();
        double top = Math.max(0.45, sn.earBase() * 1.4);
        if (e.length > 1) {
            double thr = sn.earBase() * 0.60;
            g.setColor(Theme.alpha(Theme.ALERT, 0.6));
            g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] {3, 3}, 0));
            double ty = sy + sh - Math.min(1, thr / top) * sh;
            g.draw(new java.awt.geom.Line2D.Double(sx, ty, sx + sw, ty));
            Path2D.Double p = new Path2D.Double();
            for (int i = 0; i < e.length; i++) {
                double px2 = sx + sw * (120 - e.length + i) / 119.0;
                double py2 = sy + sh - Math.min(1, e[i] / top) * (sh - 3) - 1;
                if (i == 0) p.moveTo(px2, py2);
                else p.lineTo(px2, py2);
            }
            g.setColor(Theme.AMBER);
            g.setStroke(new BasicStroke((float) (1.6 * s), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(p);
            g.setStroke(new BasicStroke(1f));
        }
        return h;
    }

    private double signalsPanel(Graphics2D g, double x, double y, double w, Snapshot sn) {
        double h = 112 * s;
        panel(g, x, y, w, h, "FACE SIGNALS", Theme.MAGENTA);
        String[] names = {"SMILE", "MOUTH", "BROWS"};
        double[] v = {sn.smile(), sn.mouth(), sn.brow()};
        Color[] c = {Theme.AMBER, Theme.CYAN, Theme.MAGENTA};
        for (int i = 0; i < 3; i++) {
            double ry = y + 50 * s + i * 24 * s;
            double val = sn.present() ? v[i] : 0;
            g.setFont(Theme.font(13 * s));
            g.setColor(Theme.MUTED);
            g.drawString(names[i], (float) (x + 14 * s), (float) (ry + 4 * s));
            bar(g, x + 70 * s, ry - 6 * s, w - 70 * s - 56 * s, 10 * s, val, c[i]);
            String t = String.format("%3.0f%%", val * 100);
            g.setColor(Theme.FG);
            g.drawString(t, (float) (x + w - 14 * s - g.getFontMetrics().stringWidth(t)), (float) (ry + 4 * s));
        }
        return h;
    }

    private void logPanel(Graphics2D g, double x, double y, double w, double h, List<EventLog.Item> events, double now) {
        panel(g, x, y, w, h, "EVENT LOG", Theme.PRIMARY);
        int rows = (int) ((h - 46 * s) / (20 * s));
        g.setFont(Theme.font(13 * s));
        for (int i = 0; i < Math.min(rows, events.size()); i++) {
            EventLog.Item it = events.get(i);
            double ry = y + 50 * s + i * 20 * s;
            Color c = switch (it.kind()) {
                case GESTURE -> Theme.CYAN;
                case FACE -> Theme.MAGENTA;
                case EMOTION -> Theme.AMBER;
                case GAZE -> Theme.ALERT;
            };
            double fade = Math.max(0.45, 1 - i * 0.08);
            g.setColor(Theme.alpha(c, fade));
            g.fill(new RoundRectangle2D.Double(x + 14 * s, ry - 9 * s, 4 * s, 12 * s, 2, 2));
            int ago = (int) (now - it.time());
            g.setColor(Theme.alpha(Theme.MUTED, fade));
            g.drawString(String.format("%d:%02d", ago / 60, ago % 60), (float) (x + 26 * s), (float) ry);
            g.setColor(Theme.alpha(Theme.FG, fade));
            g.drawString(it.text().toUpperCase(), (float) (x + 66 * s), (float) ry);
        }
        if (events.isEmpty()) {
            g.setColor(Theme.MUTED);
            g.drawString("WAITING FOR EVENTS...", (float) (x + 14 * s), (float) (y + 54 * s));
        }
    }


    // ------------------------------------------------------------------ guide

    private record Entry(String name, String how, String effect, String match, int group) {}

    private static final String[] GROUPS = {"HAPPY", "HERO", "DRAW", "MUSIC"};
    private static final Color[] GROUP_COLOR = {Theme.MAGENTA, Theme.ALERT, Theme.PRIMARY, Theme.AMBER};

    private static final Entry[] HAND_GUIDE = {
        new Entry("POINTING", "index finger out", "HEARTS FROM THE FINGER", "Pointing", 0),
        new Entry("I LOVE YOU", "thumb + index + pinky", "HEARTS ALL AROUND", "I love you", 0),
        new Entry("OPEN PALM", "all fingers spread", "RAINBOW WAVE, WIPES EFFECTS", "Open palm", 0),
        new Entry("THUMBS UP", "fist, thumb pointing up", "CONFETTI RAIN", "Thumbs up", 0),
        new Entry("PEACE", "index + middle finger up", "GOLD STARS", "Peace", 0),
        new Entry("ROCK ON", "index + pinky up", "FIREWORKS", "Rock on", 0),
        new Entry("OK SIGN", "thumb + index circle, rest up", "STARBURST", "OK sign", 0),
        new Entry("FIST", "closed fist, thumb tucked", "FLAMING FISTS", "Fist", 1),
        new Entry("FINGER GUN", "index + thumb out, aim with the finger", "LASER, STOPS AT FACES", "Finger gun", 1),
        new Entry("TOUCH FINGERTIPS", "touch two index fingertips, pull apart", "LIGHTNING (GUN OFF)", "Pointing", 1),
        new Entry("ROCK ON", "index + pinky up; flies along the arm", "FIREBALL", "Rock on", 1),
        new Entry("HAND ON HEAD", "press a hand against head or eyes", "LASER EYES", "-", 1),
        new Entry("CLAP", "press hands together or fold them", "HULK SMASH", "-", 1),
        new Entry("POINT", "index finger out", "WRITE (INK STAYS)", "Pointing", 2),
        new Entry("TWO FINGERS", "index + middle up", "ERASER", "Peace", 2),
        new Entry("THUMBS UP", "fist, thumb up", "NEXT INK COLOR", "Thumbs up", 2),
        new Entry("BOTH PALMS", "both hands open, hold 3 s", "CLEAR EVERYTHING", "Open palm", 2),
        new Entry("RIGHT HAND", "height = note, fingers = chord", "SYNTH (A MINOR PENTATONIC)", "-", 3),
        new Entry("THUMB / TILT", "thumb out, tilt the hand", "ARPEGGIO / VIBRATO", "-", 3),
        new Entry("LEFT HAND", "fingers = layers, height = tempo", "DRUMS: KICK / SNARE / HATS / CLAP / BASS", "-", 3),
        new Entry("SIDE / FLICK", "move sideways, flick down, tilt", "BEAT STYLE / FILL / SWING", "-", 3)};

    private static final Entry[] FACE_GUIDE = {
        new Entry("BIG SMILE", "hold a wide smile", "SPARKLE HALO + HEARTS", "-", -1),
        new Entry("WINK", "close one eye briefly", "STARBURST AT THE EYE", "-", -1),
        new Entry("MOUTH WIDE OPEN", "hold it open", "RAINBOW BREATH", "-", -1),
        new Entry("SURPRISE", "mouth open + brows up", "AMBER RINGS + SHAKE", "-", -1),
        new Entry("EYEBROWS UP", "raise both brows", "RADAR PING", "-", -1),
        new Entry("LOOK AWAY", "look off-screen 2.5 s", "LOGGED IN EVENT LOG", "-", -1)};

    /** Full-window guide: what every gesture does, grouped. Only the selected group is recognised. */
    private void guide(Graphics2D g, int W, int H, Info info) {
        double top = 56 * s;
        g.setColor(new Color(5, 8, 12, 165));
        g.fillRect(0, (int) top, W, (int) (H - top));

        double pw = Math.min(W - 32 * s, 960 * s), ph = Math.min(H - top - 40 * s, 600 * s);
        double px = (W - pw) / 2, py = top + 12 * s;
        g.setColor(new Color(10, 14, 20, 240));
        g.fill(new RoundRectangle2D.Double(px, py, pw, ph, 12 * s, 12 * s));
        panel(g, px, py, pw, ph, "GESTURE GUIDE", Theme.AMBER);
        g.setFont(Theme.label(12.5 * s));
        g.setColor(Theme.MUTED);
        String close = "[7] OR [G] TO CLOSE";
        g.drawString(close, (float) (px + pw - 14 * s - g.getFontMetrics().stringWidth(close)), (float) (py + 23 * s));

        double pad = 16 * s, colW = (pw - 3 * pad) / 2;
        double footer = 64 * s;                                   // key strip and the note about groups
        // the right column is the longer one: DRAW + MUSIC + the face gestures (14 rows, 2 group headings, 2 titles)
        double rh = Math.max(24 * s, Math.min(34 * s, (ph - 44 * s - footer - 2 * 22 * s - 2 * 20 * s - 12 * s) / 14));

        // left: HAPPY and HERO
        double x = px + pad, y = py + 44 * s;
        g.setFont(Theme.label(12.5 * s));
        g.setColor(Theme.CYAN);
        g.drawString("HAND GESTURES  /  ONE GROUP AT A TIME  /  KEYS 1-4", (float) x, (float) (y + 4 * s));
        guideGroups(g, info, x, y + 16 * s, colW, rh, 0, 1);

        // right: DRAW and MUSIC, then face events
        double fx = px + 2 * pad + colW, fy = py + 44 * s;
        double fry = guideGroups(g, info, fx, fy + 16 * s, colW, rh, 2, 3);
        fry += 14 * s;
        g.setFont(Theme.label(12.5 * s));
        g.setColor(new Color(180, 140, 255));
        g.drawString("FACE  /  KEY 5  /  PAUSED IN HERO", (float) fx, (float) (fry + 4 * s));
        fry += 18 * s;
        for (Entry e : FACE_GUIDE) {
            row(g, e, fx, fry, colW, rh, new Color(180, 140, 255), false, info.faceOn() ? 1f : 0.45f);
            fry += rh;
        }

        // bottom strip: the keys and why there are groups
        double by = py + ph - footer + 14 * s;
        g.setColor(new Color(255, 255, 255, 30));
        g.drawLine((int) (px + pad), (int) (by - 14 * s), (int) (px + pw - pad), (int) (by - 14 * s));
        g.setFont(Theme.font(12.5 * s));
        String[] keys = {"KEYS   1-4 GROUP   5 FACE   6 OVERLAY   7 / G GUIDE   T MUSIC TEACHER   K CAMERA   P PEOPLE   V VIRTUAL CAMERA",
            "           C CALIBRATE GAZE   D MESH DOTS   H HIDE HUD   M CALM MODE   ESC QUIT"};
        g.setColor(Theme.FG);
        for (int i = 0; i < keys.length; i++) g.drawString(keys[i], (float) (px + pad), (float) (by + i * 16 * s));
        g.setFont(Theme.font(12 * s));
        g.setColor(Theme.alpha(Theme.MUTED, 0.9));
        g.drawString("WHY GROUPS: look-alike hand shapes (fist / thumbs up, point / gun) are told apart by the group, so they are never mixed up.", (float) (px + pad), (float) (by + 36 * s));
    }

    /** Draws the guide rows of the groups from..to (inclusive) one below the other and returns where it stopped. */
    private double guideGroups(Graphics2D g, Info info, double x, double ry, double colW, double rh, int from, int to) {
        int lastGroup = -1;
        for (Entry e : HAND_GUIDE) {
            if (e.group() < from || e.group() > to) continue;
            boolean activeGroup = info.mode() == e.group();
            if (e.group() != lastGroup) {
                lastGroup = e.group();
                ry += 6 * s;
                g.setFont(Theme.bold(12.5 * s));
                g.setColor(activeGroup ? GROUP_COLOR[e.group()] : Theme.MUTED);
                g.drawString("[" + (e.group() + 1) + "]  " + GROUPS[e.group()] + (activeGroup ? "   ACTIVE" : ""), (float) x, (float) (ry + 10 * s));
                ry += 14 * s;
            }
            boolean live = activeGroup && info.handsOn() && containsWord(info.gesture(), e.match());
            row(g, e, x, ry, colW, rh, GROUP_COLOR[e.group()], live, activeGroup ? 1f : 0.62f);
            ry += rh;
        }
        return ry;
    }

    private static boolean containsWord(String label, String m) {
        return label != null && !m.equals("-") && (" + " + label + " + ").contains(" + " + m + " + ");
    }

    private void row(Graphics2D g, Entry e, double x, double ry, double w, double rh, Color accent, boolean live, float alpha) {
        if (live) {
            g.setColor(Theme.alpha(accent, 0.20));
            g.fill(new RoundRectangle2D.Double(x - 6 * s, ry - 2 * s, w + 12 * s, rh - 2 * s, 8 * s, 8 * s));
            g.setColor(accent);
            g.fill(new RoundRectangle2D.Double(x - 6 * s, ry - 2 * s, 3 * s, rh - 2 * s, 2, 2));
        }
        g.setFont(Theme.bold(13.5 * s));
        g.setColor(Theme.alpha(Theme.FG, alpha));
        g.drawString(e.name(), (float) x, (float) (ry + 13 * s));
        g.setFont(Theme.font(13 * s));
        g.setColor(Theme.alpha(accent, alpha));
        String eff = e.effect();
        g.drawString(eff, (float) (x + w - g.getFontMetrics().stringWidth(eff)), (float) (ry + 13 * s));
        g.setColor(Theme.alpha(Theme.MUTED, alpha));
        g.drawString(e.how(), (float) x, (float) (ry + 13 * s + Math.max(12 * s, Math.min(15 * s, rh - 14 * s))));
    }

    // ------------------------------------------------------------------ timeline

    private void timelinePanel(Graphics2D g, double x, double y, double w, double h, Snapshot sn) {
        panel(g, x, y, w, h, "EMOTION TIMELINE  /  LAST 30 S", Theme.AMBER);
        double cx = x + 14 * s, cy = y + 34 * s, cw = w - 28 * s, ch = h - 34 * s - 28 * s;
        g.setColor(new Color(0, 0, 0, 90));
        g.fill(new RoundRectangle2D.Double(cx, cy, cw, ch, 4 * s, 4 * s));
        float[][] tl = sn.timeline();
        int n = tl.length, total = 150;
        if (n > 1) {
            double[] cum = new double[8];
            double[][] ys = new double[n][8];
            for (int i = 0; i < n; i++) {
                double sum = 0;
                for (int k = 0; k < 7; k++) sum += tl[i][k];
                double acc = 0;
                ys[i][0] = 0;
                for (int k = 0; k < 7; k++) {
                    acc += tl[i][k] / Math.max(sum, 1e-6);
                    ys[i][k + 1] = acc;
                }
            }
            for (int k = 0; k < 7; k++) {
                Path2D.Double p = new Path2D.Double();
                for (int i = 0; i < n; i++) {
                    double px = cx + cw * (total - n + i) / (total - 1.0);
                    double py = cy + ch - ys[i][k + 1] * ch;
                    if (i == 0) p.moveTo(px, py);
                    else p.lineTo(px, py);
                }
                for (int i = n - 1; i >= 0; i--) {
                    double px = cx + cw * (total - n + i) / (total - 1.0);
                    p.lineTo(px, cy + ch - ys[i][k] * ch);
                }
                p.closePath();
                g.setColor(Theme.alpha(Theme.EMOTION[k], 0.88));
                g.fill(p);
            }
        }
        // legend (text, so colour is never the only cue)
        g.setFont(Theme.font(12 * s));
        double lx = cx, ly = cy + ch + 18 * s;
        double step = cw / 7;
        for (int k = 0; k < 7; k++) {
            g.setColor(Theme.EMOTION[k]);
            g.fill(new RoundRectangle2D.Double(lx + k * step, ly - 9 * s, 8 * s, 8 * s, 2, 2));
            g.setColor(Theme.MUTED);
            g.drawString(Face.EMOTIONS[k], (float) (lx + k * step + 12 * s), (float) ly);
        }
    }

    /** Always-visible reminder of the face triggers (the full list is in the guide, key 7). */
    private void faceStrip(Graphics2D g, double cx, double y) {
        String[] k = {"SMILE", "WINK", "MOUTH WIDE", "MOUTH + BROWS UP", "BROWS UP"};
        String[] v = {"hearts", "starburst", "rainbow breath", "rings", "radar"};
        g.setFont(Theme.font(12 * s));
        FontMetrics fm = g.getFontMetrics();
        double gap = 16 * s, tw = 0;
        for (int i = 0; i < k.length; i++) tw += fm.stringWidth(k[i] + " = " + v[i]) + (i > 0 ? gap : 0);
        g.setColor(new Color(13, 17, 23, 190));
        g.fill(new RoundRectangle2D.Double(cx - tw / 2 - 10 * s, y - 15 * s, tw + 20 * s, 21 * s, 8 * s, 8 * s));
        double x = cx - tw / 2;
        for (int i = 0; i < k.length; i++) {
            g.setColor(Theme.AMBER);
            g.drawString(k[i], (float) x, (float) y);
            x += fm.stringWidth(k[i]);
            g.setColor(Theme.MUTED);
            String r = " = " + v[i];
            g.drawString(r, (float) x, (float) y);
            x += fm.stringWidth(r) + gap;
        }
    }

    private void hints(Graphics2D g, double cx, double y) {
        g.setFont(Theme.font(12 * s));
        String t = "[1-4] GROUP  [5] FACE  [6] OVERLAY  [7] GUIDE  [P] PEOPLE  [V] VCAM  [K] CAMERA  [D] MESH DOTS  [H] HUD  [C] CALIBRATE  [M] CALM  [ESC] QUIT";
        double tw = g.getFontMetrics().stringWidth(t);
        g.setColor(new Color(13, 17, 23, 190));
        g.fill(new RoundRectangle2D.Double(cx - tw / 2 - 10 * s, y - 15 * s, tw + 20 * s, 21 * s, 8 * s, 8 * s));
        g.setColor(Theme.MUTED);
        g.drawString(t, (float) (cx - tw / 2), (float) y);
    }

    /** "Active group" card: the group's name and exactly which gestures are being recognised right now. */
    private double groupPanel(Graphics2D g, double x, double y, double w, Info info) {
        String[] items = info.modeHint().split("\\s+/\\s+");
        double h = (34 + 17 * items.length) * s;
        Color c = info.mode() < 0 ? Theme.MUTED : GROUP_COLOR[info.mode()];
        panel(g, x, y, w, h, info.mode() < 0 ? "GROUP  /  NONE" : "GROUP  /  " + GROUPS[info.mode()], c);
        g.setFont(Theme.font(12.5 * s));
        for (int i = 0; i < items.length; i++) {
            g.setColor(Theme.FG);
            g.drawString(items[i], (float) (x + 14 * s), (float) (y + (46 + 17 * i) * s));
        }
        return h;
    }

    // ------------------------------------------------------------------ primitives

    /** Glass card: translucent dark fill, soft top highlight, hairline border. */
    private void glass(Graphics2D g, double x, double y, double w, double h, double r) {
        RoundRectangle2D.Double shape = new RoundRectangle2D.Double(x, y, w, h, r, r);
        g.setColor(Theme.PANEL);
        g.fill(shape);
        g.setPaint(new GradientPaint(0, (float) y, new Color(255, 255, 255, 26), 0, (float) (y + h * 0.5), new Color(255, 255, 255, 0)));
        g.fill(shape);
        g.setPaint(null);
        g.setStroke(new BasicStroke(1f));
        g.setColor(Theme.BORDER);
        g.draw(shape);
    }

    private void panel(Graphics2D g, double x, double y, double w, double h, String title, Color accent) {
        glass(g, x, y, w, h, 12 * s);
        // corner brackets
        double L = 14 * s;
        g.setColor(accent);
        g.setStroke(new BasicStroke((float) (2 * s), BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER));
        g.draw(new java.awt.geom.Line2D.Double(x + 1, y + L, x + 1, y + 1));
        g.draw(new java.awt.geom.Line2D.Double(x + 1, y + 1, x + L, y + 1));
        g.draw(new java.awt.geom.Line2D.Double(x + w - L, y + h - 1, x + w - 1, y + h - 1));
        g.draw(new java.awt.geom.Line2D.Double(x + w - 1, y + h - 1, x + w - 1, y + h - L));
        g.setStroke(new BasicStroke(1f));
        g.setFont(Theme.label(12.5 * s));
        g.setColor(accent);
        g.drawString(title, (float) (x + 14 * s), (float) (y + 23 * s));
    }

    private void bar(Graphics2D g, double x, double y, double w, double h, double v, Color c) {
        g.setColor(Theme.TRACK);
        g.fill(new RoundRectangle2D.Double(x, y, w, h, h, h));
        double fw = Math.max(0, Math.min(1, v)) * w;
        if (fw > 0.5) {
            g.setColor(c);
            g.fill(new RoundRectangle2D.Double(x, y, Math.max(fw, h), h, h, h));
        }
    }

    private void centerBar(Graphics2D g, double x, double y, double w, double h, double v, Color c) {
        g.setColor(Theme.TRACK);
        g.fill(new RoundRectangle2D.Double(x, y, w, h, h, h));
        v = Math.max(-1, Math.min(1, v));
        double mid = x + w / 2, end = mid + v * w / 2;
        g.setColor(c);
        g.fill(new RoundRectangle2D.Double(Math.min(mid, end), y, Math.max(Math.abs(end - mid), h * 0.6), h, h, h));
        g.setColor(Theme.FG);
        g.fill(new java.awt.geom.Rectangle2D.Double(mid - 1, y - 2 * s, 2, h + 4 * s));
    }

    private static Color heatColor(double t) {
        t = Math.max(0, Math.min(1, t));
        Color a = Theme.CYAN, b = Theme.MAGENTA, c = Color.WHITE;
        Color m = t < 0.6 ? mix(a, b, t / 0.6) : mix(b, c, (t - 0.6) / 0.4);
        return Theme.alpha(m, 0.25 + 0.65 * Math.sqrt(t));
    }

    private static Color mix(Color a, Color b, double t) {
        return new Color((int) (a.getRed() + (b.getRed() - a.getRed()) * t),
            (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
            (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }
}
