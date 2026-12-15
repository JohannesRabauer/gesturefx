package dev.gesturefx.music;

import dev.gesturefx.fx.EffectManager;
import dev.gesturefx.fx.Particle;
import dev.gesturefx.gesture.HandSlots;
import dev.gesturefx.hud.Theme;
import dev.gesturefx.tracking.Hand;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.util.Random;

/**
 * The MUSIC group. The screen is split in two: the hand on the right half plays a synth, the hand on the left half plays
 * drums.
 * <ul>
 * <li><b>Synth hand:</b> the height of the fingertips picks a note of an A-minor pentatonic scale over two octaves
 * (every note fits every other, so it always sounds good); the number of raised fingers builds a chord (1 = note,
 * 2 = + fifth, 3 = minor triad, 4 = + octave; a fist is silent); left/right changes brightness and stereo position.</li>
 * <li><b>Drum hand:</b> the number of raised fingers switches drum layers on (1 kick, 2 + snare, 3 + hats, 4 + clap and
 * open hat, 5 = thumb too: + bass); the height sets the tempo; a fist stops the beat.</li>
 * </ul>
 * {@link #toggleDemo()} shows a teacher: glowing targets that walk along a short melody and tell you where to hold
 * your fingers and how many to raise.
 */
public final class MusicStage {
    private static final int NOTES = 11;                 // A3 .. A5
    private static final int[] SEMI = {0, 3, 5, 7, 10};  // A C D E G
    private static final String[] NAME = {"A", "C", "D", "E", "G"};
    private static final double BASE = 220.0;            // A3
    private static final double TOP = 0.15, BOTTOM = 0.80; // playing height range (fraction of the picture height)
    private static final double BPM_SLOW = 70, BPM_FAST = 140;

    /** The teacher's melody: {scale step, fingers}. */
    private static final int[][] PHRASE = {{5, 1}, {7, 1}, {6, 1}, {5, 1}, {3, 2}, {4, 2}, {5, 3}, {7, 3}, {10, 1}, {8, 1}, {7, 2}, {5, 3}};

    private final SynthEngine synth = new SynthEngine();
    private boolean audioTried, audioOk;
    private final Random rnd = new Random(5);

    // lead state
    private int note = -1, fingers, candFingers, lastFingers;
    private double candTime, leadGrace, leadX, leadY, sparkle;
    private boolean leadHere;
    // drums state
    private int level, candLevel;
    private double drumCand, drumGrace, bpm = 100, drumY = -1, drumX = -1;
    // demo
    private boolean demo;
    private int target;
    private double hold, flash, demoClock, demoHits;
    private double clock;

    public boolean audioOk() { return audioOk; }
    public String audioError() { return synth.error(); }
    public boolean demoOn() { return demo; }

    public void toggleDemo() {
        demo = !demo;
        target = 0;
        hold = 0;
        demoClock = 0;
        demoHits = 0;
    }

    /** Opens the audio output on first use. @return false when there is no output (the visuals still work). */
    public boolean ensureAudio() {
        if (!audioTried) {
            audioTried = true;
            audioOk = synth.start();
        }
        return audioOk;
    }

    /** Silence everything (leaving the group, hands lost). */
    public void silence() {
        synth.setLead(SynthEngine.Lead.OFF);
        synth.setDrums(0, bpm);
        note = -1;
        fingers = candFingers = 0;
        level = candLevel = 0;
        leadHere = false;
        leadGrace = drumGrace = 0;
    }

    public void close() {
        silence();
        synth.close();
    }

    public SynthEngine engine() { return synth; }

    private int previewStep = -2;

    /** Fixed state for pictures (website, tests): no audio, no hands needed. */
    public void preview(int note, int fingers, double x, double y, int level, double bpm, int step, double drumX, double drumY, boolean demoOn, int demoTarget) {
        this.note = note;
        this.fingers = fingers;
        this.leadHere = note >= 0;
        this.leadX = x;
        this.leadY = y;
        this.level = level;
        this.bpm = bpm;
        this.previewStep = step;
        this.drumX = drumX;
        this.drumY = drumY;
        this.demo = demoOn;
        this.target = demoTarget;
        this.hold = 0.15;
    }

