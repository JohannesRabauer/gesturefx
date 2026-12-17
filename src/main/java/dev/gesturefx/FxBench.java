package dev.gesturefx;

import static dev.gesturefx.tracking.Hand.*;
import static dev.gesturefx.tracking.MeshIdx.*;

import dev.gesturefx.analysis.FaceAnalyzer;
import dev.gesturefx.fx.EffectManager;
import dev.gesturefx.gesture.Gesture;
import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.Hand;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * Drives EffectManager with synthetic hands/faces, no camera or models needed.
 * Usage: FxBench bench | sheets outDir | fps outDir | docs outDir | clips outDir | people photoDir outDir
 */
public final class FxBench {
    interface Scene { void tick(EffectManager fx, int w, int h, int i, double t, double dt); }

    static Hand hand(double cx, double cy, double s) {
        Hand h = new Hand(1f);
        h.x[WRIST] = cx; h.y[WRIST] = cy + s / 2;
        h.x[MIDDLE_MCP] = cx; h.y[MIDDLE_MCP] = cy - s / 2;
        h.x[INDEX_MCP] = cx - 0.3 * s; h.y[INDEX_MCP] = cy - 0.45 * s;
        h.x[PINKY_MCP] = cx + 0.35 * s; h.y[PINKY_MCP] = cy - 0.35 * s;
        h.x[THUMB_TIP] = cx - 0.7 * s; h.y[THUMB_TIP] = cy - 0.2 * s;
        h.x[INDEX_TIP] = cx - 0.25 * s; h.y[INDEX_TIP] = cy - 1.4 * s;
        h.x[MIDDLE_TIP] = cx; h.y[MIDDLE_TIP] = cy - 1.5 * s;
        return h;
    }

    static Face face(double cx, double cy, double fh) {
        Face f = new Face();
        f.hasMesh = true;
        double ex = fh * 0.22;
        f.x[EYE_R_OUT] = cx - ex * 1.6; f.y[EYE_R_OUT] = cy;
        f.x[EYE_L_OUT] = cx + ex * 1.6; f.y[EYE_L_OUT] = cy;
        f.x[IRIS_R] = cx - ex; f.y[IRIS_R] = cy;
        f.x[IRIS_L] = cx + ex; f.y[IRIS_L] = cy;
        f.x[FOREHEAD] = cx; f.y[FOREHEAD] = cy - fh * 0.4;
        f.x[CHIN] = cx; f.y[CHIN] = cy + fh * 0.6;
        f.x[LIP_TOP] = cx; f.y[LIP_TOP] = cy + fh * 0.35;
        f.x[LIP_BOT] = cx; f.y[LIP_BOT] = cy + fh * 0.38;
        int n = FACE_OVAL.length;
        for (int k = 0; k < n; k++) {
            double a = Math.PI * 2 * k / n;
            f.x[FACE_OVAL[k]] = cx + Math.sin(a) * fh * 0.4;
            f.y[FACE_OVAL[k]] = cy + 0.1 * fh - Math.cos(a) * fh * 0.5;
        }
        return f;
    }

    static FaceAnalyzer analyzer(boolean smile, boolean mouth) throws Exception {
        FaceAnalyzer an = new FaceAnalyzer();
        for (String[] kv : new String[][] {{"smileHold", smile ? "1" : "0"}, {"mouthHold", mouth ? "1" : "0"}}) {
            Field fl = FaceAnalyzer.class.getDeclaredField(kv[0]);
            fl.setAccessible(true);
            fl.setDouble(an, Double.parseDouble(kv[1]));
        }
        return an;
    }

    static boolean docBackground; // website screenshots: dark HUD-coloured backdrop instead of the grey test wall

    static BufferedImage backdrop;    // people clips: the photo the effects are drawn over