    static double stepHz(int step) {
        return BASE * Math.pow(2, ((step / 5) * 12 + SEMI[step % 5]) / 12.0);
    }

    /** A3 = step 0, C4 = 1, D4 = 2, E4 = 3, G4 = 4, A4 = 5 ...: the octave number rises at every A and every C. */
    static String label(int step) {
        int semis = (step / 5) * 12 + SEMI[step % 5]; // semitones above A3
        int midi = 57 + semis;                         // A3 = MIDI 57
        String[] n = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
        return n[midi % 12] + (midi / 12 - 1);
    }

    // ================================================================== update

    /**
     * @param dt seconds since the last call
     * @param fx the effect manager (note sparkles are added to it)
     */
    public void update(HandSlots hs, int w, int h, double dt, EffectManager fx) {
        clock += dt;
        ensureAudio();
        HandSlots.Slot synthSlot = null, drumSlot = null;
        for (HandSlots.Slot sl : hs.slots) {
            if (sl.hand == null) continue;
            boolean right = sl.hand.centerX() >= w / 2.0;
            if (right) { if (synthSlot == null || sl.hand.size() > synthSlot.hand.size()) synthSlot = sl; }
            else if (drumSlot == null || sl.hand.size() > drumSlot.hand.size()) drumSlot = sl;
        }
        updateLead(synthSlot, w, h, dt, fx);
        updateDrums(drumSlot, w, h, dt);
        if (demo) updateDemo(dt);
    }

    private void updateLead(HandSlots.Slot sl, int w, int h, double dt, EffectManager fx) {
        if (sl != null) {
            Hand hd = sl.hand;
            int n = sl.recognizer.fingersUp();
            if (n != candFingers) { candFingers = n; candTime = 0; } else candTime += dt;
            if (candTime >= 0.07 || fingers == 0 && candFingers == 0) fingers = candFingers; // fast to stop, slightly lazy to change
            boolean[] ext = sl.recognizer.extended();
            int[] tips = {Hand.INDEX_TIP, Hand.MIDDLE_TIP, Hand.RING_TIP, Hand.PINKY_TIP};
            double sy = 0, sx = 0;
            int c = 0;
            for (int i = 0; i < 4; i++) if (ext[i]) { sy += hd.y[tips[i]]; sx += hd.x[tips[i]]; c++; }
            if (c == 0) { sy = hd.y[Hand.INDEX_TIP]; sx = hd.x[Hand.INDEX_TIP]; } else { sy /= c; sx /= c; }
            leadX = sx;
            leadY = sy;
            double p = (h * BOTTOM - sy) / (h * (BOTTOM - TOP)) * NOTES; // 0 .. NOTES in band units
            int idx = (int) Math.floor(Math.max(0, Math.min(NOTES - 0.001, p)));
            if (note < 0 || (p > note + 1 + 0.2 || p < note - 0.2)) note = idx; // hysteresis: a 20 % overlap on every band edge
            leadHere = true;
            leadGrace = 0.18;
        } else if (leadGrace > 0) {
            leadGrace -= dt;
        } else {
            leadHere = false;
            note = -1;
            fingers = candFingers = 0;
        }
        boolean play = leadHere && fingers > 0 && note >= 0;
        if (!play) {
            synth.setLead(SynthEngine.Lead.OFF);
            return;
        }
        double[] f;
        switch (Math.min(fingers, 4)) {
            case 1 -> f = new double[] {stepHz(note)};
            case 2 -> f = new double[] {stepHz(note), stepHz(note + 3)};
            case 3 -> f = new double[] {stepHz(note), stepHz(note + 1), stepHz(note + 3)};
            default -> f = new double[] {stepHz(note), stepHz(note + 1), stepHz(note + 3), stepHz(note + 5)};
        }
        double nx = Math.max(0, Math.min(1, (leadX / w - 0.5) / 0.5)); // 0 at the middle line .. 1 at the right edge
        synth.setLead(new SynthEngine.Lead(f, 0.9, 0.25 + 0.75 * nx, (nx - 0.5) * 1.2));
        sparkle -= dt;
        if (sparkle <= 0 && fx != null) {
            sparkle = 0.045;
            Particle p = new Particle();
            p.shape = rnd.nextBoolean() ? Particle.Shape.STAR : Particle.Shape.CIRCLE;
            p.x = leadX + rnd.nextGaussian() * 6;
            p.y = leadY + rnd.nextGaussian() * 6;
            p.vx = rnd.nextGaussian() * 40;
            p.vy = -40 - rnd.nextDouble() * 60;
            p.drag = 1.8;
            p.maxLife = p.life = 0.5 + rnd.nextDouble() * 0.4;
            p.size = 7 + rnd.nextDouble() * 7 + 2.5 * fingers;
            p.color = noteColor(note);
            p.flicker = 0.4f;
            p.pop = true;
            fx.spawn(p);
        }
    }

    private void updateDrums(HandSlots.Slot sl, int w, int h, double dt) {
        if (sl != null) {
            int n = sl.recognizer.fingersUp();
            if (n == 4 && sl.recognizer.thumbOut()) n = 5;
            if (n != candLevel) { candLevel = n; drumCand = 0; } else drumCand += dt;
            if (drumCand >= 0.12 || candLevel == 0) level = candLevel;
            double fr = (h * BOTTOM - sl.hand.centerY()) / (h * (BOTTOM - TOP));
            fr = Math.max(0, Math.min(1, fr));
            bpm = BPM_SLOW + (BPM_FAST - BPM_SLOW) * fr;
            drumX = sl.hand.centerX();
            drumY = sl.hand.centerY();
            drumGrace = 0.7;
        } else if (drumGrace > 0) {
            drumGrace -= dt;
        } else {
            level = candLevel = 0;
            drumY = -1;
        }
        synth.setDrums(level, bpm);
    }

    private void updateDemo(double dt) {
        demoClock += dt;
        flash = Math.max(0, flash - dt * 2.5);
        int[] t = PHRASE[target % PHRASE.length];
        boolean ok = leadHere && note == t[0] && fingers == t[1];
        hold = ok ? hold + dt : Math.max(0, hold - dt * 2);
        if (hold >= 0.4) {
            hold = 0;
            flash = 1;
            demoHits++;
            target = (target + 1) % PHRASE.length;
        }
    }

    // ================================================================== drawing

    static Color noteColor(int idx) {
        return Color.getHSBColor((float) ((0.50 + 0.065 * (idx % 5) + 0.11 * (idx / 5)) % 1.0), 0.65f, 1f);
    }