    static BufferedImage background(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = img.createGraphics();
        if (backdrop != null) {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(backdrop, 0, 0, w, h, null);
            g.dispose();
            return img;
        }
        if (docBackground) {
            g.setPaint(new java.awt.RadialGradientPaint(w * 0.5f, h * 0.55f, w * 0.7f, new float[] {0f, 1f}, new Color[] {new Color(0x1B2433), new Color(0x0A0E14)}));
            g.fillRect(0, 0, w, h);
            g.dispose();
            return img;
        }
        g.setPaint(new GradientPaint(0, 0, new Color(70, 80, 95), w, h, new Color(30, 38, 50)));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(110, 100, 90, 120)); // a "wall" and a "person" blob so glow is judged on non-black
        g.fillRect((int) (w * 0.62), (int) (h * 0.1), (int) (w * 0.3), (int) (h * 0.5));
        g.setColor(new Color(150, 120, 100, 160));
        g.fillOval((int) (w * 0.3), (int) (h * 0.1), (int) (w * 0.25), (int) (h * 0.5));
        g.dispose();
        return img;
    }

    // ------------------------------------------------------------------ scenes

    static Scene gesture(Gesture gs) {
        return gesture(gs, Integer.MAX_VALUE);
    }

    /** The gesture is shown anew every {@code every} frames (its opening burst repeats). */
    static Scene gesture(Gesture gs, int every) {
        return (fx, w, h, i, t, dt) -> {
            double s = h * 0.14;
            Hand hd = hand(w * 0.5 + Math.sin(t * 2) * w * 0.05, h * 0.62, s);
            fx.hand(0, dt, w, h, gs, hd, i % every == 0, t);
            fx.step(dt);
        };
    }

    static Scene laser() {
        return (fx, w, h, i, t, dt) -> {
            Face f = face(w * 0.3, h * 0.4, h * 0.3);
            fx.updateLaser(0, true, f, new boolean[] {true, true}, w * 0.92, h * 0.5 + Math.sin(t * 3) * h * 0.05, dt, w, h);
            fx.step(dt);
        };
    }

    /** A finger-gun beam, swinging slowly. */
    static Scene shot() {
        return (fx, w, h, i, t, dt) -> {
            double a = -0.5 - 0.3 * Math.sin(t * 2);
            fx.gunLaser(0, true, w * 0.3, h * 0.6, Math.cos(a), Math.sin(a), dt, w, h);
            fx.step(dt);
        };
    }

    /** Two index fingers pointing at each other: lightning between the fingertips. */
    static Scene lightning() {
        return (fx, w, h, i, t, dt) -> {
            fx.lightning(true, w * 0.27, h * 0.62 + Math.sin(t * 3) * h * 0.03, w * 0.73, h * 0.5 - Math.sin(t * 2.3) * h * 0.04, dt, w, h);
            fx.step(dt);
        };
    }

    /** An open palm charging and throwing a fireball at the middle of the picture. */
    static Scene fireball() {
        return (fx, w, h, i, t, dt) -> {
            fx.fireball(0, true, w * 0.3, h * 0.72, h * 0.13, w * 0.62, h * 0.36, false, dt, w, h);
            fx.step(dt);
        };
    }

    /** A finger-gun beam that ends on a face (the face itself is not drawn here: only the impact). */
    static Scene faceHit() {
        return (fx, w, h, i, t, dt) -> {
            fx.gunLaserTo(0, true, w * 0.22, h * 0.7, w * 0.72, h * 0.34, true, dt, w, h);
            fx.step(dt);
        };
    }

    /** The rainbow palm next to a confetti burst it should wipe. */
    static Scene rainbow() {
        return (fx, w, h, i, t, dt) -> {
            double s = h * 0.14;
            fx.hand(1, dt, w, h, Gesture.THUMBS_UP, hand(w * 0.8, h * 0.6, s), i == 0, t);
            fx.hand(0, dt, w, h, Gesture.OPEN_PALM, hand(w * 0.3, h * 0.62, s), i == 0, t);
            fx.step(dt);
        };
    }

    /** One stroke point every 100 ms, as arrives from a 10 Hz tracker. */
    static Scene ink(int tickEvery) {
        return (fx, w, h, i, t, dt) -> {
            if (i % tickEvery == 0) {
                double a = t * 2.6;
                fx.inkDraw(0, w * 0.35 + Math.cos(a) * w * 0.2, h * 0.5 + Math.sin(a * 1.3) * h * 0.28, 1, w, h);
                if (t < 2.5) fx.inkDraw(1, w * 0.7 + Math.cos(a * 0.8) * w * 0.12, h * 0.5 + Math.sin(a) * h * 0.2, 1, w, h);
                else fx.inkLift(1); // second stroke is finished (cached layer), first is still live
            }
            fx.step(dt);
        };
    }

    static Scene faceEvents() {
        return (fx, w, h, i, t, dt) -> {
            try {
                Face f = face(w * 0.5, h * 0.45, h * 0.35);
                List<FaceAnalyzer.Event> ev = new ArrayList<>();
                if (i == 0) {
                    ev.add(new FaceAnalyzer.Event("SURPRISE", "", 0, 0));
                    ev.add(new FaceAnalyzer.Event("SMILE", "", 0, 0));
                    ev.add(new FaceAnalyzer.Event("WINK", "", f.x[IRIS_L], f.y[IRIS_L]));
                }
                fx.updateFace(f, analyzer(true, t > 0.3), ev, dt, w, h);
                fx.step(dt);
            } catch (Exception e) { throw new RuntimeException(e); }
        };
    }

    static Scene smash() {
        return smash(Integer.MAX_VALUE);
    }

    /** One smash every {@code every} frames. */
    static Scene smash(int every) {
        return (fx, w, h, i, t, dt) -> {
            if (i % every == 0) fx.smash(w * 0.5, h * 0.5, w, h);
            fx.step(dt);
        };
    }

    static final Gesture[] HAND_G = {Gesture.THUMBS_UP, Gesture.PEACE, Gesture.OPEN_PALM, Gesture.ROCK, Gesture.POINT,
        Gesture.FIST, Gesture.OK_SIGN, Gesture.LOVE};

    /** Everything at once: 3 people, 2 hands running all 8 gestures, both inks, smash every 2 s. */
    static Scene worst() {
        return (fx, w, h, i, t, dt) -> {
            try {
                for (int sl = 0; sl < 2; sl++) {
                    Hand hd = hand(w * (0.3 + 0.4 * sl) + Math.sin(t * 2 + sl) * 60, h * 0.6, h * 0.14);
                    for (Gesture g : HAND_G) fx.hand(sl, dt, w, h, g, hd, i == 0, t);
                }
                for (int p = 0; p < 3; p++) {
                    Face f = face(w * (0.2 + 0.3 * p), h * 0.35, h * 0.26);
                    fx.updateFace(f, analyzer(true, true), List.of(), dt, w, h);
                    fx.updateLaser(p, true, f, new boolean[] {true, true}, w * (0.9 - 0.4 * p), h * 0.6, dt, w, h);
                }
                if (i % 3 == 0) {
                    double a = t * 2.6;
                    fx.inkDraw(0, w * 0.35 + Math.cos(a) * w * 0.2, h * 0.5 + Math.sin(a * 1.3) * h * 0.28, 1, w, h);
                    fx.inkDraw(1, w * 0.7 + Math.cos(a * 0.8) * w * 0.12, h * 0.5 + Math.sin(a) * h * 0.2, 1, w, h);
                }
                if (i % 60 == 30) fx.smash(w * 0.5, h * 0.5, w, h);
                fx.step(dt);
            } catch (Exception e) { throw new RuntimeException(e); }
        };
    }

    // ------------------------------------------------------------------ clips (looping videos for the website)

    interface Overlay { void draw(Graphics2D g, int w, int h); }

    /**
     * A looping clip: {@code frames} long, recorded after {@code warm} frames of run-up, and the {@code fade} frames
     * that follow the end are cross-faded over the start, so the last frame leads into the first.
     */
    record Clip(String name, Scene scene, int frames, int warm, int fade, Overlay over) {
        Clip(String name, Scene scene, int frames, int warm, int fade) { this(name, scene, frames, warm, fade, null); }
    }

    /** Two flaming fists, swaying. */
    static Scene fists() {
        return (fx, w, h, i, t, dt) -> {
            for (int sl = 0; sl < 2; sl++) {
                Hand hd = hand(w * (0.32 + 0.36 * sl) + Math.sin(t * 2 + sl * 2) * w * 0.04, h * 0.72 + Math.cos(t * 3 + sl) * h * 0.03, h * 0.26);
                fx.hand(sl, dt, w, h, Gesture.FIST, hd, false, t);
            }
            fx.step(dt);
        };
    }

    /** Two index fingertips pulled apart and brought back together once every {@code n} frames, lightning in between. */
    static Scene lightningPull(int n) {
        return (fx, w, h, i, t, dt) -> {
            double a = Math.PI * 2 * i / n, gap = w * (0.21 - 0.11 * Math.cos(a));
            fx.lightning(true, w * 0.5 - gap, h * 0.56 + Math.sin(a) * h * 0.08, w * 0.5 + gap, h * 0.5 - Math.sin(2 * a) * h * 0.07, dt, w, h);
            fx.step(dt);
        };
    }

    /** DRAW: a flower of six petals, each in the next ink colour, then the clear gesture; repeats every {@code n} frames. */
    static Scene inkFlower(int n) {
        return (fx, w, h, i, t, dt) -> {
            int k = i % n, per = n * 12 / 100, hold = n * 78 / 100, wipe = n * 89 / 100;
            double cx = w * 0.5, cy = h * 0.5;
            if (k < 6 * per) {
                if (k % per == 0) fx.nextInkColor(w * 0.86, h * 0.76, w, h); // the other hand's thumbs up
                double u = (k % per) / (per - 1.0), a = Math.PI / 3 * (k / per) - Math.PI / 2 + (u - 0.5) * 0.9, r = h * 0.42 * Math.sin(Math.PI * u);
                fx.inkDraw(0, cx + Math.cos(a) * r * 1.25, cy + Math.sin(a) * r, 1.3, w, h);
            } else if (k >= hold && k < wipe) {
                fx.inkClearProgress(cx, cy, (k - hold + 1.0) / (wipe - hold));
            } else if (k == wipe) {
                fx.inkClear(cx, cy, w, h);
            }
            fx.step(dt);
        };
    }

    /** MUSIC: the teacher's melody played note by note (16 frames each) over a running beat grid (4 frames per step). */
    static Clip musicClip() {
        dev.gesturefx.music.MusicStage ms = new dev.gesturefx.music.MusicStage();
        int[][] phrase = {{5, 1}, {7, 1}, {6, 1}, {5, 1}, {3, 2}, {4, 2}, {5, 3}, {7, 3}, {10, 1}, {8, 1}, {7, 2}, {5, 3}}; // MusicStage.PHRASE
        int n = phrase.length * 16;
        Random rnd = new Random(5);
        Scene sc = (fx, w, h, i, t, dt) -> {
            int k = i % n, idx = k / 16, sub = k % 16;
            double u = Math.min(1, sub / 8.0), from = phrase[(idx + phrase.length - 1) % phrase.length][0];
            double pos = from + (phrase[idx][0] - from) * u * u * (3 - 2 * u); // glide to the note, then hold it
            double x = w * 0.677, y = h * 0.80 - (pos + 0.5) / 11.0 * h * 0.65;
            ms.preview((int) Math.round(pos), phrase[idx][1], x, y, 4, 112, k / 4 % 16, w * 0.31, h * 0.45, true, idx);
            ms.previewExtras(2, 0.3, true, k >= n - 16 ? (n - k) / 16.0 : 0); // a drum fill on the last beat
            if (sub == 8) {
                for (int j = 0; j < 14; j++) { // the note lands
                    dev.gesturefx.fx.Particle p = new dev.gesturefx.fx.Particle();
                    p.shape = dev.gesturefx.fx.Particle.Shape.STAR;
                    double a = rnd.nextDouble() * Math.PI * 2, v = 60 + rnd.nextDouble() * 200;
                    p.x = x; p.y = y; p.vx = Math.cos(a) * v; p.vy = Math.sin(a) * v - 60; p.drag = 1.5;
                    p.maxLife = p.life = 0.5 + rnd.nextDouble() * 0.4; p.size = 7 + rnd.nextDouble() * 9; p.endScale = 0.3f;
                    p.color = Color.getHSBColor(0.5f + 0.03f * j, 0.6f, 1f);
                    fx.spawn(p);
                }
            }
            fx.step(dt);
        };
        return new Clip("music", sc, n, n, 8, ms::render);
    }

    /** The website's clips. Lengths follow each scene's own rhythm so that the end meets the start. */
    static Clip[] clips() {
        return new Clip[] {
            new Clip("hearts", gesture(Gesture.LOVE, 120), 120, 220, 15),         // burst 20 frames in
            new Clip("rainbow", rainbow(), 119, 238, 15),                         // 7 waves of 17 frames
            new Clip("confetti", gesture(Gesture.THUMBS_UP, 120), 120, 220, 15),
            new Clip("stars", gesture(Gesture.PEACE), 90, 60, 15),
            new Clip("fireworks", gesture(Gesture.ROCK), 120, 60, 15),            // 10 bursts of 12 frames
            new Clip("fire", fists(), 90, 45, 15),
            new Clip("finger-gun", shot(), 94, 94, 8),                            // one swing of the beam is 94.2 frames
            new Clip("laser-eyes", laser(), 126, 126, 8),                         // two sweeps of 62.8 frames
            new Clip("lightning", lightningPull(96), 96, 96, 6),
            new Clip("fireball", fireball(), 96, 96, 15),                         // 4 throws
            new Clip("hulk-smash", smash(60), 120, 222, 12),                      // two smashes, the first 18 frames in
            new Clip("ink", inkFlower(180), 180, 180, 10),
            musicClip()};
    }

    // ------------------------------------------------------------------ people (the same effects over webcam photos)

    static final double PHOTO_W = 1672; // the photos in assets/photos; all positions below are pixels in them

    /** A hand from (landmark, x, y) triples in photo pixels, scaled by {@code k}. Only the landmarks its effect reads are given. */
    static Hand posed(double k, double... lm) {
        Hand h = new Hand(1f);
        for (int j = 0; j < lm.length; j += 3) {
            h.x[(int) lm[j]] = lm[j + 1] * k;
            h.y[(int) lm[j]] = lm[j + 2] * k;
        }
        return h;
    }

    /** Still hands showing one gesture for the first {@code hold} frames of every {@code every}. One landmark list per hand. */
    static Scene posed(Gesture gs, int every, int hold, double[]... hands) {
        return (fx, w, h, i, t, dt) -> {
            for (int sl = 0; sl < hands.length && i % every < hold; sl++) fx.hand(sl, dt, w, h, gs, posed(w / PHOTO_W, hands[sl]), i % every == 0, t);
            fx.step(dt);
        };
    }

    /** Lightning between two still fingertips. */
    static Scene lightning(double x0, double y0, double x1, double y1) {
        return (fx, w, h, i, t, dt) -> {
            double k = w / PHOTO_W;
            fx.lightning(true, x0 * k, y0 * k, x1 * k, y1 * k, dt, w, h);
            fx.step(dt);
        };
    }

    /** One clip per photo: people-NAME is drawn over NAME.jpg, the effect placed on the hand in that photo. */
    static Clip[] people() {
        return new Clip[] {
            new Clip("people-hearts", posed(Gesture.POINT, 90, 90, new double[] {INDEX_TIP, 502, 352}), 90, 90, 15),
            new Clip("people-rainbow", posed(Gesture.OPEN_PALM, 119, 119, new double[] {WRIST, 395, 670, MIDDLE_MCP, 430, 400}), 119, 238, 15),
            new Clip("people-fists", posed(Gesture.FIST, 90, 90,
                new double[] {WRIST, 545, 825, MIDDLE_MCP, 550, 635, INDEX_MCP, 470, 635, PINKY_MCP, 630, 625},
                new double[] {WRIST, 1150, 835, MIDDLE_MCP, 1150, 645, INDEX_MCP, 1080, 645, PINKY_MCP, 1220, 655}), 90, 45, 15),
            new Clip("people-thumbs", posed(Gesture.THUMBS_UP, 150, 40, new double[] {THUMB_TIP, 475, 420}), 150, 280, 8), // a short thumbs up 20 frames in, then the confetti falls out of the picture
            new Clip("people-lightning", lightning(725, 572, 965, 576), 96, 96, 6)};
    }

    /** {@code top} drawn over {@code base} at the given opacity. */
    static BufferedImage blend(BufferedImage base, BufferedImage top, double alpha) {
        Graphics2D g = base.createGraphics();
        g.setComposite(java.awt.AlphaComposite.SrcOver.derive((float) alpha));
        g.drawImage(top, 0, 0, null);
        g.dispose();
        return base;
    }

    static File frameFile(File dir, String clip, int i) {
        return new File(new File(dir, clip), String.format("%04d.png", i));
    }

    /** Renders one clip as dir/name/0000.png ... */
    static void clip(File dir, Clip c, int w, int h, double fps, long seed) throws Exception {
        new File(dir, c.name()).mkdirs();
        EffectManager fx = new EffectManager(seed);
        Random shakeRnd = new Random(seed);
        double dt = 1 / fps;
        BufferedImage[] head = new BufferedImage[c.fade()];
        for (int i = 0; i < c.warm() + c.frames() + c.fade(); i++) {
            c.scene().tick(fx, w, h, i, i * dt, dt);
            int k = i - c.warm();
            if (k < 0) continue;
            BufferedImage img = background(w, h);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            double sh = fx.shake(); // the app shakes the whole picture; here the effects move over the still backdrop
            if (sh > 0.5) g.translate((shakeRnd.nextDouble() - 0.5) * sh, (shakeRnd.nextDouble() - 0.5) * sh);
            fx.render(g);
            if (c.over() != null) c.over().draw(g, w, h);
            g.dispose();
            if (k < c.fade()) head[k] = img;
            else if (k < c.frames()) ImageIO.write(img, "png", frameFile(dir, c.name(), k));
            else ImageIO.write(blend(img, head[k - c.frames()], (k - c.frames() + 1.0) / (c.fade() + 1)), "png", frameFile(dir, c.name(), k - c.frames()));
        }
    }

    /** dir/out: {@code seg} frames of each named clip back to back, cross-faded over {@code fade} frames, the last into the first. */
    static void montage(File dir, String out, Clip[] all, String[] names, int seg, int fade) throws Exception {
        new File(dir, out).mkdirs();
        int[] len = new int[names.length];
        for (int k = 0; k < names.length; k++) for (Clip c : all) if (c.name().equals(names[k])) len[k] = c.frames();
        for (int j = 0; j < names.length * seg; j++) {
            int k = j / seg, l = j % seg, prev = (k + names.length - 1) % names.length;
            BufferedImage img = ImageIO.read(frameFile(dir, names[k], l % len[k]));
            if (l < fade) img = blend(ImageIO.read(frameFile(dir, names[prev], (seg + l) % len[prev])), img, (l + 1.0) / (fade + 1));
            ImageIO.write(img, "png", frameFile(dir, out, j));
        }
    }

    // ------------------------------------------------------------------ runners

    static BufferedImage run(Scene sc, int w, int h, double fps, double snapAt, long seed) {
        EffectManager fx = new EffectManager(seed);
        double dt = 1 / fps;
        BufferedImage img = null;
        int frames = (int) Math.round(snapAt * fps);
        for (int i = 0; i <= frames; i++) sc.tick(fx, w, h, i, i * dt, dt);
        img = background(w, h);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        fx.render(g);
        g.dispose();
        return img;
    }

    static void sheet(String file, int cols, String[] names, Scene[] scenes, double[] snap, int tw, int th) throws Exception {
        int rows = (names.length + cols - 1) / cols;
        BufferedImage out = new BufferedImage(cols * tw, rows * th, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        for (int k = 0; k < names.length; k++) {
            BufferedImage t = run(scenes[k], tw, th, 30, snap[k], 7);
            g.drawImage(t, (k % cols) * tw, (k / cols) * th, null);
            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.BOLD, 16));
            g.drawString(names[k] + " @" + snap[k] + "s", (k % cols) * tw + 8, (k / cols) * th + 20);
        }
        g.dispose();
        ImageIO.write(out, "png", new File(file));
    }

    public static void main(String[] a) throws Exception {
        String mode = a[0];
        if (mode.equals("photo")) { // website: laser eyes + finger-gun beam over a photo; args: in.png out.png
            BufferedImage in = ImageIO.read(new File(a[1]));
            int w = in.getWidth(), h = in.getHeight();
            EffectManager fx = new EffectManager(7);
            Face f = new Face();
            f.hasMesh = true;
            f.x[IRIS_R] = 795; f.y[IRIS_R] = 352; f.x[IRIS_L] = 952; f.y[IRIS_L] = 326;
            f.x[EYE_R_OUT] = 755; f.y[EYE_R_OUT] = 352; f.x[EYE_L_OUT] = 990; f.y[EYE_L_OUT] = 322;
            f.x[FOREHEAD] = 880; f.y[FOREHEAD] = 200; f.x[CHIN] = 890; f.y[CHIN] = 600;
            f.x[LIP_TOP] = 890; f.y[LIP_TOP] = 485; f.x[LIP_BOT] = 890; f.y[LIP_BOT] = 505;
            for (int k = 0; k < FACE_OVAL.length; k++) {
                double ang = Math.PI * 2 * k / FACE_OVAL.length;
                f.x[FACE_OVAL[k]] = 885 + Math.sin(ang) * 170; f.y[FACE_OVAL[k]] = 400 - Math.cos(ang) * 230;
            }
            double dt = 1 / 30.0;
            for (int i = 0; i <= 24; i++) {
                fx.updateLaser(0, true, f, new boolean[] {true, true}, w * 0.97, h * 0.62, dt, w, h);
                fx.gunLaser(1, true, 205, 578, -1, -0.12, dt, w, h);
                fx.step(dt);
            }
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = out.createGraphics();
            g.drawImage(in, 0, 0, null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            fx.render(g);
            g.dispose();
            ImageIO.write(out, "png", new File(a[2]));
            return;
        }
        if (mode.equals("bench")) {
            int w = 1280, h = 720;
            for (int pass = 0; pass < 2; pass++) {  // pass 0 warms the JIT, pass 1 reports
                EffectManager fx = new EffectManager(3);
                Scene sc = worst();
                BufferedImage img = background(w, h);
                double dt = 1 / 30.0;
                int N = 360;
                double[] upd = new double[N], ren = new double[N];
                int maxP = 0;
                for (int i = 0; i < N; i++) {
                    long t0 = System.nanoTime();
                    sc.tick(fx, w, h, i, i * dt, dt);
                    long t1 = System.nanoTime();
                    Graphics2D g = img.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    fx.render(g);
                    g.dispose();
                    long t2 = System.nanoTime();
                    upd[i] = (t1 - t0) / 1e6;
                    ren[i] = (t2 - t1) / 1e6;
                    maxP = Math.max(maxP, fx.particleCount());
                }
                if (pass == 1) {
                    int from = 120; // skip ramp-up
                    System.out.printf("worst-case 1280x720, %d frames: step mean %.2f ms | render mean %.2f median %.2f p95 %.2f max %.2f ms | particles max %d%n",
                        N - from, mean(upd, from), mean(ren, from), med(ren, from), p95(ren, from), max(ren, from), maxP);
                    ImageIO.write(img, "png", new File(a[1], "worst.png"));
                }
            }
            return;
        }
        if (mode.equals("parts")) {
            String[] nm = {"confetti", "fire", "fireworks", "sparkles", "shockwave", "hearts", "laser x1", "gun shot", "ink x2", "faceEv+halo+breath", "smash"};
            Scene[] sc = {gesture(Gesture.THUMBS_UP), gesture(Gesture.FIST), gesture(Gesture.ROCK), gesture(Gesture.PEACE), gesture(Gesture.OPEN_PALM),
                gesture(Gesture.LOVE), laser(), shot(), ink(3), faceEvents(), smash()};
            for (int k = 0; k < nm.length; k++) {
                double best = 1e9, bs = 0;
                for (int rep = 0; rep < 4; rep++) {
                    EffectManager fx = new EffectManager(5);
                    BufferedImage img = background(1280, 720);
                    double sumR = 0, sumS = 0;
                    int cnt = 0;
                    for (int i = 0; i < 240; i++) {
                        long t0 = System.nanoTime();
                        sc[k].tick(fx, 1280, 720, i, i / 30.0, 1 / 30.0);
                        long t1 = System.nanoTime();
                        Graphics2D g = img.createGraphics();
                        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        fx.render(g);
                        g.dispose();
                        long t2 = System.nanoTime();
                        if (i >= 90) { sumS += (t1 - t0) / 1e6; sumR += (t2 - t1) / 1e6; cnt++; }
                    }
                    if (sumR / cnt < best) { best = sumR / cnt; bs = sumS / cnt; }
                }
                System.out.printf("%-22s step %.2f ms  render %.2f ms%n", nm[k], bs, best);
            }
            return;
        }
        if (mode.equals("people")) { // the website's webcam clips: the effects over the photos in a[1], plus a montage
            Clip[] all = people();
            for (Clip c : all) {
                backdrop = ImageIO.read(new File(a[1], c.name().substring("people-".length()) + ".jpg"));
                clip(new File(a[2]), c, 960, 540, 30, 7);
            }
            montage(new File(a[2]), "people", all, new String[] {"people-rainbow", "people-fists", "people-hearts", "people-lightning", "people-thumbs"}, 90, 12);
            return;
        }
        String dir = a[1];
        new File(dir).mkdirs();
        if (mode.equals("clips")) { // one looping PNG sequence per effect for the project website, plus a montage
            docBackground = true;
            Clip[] all = clips();
            for (Clip c : all) clip(new File(dir), c, 960, 540, 30, 7);
            montage(new File(dir), "featured", all, new String[] {"laser-eyes", "rainbow", "fireball", "lightning", "hulk-smash", "fireworks"}, 75, 12);
            return;
        }
        if (mode.equals("docs")) { // one picture per effect for the project website
            docBackground = true;
            Object[][] shots = {
                {"hearts", gesture(Gesture.LOVE), 1.2}, {"fire", gesture(Gesture.FIST), 1.2}, {"fireworks", gesture(Gesture.ROCK), 0.45},
                {"confetti", gesture(Gesture.THUMBS_UP), 1.2}, {"stars", gesture(Gesture.PEACE), 1.2}, {"rainbow", rainbow(), 1.0},
                {"laser-eyes", laser(), 0.8}, {"finger-gun", shot(), 0.8}, {"hulk-smash", smash(), 0.22}, {"ink", ink(3), 3.0},
                {"lightning", lightning(), 0.8}, {"fireball", fireball(), 1.0}};
            { // the MUSIC group: ladder, chord cursor, beat grid and the teacher
                dev.gesturefx.music.MusicStage ms = new dev.gesturefx.music.MusicStage();
                int W = 960, H = 540;
                ms.preview(6, 3, W * 0.78, H * 0.80 - (6.5 / 11.0) * H * 0.65, 4, 112, 5, W * 0.2, H * 0.45, true, 5);
                ms.previewExtras(2, 0.3, true, 0.8);
                EffectManager fx = new EffectManager(3);
                for (int i = 0; i < 18; i++) {
                    dev.gesturefx.fx.Particle p = new dev.gesturefx.fx.Particle();
                    p.shape = dev.gesturefx.fx.Particle.Shape.STAR;
                    p.x = W * 0.78 + Math.cos(i) * (6 + i * 3); p.y = H * 0.40 - i * 5; p.maxLife = p.life = 0.6; p.size = 8 + i % 5 * 2; p.color = java.awt.Color.getHSBColor(0.5f + 0.03f * i, 0.6f, 1f);
                    fx.spawn(p);
                }
                BufferedImage img = background(W, H);
                Graphics2D g = img.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                fx.render(g);
                ms.render(g, W, H);
                g.dispose();
                ImageIO.write(img, "png", new File(dir, "music.png"));
            }
            for (Object[] sh : shots) ImageIO.write(run((Scene) sh[1], 960, 540, 30, (Double) sh[2], 7), "png", new File(dir, sh[0] + ".png"));
            return;
        }
        if (mode.equals("sheets")) {
            Gesture[] g = HAND_G;
            String[] n1 = new String[g.length];
            Scene[] s1 = new Scene[g.length];
            double[] t1 = new double[g.length];
            for (int i = 0; i < g.length; i++) {
                n1[i] = g[i].name();
                s1[i] = gesture(g[i]);
                t1[i] = g[i] == Gesture.OPEN_PALM || g[i] == Gesture.ROCK ? 0.4 : 1.2;
            }
            sheet(dir + "/sheet_hands.png", 2, n1, s1, t1, 800, 450);
            sheet(dir + "/sheet_other.png", 2,
                new String[] {"LASER EYES", "GUN SHOTS", "INK 10Hz", "FACE EVENTS", "HULK SMASH", "RAINBOW PALM"},
                new Scene[] {laser(), shot(), ink(3), faceEvents(), smash(), rainbow()},
                new double[] {0.8, 0.8, 3.0, 0.6, 0.22, 1.0}, 800, 450);
        } else if (mode.equals("fps")) { // same scene at 15/30/60 fps: should look alike
            for (int fps : new int[] {15, 30, 60}) {
                for (String nm : new String[] {"fire", "fireworks", "confetti"}) {
                    Gesture gs = nm.equals("fire") ? Gesture.FIST : nm.equals("fireworks") ? Gesture.ROCK : Gesture.THUMBS_UP;
                    EffectManager fx = new EffectManager(11);
                    Scene sc = gesture(gs);
                    double dt = 1.0 / fps;
                    double sumY = 0;
                    int cnt = 0;
                    for (int i = 0; i <= (int) (1.5 * fps); i++) {
                        sc.tick(fx, 800, 450, i, i * dt, dt);
                        if (i >= fps) { sumY += fx.particleCount(); cnt++; }
                    }
                    System.out.printf("%s fps=%d meanCountOver[1..1.5s]=%.1f%n", nm, fps, sumY / cnt);
                }
            }
        }
    }

    static double mean(double[] v, int from) { double s = 0; for (int i = from; i < v.length; i++) s += v[i]; return s / (v.length - from); }
    static double max(double[] v, int from) { double m = 0; for (int i = from; i < v.length; i++) m = Math.max(m, v[i]); return m; }
    static double med(double[] v, int from) { double[] c = java.util.Arrays.copyOfRange(v, from, v.length); java.util.Arrays.sort(c); return c[c.length / 2]; }
    static double p95(double[] v, int from) { double[] c = java.util.Arrays.copyOfRange(v, from, v.length); java.util.Arrays.sort(c); return c[(int) (c.length * 0.95)]; }
}