    /** Guides drawn over the picture (not part of the virtual camera): note ladder, beat grid, demo targets. */
    public void render(Graphics2D g, int W, int H) {
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        double s = Math.max(0.85, Math.min(1.6, H / 720.0));
        double top = H * TOP, bot = H * BOTTOM, bh = (bot - top) / NOTES;
        double lx = W * 0.5, rx = W - 8 * s;

        // divider and side titles
        g.setColor(new Color(255, 255, 255, 38));
        g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] {6, 8}, 0));
        g.drawLine((int) lx, (int) (top - 18 * s), (int) lx, (int) (bot + 6 * s));
        g.setStroke(new BasicStroke(1f));
        g.setFont(Theme.bold(13 * s));
        g.setColor(Theme.alpha(Theme.CYAN, 0.9));
        g.drawString("SYNTH  /  RIGHT HAND", (float) (lx + 14 * s), (float) (top - 24 * s));
        g.setColor(Theme.alpha(Theme.MAGENTA, 0.9));
        g.drawString("DRUMS  /  LEFT HAND", (float) (14 * s + (W * 0.02)), (float) (top - 24 * s));

        // ---- note ladder (right)
        int[] tgt = demo ? PHRASE[target % PHRASE.length] : null;
        for (int i = 0; i < NOTES; i++) {
            double y = bot - (i + 1) * bh;
            boolean cur = leadHere && note == i && fingers > 0;
            boolean chord = false;
            if (leadHere && fingers > 0 && note >= 0) {
                int[] ch = fingers == 1 ? new int[] {0} : fingers == 2 ? new int[] {0, 3} : fingers == 3 ? new int[] {0, 1, 3} : new int[] {0, 1, 3, 5};
                for (int d : ch) if (note + d == i) chord = true;
            }
            Color c = noteColor(i);
            boolean tonic = i % 5 == 0;
            g.setColor(Theme.alpha(c, cur ? 0.42 : chord ? 0.30 : tonic ? 0.15 : 0.08));
            g.fill(new RoundRectangle2D.Double(lx + 10 * s, y + 2 * s, rx - lx - 10 * s, bh - 4 * s, 8 * s, 8 * s));
            if (cur || chord) {
                g.setColor(Theme.alpha(c, cur ? 0.95 : 0.6));
                g.setStroke(new BasicStroke((float) (cur ? 2.2 * s : 1.4 * s)));
                g.draw(new RoundRectangle2D.Double(lx + 10 * s, y + 2 * s, rx - lx - 10 * s, bh - 4 * s, 8 * s, 8 * s));
                g.setStroke(new BasicStroke(1f));
            }
            g.setFont(cur ? Theme.bold(15 * s) : Theme.label(13 * s));
            g.setColor(Theme.alpha(Theme.FG, cur ? 1 : tonic ? 0.85 : 0.6));
            String nm = label(i);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(nm, (float) (rx - 12 * s - fm.stringWidth(nm)), (float) (y + bh / 2 + 5 * s));
        }
        g.setFont(Theme.label(11.5 * s));
        g.setColor(Theme.alpha(Theme.MUTED, 0.95));
        g.drawString("HIGHER HAND = HIGHER NOTE   /   FINGERS = CHORD   /   FIST = QUIET", (float) (lx + 14 * s), (float) (bot + 22 * s));

        // fingertip cursor
        if (leadHere && fingers > 0 && note >= 0) {
            Color c = noteColor(note);
            double pulse = 1 + 0.12 * Math.sin(clock * 12);
            g.setColor(Theme.alpha(c, 0.35));
            g.fill(new Ellipse2D.Double(leadX - 22 * s * pulse, leadY - 22 * s * pulse, 44 * s * pulse, 44 * s * pulse));
            g.setColor(Theme.alpha(Color.WHITE, 0.95));
            g.setStroke(new BasicStroke((float) (2 * s)));
            g.draw(new Ellipse2D.Double(leadX - 14 * s, leadY - 14 * s, 28 * s, 28 * s));
            g.setStroke(new BasicStroke(1f));
        }

        // ---- drums (left)
        drawDrums(g, W, H, s, top, bot);

        // ---- teacher
        if (demo) drawDemo(g, W, H, s, top, bot, bh, tgt);
        g.setStroke(new BasicStroke(1f));
    }

    private void drawDrums(Graphics2D g, int W, int H, double s, double top, double bot) {
        double x0 = W * 0.02 + 14 * s, x1 = W * 0.5 - 18 * s;
        // layer chips
        double cw = (x1 - x0) / SynthEngine.LAYERS.length;
        g.setFont(Theme.label(12 * s));
        FontMetrics fm = g.getFontMetrics();
        for (int i = 0; i < SynthEngine.LAYERS.length; i++) {
            boolean on = level >= i + 1;
            double x = x0 + i * cw;
            g.setColor(Theme.alpha(Theme.MAGENTA, on ? 0.35 : 0.08));
            g.fill(new RoundRectangle2D.Double(x, top, cw - 6 * s, 40 * s, 9 * s, 9 * s));
            g.setColor(on ? Theme.MAGENTA : Theme.alpha(Theme.MUTED, 0.7));
            g.setStroke(new BasicStroke((float) (on ? 1.8 * s : 1)));
            g.draw(new RoundRectangle2D.Double(x, top, cw - 6 * s, 40 * s, 9 * s, 9 * s));
            g.setStroke(new BasicStroke(1f));
            g.setColor(on ? Theme.FG : Theme.MUTED);
            String a = (i + 1) + "";
            g.setFont(Theme.bold(13 * s));
            g.drawString(a, (float) (x + 8 * s), (float) (top + 16 * s));
            g.setFont(Theme.label(10.5 * s));
            String bb = new String[] {"KICK", "SNARE", "HATS", "CLAP+OPEN", "BASS"}[i];
            g.drawString(bb, (float) (x + 8 * s), (float) (top + 31 * s));
        }
        // 16-step grid
        int cur = previewStep != -2 ? previewStep : synth.step();
        double gy = bot - 54 * s, gw = (x1 - x0) / 16.0;
        for (int i = 0; i < 16; i++) {
            boolean beat = i % 4 == 0;
            boolean now = cur == i && level > 0;
            g.setColor(Theme.alpha(Theme.MAGENTA, now ? 0.95 : level > 0 ? (beat ? 0.38 : 0.2) : 0.1));
            double hh = (now ? 26 : beat ? 20 : 14) * s;
            g.fill(new RoundRectangle2D.Double(x0 + i * gw + 1.5 * s, gy + (26 * s - hh), gw - 3 * s, hh, 4 * s, 4 * s));
        }
        g.setFont(Theme.bold(22 * s));
        g.setColor(level > 0 ? Theme.FG : Theme.MUTED);
        String t = level > 0 ? String.format("%.0f BPM", bpm) : "NO BEAT";
        g.drawString(t, (float) x0, (float) (gy - 12 * s));
        g.setFont(Theme.label(11.5 * s));
        g.setColor(Theme.alpha(Theme.MUTED, 0.95));
        g.drawString("FINGERS = MORE DRUMS   /   HAND HIGHER = FASTER   /   FIST = STOP", (float) x0, (float) (bot + 22 * s));
        // tempo marker
        if (drumY >= 0) {
            g.setColor(Theme.alpha(Theme.MAGENTA, 0.9));
            g.fill(new Ellipse2D.Double(x0 - 10 * s, drumY - 6 * s, 12 * s, 12 * s));
        }
    }

    private void drawDemo(Graphics2D g, int W, int H, double s, double top, double bot, double bh, int[] tgt) {
        double lx = W * 0.5, rx = W - 8 * s;
        // next targets as a dotted path
        double px = 0, py = 0;
        for (int k = 0; k < 4; k++) {
            int[] t = PHRASE[(target + k) % PHRASE.length];
            double cx = lx + (rx - lx) * (0.36 + 0.09 * k), cy = bot - (t[0] + 0.5) * bh;
            if (k > 0) {
                g.setColor(new Color(255, 255, 255, 70));
                g.setStroke(new BasicStroke((float) (1.6 * s), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10, new float[] {2, 8}, 0));
                g.drawLine((int) px, (int) py, (int) cx, (int) cy);
                g.setStroke(new BasicStroke(1f));
            }
            double r = (k == 0 ? 26 : 15) * s;
            Color c = noteColor(t[0]);
            if (k == 0) {
                double pulse = 1 + 0.1 * Math.sin(demoClock * 7) + 0.5 * flash;
                g.setColor(Theme.alpha(c, 0.30 + 0.4 * (hold / 0.4)));
                g.fill(new Ellipse2D.Double(cx - r * pulse * 1.5, cy - r * pulse * 1.5, r * 3 * pulse, r * 3 * pulse));
                g.setColor(Theme.alpha(Color.WHITE, 0.95));
                g.setStroke(new BasicStroke((float) (2.6 * s)));
                g.draw(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
                g.setStroke(new BasicStroke(1f));
                g.setFont(Theme.bold(24 * s));
                String d = String.valueOf(t[1]);
                g.setColor(Theme.FG);
                g.drawString(d, (float) (cx - g.getFontMetrics().stringWidth(d) / 2), (float) (cy + 8 * s));
            } else {
                g.setColor(Theme.alpha(c, 0.55));
                g.setStroke(new BasicStroke((float) (1.8 * s)));
                g.draw(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
                g.setStroke(new BasicStroke(1f));
                g.setFont(Theme.bold(13 * s));
                g.setColor(Theme.alpha(Theme.FG, 0.8));
                String d = String.valueOf(t[1]);
                g.drawString(d, (float) (cx - g.getFontMetrics().stringWidth(d) / 2), (float) (cy + 5 * s));
            }
            px = cx;
            py = cy;
        }
        // instruction banner
        int[] t0 = tgt;
        String chord = t0[1] == 1 ? "1 FINGER = SINGLE NOTE" : t0[1] == 2 ? "2 FINGERS = NOTE + FIFTH" : t0[1] == 3 ? "3 FINGERS = MINOR CHORD" : "4 FINGERS = FULL CHORD";
        String msg = "RIGHT HAND: HOLD " + chord + " AT " + label(t0[0]) + "   (" + (target % PHRASE.length + 1) + "/" + PHRASE.length + ")";
        banner(g, W, H, s, msg, flash > 0 ? Theme.PRIMARY : Theme.CYAN, 0);
        int dt0 = 1 + (int) (demoClock / 7) % 5;
        String dm = "LEFT HAND: SHOW " + dt0 + (dt0 == 1 ? " FINGER = " : " FINGERS = ") + (dt0 == 1 ? "KICK" : dt0 == 2 ? "+ SNARE" : dt0 == 3 ? "+ HATS" : dt0 == 4 ? "+ CLAP AND OPEN HAT" : "+ BASS (THUMB TOO)");
        banner(g, W, H, s, dm, level == dt0 ? Theme.PRIMARY : Theme.MAGENTA, 1);
        if (!leadHere) {
            g.setFont(Theme.bold(18 * s));
            g.setColor(Theme.alpha(Theme.FG, 0.5 + 0.4 * Math.sin(clock * 4)));
            String m = "RAISE YOUR RIGHT HAND INTO THE RIGHT HALF";
            g.drawString(m, (float) (lx + (rx - lx - g.getFontMetrics().stringWidth(m)) / 2), (float) (H * 0.5));
        }
        if (demoHits > 0) {
            g.setFont(Theme.label(12 * s));
            g.setColor(Theme.alpha(Theme.PRIMARY, 0.9));
            g.drawString("HITS " + (int) demoHits, (float) (rx - 70 * s), (float) (top - 4 * s));
        }
    }

    private void banner(Graphics2D g, int W, int H, double s, String msg, Color c, int row) {
        g.setFont(Theme.bold(15 * s));
        FontMetrics fm = g.getFontMetrics();
        double w = fm.stringWidth(msg) + 28 * s, h = 30 * s, x = (W - w) / 2, y = H - (44 + 40 * (1 - row)) * s;
        g.setColor(new Color(10, 14, 20, 215));
        g.fill(new RoundRectangle2D.Double(x, y, w, h, 10 * s, 10 * s));
        g.setColor(c);
        g.setStroke(new BasicStroke((float) (1.6 * s)));
        g.draw(new RoundRectangle2D.Double(x, y, w, h, 10 * s, 10 * s));
        g.setStroke(new BasicStroke(1f));
        g.setColor(Theme.FG);
        g.drawString(msg, (float) (x + 14 * s), (float) (y + 20 * s));
    }
}
