package dev.gesturefx.fx;

import static dev.gesturefx.tracking.MeshIdx.*;

import dev.gesturefx.analysis.FaceAnalyzer;
import dev.gesturefx.gesture.Gesture;
import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.Hand;
import java.awt.Color;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Owns the particle system and routes hand gestures, face events and two-hand events to effects. */
public final class EffectManager {
    private final ParticleSystem particles = new ParticleSystem();
    private final Ink ink = new Ink();
    private final Random rnd;
    /** One independent effect set per hand slot, so two hands can run the same gesture at once. */
    private final List<List<Effect>> effectsBySlot = java.util.stream.IntStream.range(0, dev.gesturefx.gesture.HandSlots.N).mapToObj(i -> newEffects()).toList();
    private final LaserShots shots = new LaserShots();
    private final List<double[]> waves = new ArrayList<>();   // rainbow waves in flight: x, y, age, r0
    private final double[] palmTimer = new double[dev.gesturefx.gesture.HandSlots.N], palmCarry = new double[dev.gesturefx.gesture.HandSlots.N];
    private static final double WAVE_LIFE = 1.1, WAVE_GROWTH = 540;
    private final LaserEyes[] lasers = {new LaserEyes(), new LaserEyes(), new LaserEyes()}; // one per person
    private final Lightning lightning = new Lightning();
    private final Fireballs fireballs;
    private int viewW = 1280, viewH = 720;
    private double hitCarry, hitFlash;
    private double shake;
    private double haloCarry, breathCarry;
    private double clock;

    public EffectManager() {
        this(System.nanoTime());
    }

    /** Seeded, so previews and benchmarks are reproducible. */
    public EffectManager(long seed) {
        rnd = new Random(seed);
        fireballs = new Fireballs(particles, rnd, this::fireImpact);
    }

    private static List<Effect> newEffects() {
        return List.of(new Effects.Confetti(), new Effects.Sparkles(),
            new Effects.Fireworks(), new Effects.Hearts(), new MoreEffects.Fire(),
            new MoreEffects.Starburst(), new MoreEffects.HeartRain());
    }

    // ------------------------------------------------------------------ hands

    /** Single-hand convenience (previews): route one gesture, then advance the frame. */
    public void update(double dt, int w, int h, Gesture active, Hand hand, boolean justActivated, double held) {
        hand(0, dt, w, h, active, hand, justActivated, held);
        step(dt);
    }

    /** Run the effect of one hand slot's gesture for this frame. */
    public void hand(int slot, double dt, int w, int h, Gesture active, Hand hand, boolean justActivated, double held) {
        if (active == Gesture.NONE || hand == null) return;
        particles.viewport(w, h);
        EffectContext ctx = new EffectContext(dt, w, h, hand, justActivated, held, particles, rnd);
        if (active == Gesture.OPEN_PALM) {
            rainbowPalm(slot, ctx);
            return;
        }
        for (Effect e : effectsBySlot.get(slot)) {
            if (e.trigger() == active) e.update(ctx);
        }
    }

    // ------------------------------------------------------------------ ink (DRAW group)

    /** The hand in {@code slot} is writing at (x, y). */
    public void inkDraw(int slot, double x, double y, double widthScale, int w, int h) {
        ink.setSize(w, h);
        ink.add(slot, x, y, widthScale);
    }

    /** The hand in {@code slot} stopped writing: the next touch starts a new stroke. */
    public void inkLift(int slot) {
        ink.endStroke(slot);
    }

    public void penOff() {
        ink.endStroke(0);
        ink.endStroke(1);
    }

    public void inkErase(double x, double y, double r, int w, int h) {
        ink.setSize(w, h);
        ink.erase(x, y, r);
        penOff();
    }

    /** Next ink colour, with a ring at (x, y) in the new colour. @return its name */
    public String nextInkColor(double x, double y, int w, int h) {
        ink.nextColor();
        MoreEffects.ring(new EffectContext(0, w, h, null, true, 0, particles, rnd), x, y, 18, 420, ink.color());
        return ink.colorName();
    }

    public void inkClearProgress(double x, double y, double p) {
        ink.clearProgress(x, y, p);
    }

    public void inkClear(double x, double y, int w, int h) {
        ink.clear();
        EffectContext c = new EffectContext(0, w, h, null, true, 0, particles, rnd);
        MoreEffects.ring(c, x, y, 30, 900, Color.WHITE);
        MoreEffects.ring(c, x, y, 20, 650, new Color(255, 90, 90));
    }

    /** Adds a ready-made particle (used by the music mode for note sparkles). */
    public void spawn(Particle p) {
        particles.add(p);
    }

    /** Advance particles, ink and shake once per frame, after all hand/face/laser calls. */
    public void step(double dt) {
        clock += dt;
        ink.update(dt);
        shots.update(dt);
        lightning.update(dt, particles);
        fireballs.update(dt);
        hitFlash = Math.max(0, hitFlash - dt);
        updateWaves(dt);
        particles.update(dt);
        shake *= Math.exp(-dt * 6);
    }

    // ------------------------------------------------------------------ rainbow palm (HAPPY group)

    private static Color rainbow(int i, int n) {
        return Color.getHSBColor(0.78f * (1f - (float) i / (n - 1)), 0.9f, 1f); // red outside, violet inside
    }

    /** Open palm: a rainbow wave leaves the palm every half second and wipes every other effect it reaches; sparkles stream off the hand. */
    private void rainbowPalm(int slot, EffectContext c) {
        Hand hd = c.hand();
        palmTimer[slot] -= c.dt();
        if (c.justActivated()) palmTimer[slot] = 0;
        if (palmTimer[slot] <= 0) {
            palmTimer[slot] = 0.55;
            double x = hd.centerX(), y = hd.centerY(), r0 = Math.max(40, hd.size() * 0.55);
            for (int i = 0; i < 7; i++) {
                Particle p = new Particle();
                p.shape = Particle.Shape.RING;
                p.immune = true;
                p.x = x;
                p.y = y;
                p.size = r0 - i * 6;
                p.growth = WAVE_GROWTH - i * 26;
                p.maxLife = p.life = WAVE_LIFE;
                p.color = rainbow(i, 7);
                particles.add(p);
            }
            waves.add(new double[] {x, y, 0, r0});
        }
        palmCarry[slot] += c.dt() * 70;
        for (; palmCarry[slot] >= 1; palmCarry[slot]--) {
            Particle p = new Particle();
            p.shape = rnd.nextInt(3) == 0 ? Particle.Shape.STAR : Particle.Shape.CIRCLE;
            p.immune = true;
            p.pop = true;
            double a = rnd.nextDouble() * Math.PI * 2, rr = hd.size() * (0.2 + rnd.nextDouble() * 0.5), v = 60 + rnd.nextDouble() * 200;
            p.x = hd.centerX() + Math.cos(a) * rr;
            p.y = hd.centerY() + Math.sin(a) * rr;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v - 30;
            p.drag = 1.2;
            p.size = 5 + rnd.nextDouble() * 8;
            p.trail = 0.05f;
            p.endScale = 0.3f;
            p.maxLife = p.life = 0.7 + rnd.nextDouble() * 0.6;
            p.color = Color.getHSBColor((float) ((clock * 0.6 + rnd.nextDouble() * 0.5) % 1.0), 0.8f, 1f);
            particles.add(p, rnd.nextDouble() * c.dt());
        }
    }

    /** The wave front wipes everything inside its outer (red) edge, whatever the hand does afterwards. */
    private void updateWaves(double dt) {
        for (int i = waves.size() - 1; i >= 0; i--) {
            double[] wv = waves.get(i);
            wv[2] += dt;
            double a = Math.min(wv[2], WAVE_LIFE);
            particles.erase(wv[0], wv[1], wv[3] + 2 * WAVE_GROWTH * a - WAVE_GROWTH * a * a / WAVE_LIFE + 10);
            if (wv[2] >= WAVE_LIFE) waves.remove(i);
        }
    }

    // ------------------------------------------------------------------ HERO group: laser shots, Hulk smash

    /** Finger gun: while {@code on}, a laser runs from the fingertip (x, y) along (dx, dy) to the edge of the picture. */
    public void gunLaser(int slot, boolean on, double x, double y, double dx, double dy, double dt, int w, int h) {
        double len = Math.hypot(dx, dy);
        if (!on || len < 1e-6) {
            shots.hold(slot, false, 0, 0, 0, 0, 0, dt);
            return;
        }
        dx /= len;
        dy /= len;
        double t = 1e9;
        if (dx > 1e-9) t = Math.min(t, (w - x) / dx); else if (dx < -1e-9) t = Math.min(t, -x / dx);
        if (dy > 1e-9) t = Math.min(t, (h - y) / dy); else if (dy < -1e-9) t = Math.min(t, -y / dy);
        t = Math.max(t, 80);
        gunLaserTo(slot, true, x, y, x + dx * t, y + dy * t, false, dt, w, h);
    }

    /** Finger gun beam that ends at (ex, ey); {@code hit} = it ends on a face, which gets the full impact. */
    public void gunLaserTo(int slot, boolean on, double x, double y, double ex, double ey, boolean hit, double dt, int w, int h) {
        if (!on) {
            shots.hold(slot, false, 0, 0, 0, 0, 0, dt);
            return;
        }
        viewW = w;
        viewH = h;
        double unit = Math.max(2.5, h * 0.0045);
        shots.hold(slot, true, x, y, ex, ey, unit, dt);
        particles.viewport(w, h);
        if (hit) hitBurst(ex, ey, false, dt);
        for (int k = 0; k < 2; k++) { // sparks where the beam lands
            Particle p = new Particle();
            p.shape = Particle.Shape.CIRCLE;
            p.x = ex;
            p.y = ey;
            double a = rnd.nextDouble() * Math.PI * 2, v = 80 + rnd.nextDouble() * 260;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v;
            p.drag = 2.2;
            p.gravity = 200;
            p.size = 2 + rnd.nextDouble() * 3;
            p.trail = 0.045f;
            p.endScale = 0.3f;
            p.maxLife = p.life = 0.25 + rnd.nextDouble() * 0.35;
            p.color = rnd.nextBoolean() ? new Color(120, 225, 255) : new Color(235, 250, 255);
            p.colorEnd = new Color(20, 90, 200);
            particles.add(p, rnd.nextDouble() * dt);
        }
    }

    /** A beam is landing on a face: a hot flash and a steady shower of sparks, a ring now and then, a little shake. */
    private void hitBurst(double x, double y, boolean red, double dt) {
        Color hot = red ? new Color(255, 120, 80) : new Color(130, 220, 255), core = red ? new Color(255, 235, 215) : Color.WHITE;
        hitCarry += dt;
        if (hitCarry >= 0.3) {
            hitCarry = 0;
            hitFlash = 0.12;
            Particle fl = new Particle();
            fl.x = x;
            fl.y = y;
            fl.size = viewH * 0.07;
            fl.maxLife = fl.life = 0.16;
            fl.color = core;
            fl.colorEnd = hot;
            particles.add(fl);
            Particle ring = new Particle();
            ring.shape = Particle.Shape.RING;
            ring.immune = true;
            ring.x = x;
            ring.y = y;
            ring.size = viewH * 0.012;
            ring.growth = viewH * 0.5;
            ring.maxLife = ring.life = 0.4;
            ring.color = hot;
            particles.add(ring);
            shake = Math.max(shake, 5);
        }
        for (int k = 0; k < 3; k++) {
            Particle p = new Particle();
            p.shape = Particle.Shape.CIRCLE;
            p.x = x;
            p.y = y;
            double a = rnd.nextDouble() * Math.PI * 2, v = 120 + rnd.nextDouble() * 420;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v;
            p.drag = 2.0;
            p.gravity = 260;
            p.size = 2 + rnd.nextDouble() * 3.5;
            p.trail = 0.05f;
            p.endScale = 0.3f;
            p.maxLife = p.life = 0.3 + rnd.nextDouble() * 0.4;
            p.color = rnd.nextBoolean() ? hot : core;
            p.colorEnd = red ? new Color(190, 40, 20) : new Color(20, 90, 200);
            particles.add(p, rnd.nextDouble() * dt);
        }
    }

    // ------------------------------------------------------------------ HERO group: lightning and fireballs

    /** Lightning between two fingertips while {@code on}. */
    public void lightning(boolean on, double x0, double y0, double x1, double y1, double dt, int w, int h) {
        viewW = w;
        viewH = h;
        particles.viewport(w, h);
        lightning.hold(on, x0, y0, x1, y1, Math.max(1.6, h * 0.0032), dt);
    }

    public boolean lightningOn() {
        return lightning.isOn();
    }

    /**
     * An open palm: a fireball grows in it and is thrown towards (tx, ty), shrinking as if it flew away from the camera.
     * @return true in the frame a ball leaves the hand
     */
    public boolean fireball(int slot, boolean palm, double x, double y, double size, double tx, double ty, boolean faceTarget, double dt, int w, int h) {
        viewW = w;
        viewH = h;
        particles.viewport(w, h);
        return fireballs.hand(slot, palm, x, y, size, tx, ty, faceTarget, dt);
    }

    public boolean fireballActive() {
        return fireballs.active();
    }

    private void fireImpact(double[] im) {
        double x = im[0], y = im[1], r = Math.max(30, im[2]), big = im[3] > 0 ? 1.35 : 1;
        EffectContext c = new EffectContext(0, viewW, viewH, null, true, 0, particles, rnd);
        Particle flash = new Particle();
        flash.x = x;
        flash.y = y;
        flash.size = r * 3.2 * big;
        flash.maxLife = flash.life = 0.24;
        flash.color = new Color(255, 250, 220);
        flash.colorEnd = new Color(255, 120, 30);
        particles.add(flash);
        MoreEffects.ring(c, x, y, r * 0.2, 380 * big, new Color(255, 240, 200));
        MoreEffects.ring(c, x, y, r * 0.16, 290 * big, new Color(255, 150, 40));
        MoreEffects.ring(c, x, y, r * 0.12, 200 * big, new Color(200, 50, 20));
        for (int i = 0; i < 46; i++) { // embers
            Particle p = new Particle();
            p.shape = Particle.Shape.CIRCLE;
            p.x = x;
            p.y = y;
            double a = rnd.nextDouble() * Math.PI * 2, v = (120 + rnd.nextDouble() * 620) * big;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v - 80;
            p.drag = 1.6;
            p.gravity = 380;
            p.size = 2.5 + rnd.nextDouble() * 5;
            p.trail = 0.06f;
            p.endScale = 0.25f;
            p.maxLife = p.life = 0.5 + rnd.nextDouble() * 0.9;
            p.color = rnd.nextBoolean() ? new Color(255, 215, 110) : new Color(255, 150, 50);
            p.colorEnd = new Color(190, 40, 10);
            particles.add(p);
        }
        for (int i = 0; i < 14; i++) { // fire rolling outwards, then smoke
            Particle p = new Particle();
            p.shape = Particle.Shape.CIRCLE;
            p.x = x + (rnd.nextDouble() - 0.5) * r * 0.5;
            p.y = y + (rnd.nextDouble() - 0.5) * r * 0.5;
            double a = rnd.nextDouble() * Math.PI * 2, v = 60 + rnd.nextDouble() * 260;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v - 50;
            p.drag = 2.0;
            p.size = r * (0.5 + rnd.nextDouble() * 0.6);
            p.growth = r * 0.6;
            p.maxLife = p.life = 0.8 + rnd.nextDouble() * 0.7;
            p.color = new Color(255, 140, 40);
            p.colorEnd = new Color(50, 44, 40);
            particles.add(p);
        }
        shake = Math.max(shake, 12 * big);
    }

    /** Hulk smash: two hands slammed together. Green shockwave, flying rubble, dust and a hard screen shake. */
    public void smash(double x, double y, int w, int h) {
        particles.viewport(w, h);
        shake = 30;
        EffectContext c = new EffectContext(0, w, h, null, true, 0, particles, rnd);
        Particle flash = new Particle();
        flash.x = x;
        flash.y = y;
        flash.size = Math.max(w, h) * 0.22;
        flash.maxLife = flash.life = 0.2;
        flash.color = Color.WHITE;
        flash.colorEnd = new Color(120, 255, 90);
        particles.add(flash);
        MoreEffects.ring(c, x, y, 30, 1250, Color.WHITE);
        MoreEffects.ring(c, x, y, 26, 980, new Color(90, 235, 70));
        MoreEffects.ring(c, x, y, 20, 720, new Color(40, 170, 40));
        Color[] rock = {new Color(120, 110, 96), new Color(86, 80, 72), new Color(150, 138, 118), new Color(70, 150, 60)};
        for (int i = 0; i < 70; i++) { // rubble thrown up and out
            Particle p = new Particle();
            p.shape = Particle.Shape.RECT;
            p.x = x + (rnd.nextDouble() - 0.5) * 60;
            p.y = y;
            double a = -Math.PI / 2 + (rnd.nextDouble() - 0.5) * 2.4, v = 350 + rnd.nextDouble() * 750;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v;
            p.gravity = 1100;
            p.drag = 0.5;
            p.size = 9 + rnd.nextDouble() * 18;
            p.rot = rnd.nextDouble() * Math.PI;
            p.spin = (rnd.nextDouble() - 0.5) * 14;
            p.maxLife = p.life = 1.4 + rnd.nextDouble() * 1.0;
            p.color = rock[rnd.nextInt(rock.length)];
            particles.add(p);
        }
        for (int i = 0; i < 22; i++) { // dust cloud rolling outwards
            Particle p = new Particle();
            p.shape = Particle.Shape.CIRCLE;
            p.x = x + (rnd.nextDouble() - 0.5) * 80;
            p.y = y + (rnd.nextDouble() - 0.5) * 30;
            double a = rnd.nextDouble() * Math.PI * 2, v = 80 + rnd.nextDouble() * 320;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v * 0.5 - 40;
            p.drag = 2.0;
            p.size = 16 + rnd.nextDouble() * 22;
            p.growth = 36;
            p.maxLife = p.life = 0.9 + rnd.nextDouble() * 0.7;
            p.color = new Color(150, 132, 104);
            p.colorEnd = new Color(60, 54, 44);
            particles.add(p);
        }
    }

    // ------------------------------------------------------------------ face

    public void updateFace(Face f, FaceAnalyzer an, List<FaceAnalyzer.Event> events, double dt, int w, int h) {
        particles.viewport(w, h);
        if (f == null || !f.hasMesh) return;
        EffectContext c = new EffectContext(dt, w, h, null, false, 0, particles, rnd);
        double cx = (f.x[EYE_R_OUT] + f.x[EYE_L_OUT]) / 2, cy = (f.y[EYE_R_OUT] + f.y[EYE_L_OUT]) / 2;
        double faceH = f.dist(FOREHEAD, CHIN);
        double roll = Math.atan2(f.y[EYE_L_OUT] - f.y[EYE_R_OUT], f.x[EYE_L_OUT] - f.x[EYE_R_OUT]);

        for (FaceAnalyzer.Event e : events) {
            switch (e.type()) {
                case "WINK" -> MoreEffects.starburst(c, e.x(), e.y(), 22, new Color(255, 105, 220));
                case "SURPRISE" -> {
                    for (int i = 0; i < 3; i++) {
                        Particle r = new Particle();
                        r.shape = Particle.Shape.RING;
                        r.x = cx;
                        r.y = cy;
                        r.size = faceH * (0.3 + i * 0.12);
                        r.growth = 500 + i * 120;
                        r.maxLife = r.life = 1.0 + i * 0.1;
                        r.color = new Color(255, 193 - i * 30, 7 + i * 60);
                        particles.add(r);
                    }
                    shake = Math.max(shake, 6);
                }
                case "SMILE" -> {
                    for (int i = 0; i < 18; i++) {
                        Particle p = new Particle();
                        p.shape = Particle.Shape.HEART;
                        p.pop = true;
                        p.x = cx + (rnd.nextDouble() - 0.5) * faceH * 0.8;
                        p.y = f.y[FOREHEAD];
                        p.vx = (rnd.nextDouble() - 0.5) * 120;
                        p.vy = -100 - rnd.nextDouble() * 160;
                        p.size = 9 + rnd.nextDouble() * 9;
                        p.maxLife = p.life = 1.6;
                        p.color = new Color(255, 70 + rnd.nextInt(60), 120 + rnd.nextInt(60));
                        particles.add(p);
                    }
                }
                case "BROW" -> MoreEffects.ring(c, cx, f.y[FOREHEAD], faceH * 0.2, 420, new Color(0, 229, 255));
                default -> { }
            }
        }

        // smiling: a halo of sparkles drifts off the face outline
        if (an.smiling()) {
            haloCarry += dt * 26;
            for (; haloCarry >= 1; haloCarry--) {
                int i = FACE_OVAL[rnd.nextInt(FACE_OVAL.length)];
                Particle p = new Particle();
                p.shape = Particle.Shape.STAR;
                p.pop = true;
                p.flicker = 0.4f;
                p.endScale = 0.3f;
                p.x = f.x[i];
                p.y = f.y[i];
                double ang = Math.atan2(f.y[i] - cy - faceH * 0.2, f.x[i] - cx);
                double v = 30 + rnd.nextDouble() * 90;
                p.vx = Math.cos(ang) * v;
                p.vy = Math.sin(ang) * v - 30;
                p.drag = 0.8;
                p.size = 5 + rnd.nextDouble() * 9;
                p.spin = (rnd.nextDouble() - 0.5) * 5;
                p.maxLife = p.life = 0.9 + rnd.nextDouble() * 0.6;
                p.color = rnd.nextBoolean() ? new Color(255, 236, 130) : Color.WHITE;
                particles.add(p, rnd.nextDouble() * dt);
            }
        }

        // mouth wide open: rainbow breath, pointed along the head's "down" direction
        if (an.mouthWide()) {
            breathCarry += dt * 140;
            double mx = (f.x[LIP_TOP] + f.x[LIP_BOT]) / 2, my = (f.y[LIP_TOP] + f.y[LIP_BOT]) / 2;
            double dirX = -Math.sin(roll), dirY = Math.cos(roll);
            for (; breathCarry >= 1; breathCarry--) {
                Particle p = new Particle();
                p.shape = Particle.Shape.CIRCLE;
                p.x = mx;
                p.y = my;
                double spread = (rnd.nextDouble() - 0.5) * 0.7;
                double v = 360 + rnd.nextDouble() * 320;
                double ca = Math.cos(spread), sa = Math.sin(spread);
                p.vx = (dirX * ca - dirY * sa) * v;
                p.vy = (dirX * sa + dirY * ca) * v;
                p.gravity = 380;
                p.drag = 0.7;
                p.size = faceH * (0.03 + rnd.nextDouble() * 0.04);
                p.trail = 0.035f;
                p.endScale = 0.5f;
                p.maxLife = p.life = 0.7 + rnd.nextDouble() * 0.4;
                p.color = Color.getHSBColor((float) ((clock * 0.8 + rnd.nextDouble() * 0.15) % 1.0), 0.85f, 1f);
                particles.add(p, rnd.nextDouble() * dt);
            }
        }
    }

    // ------------------------------------------------------------------ laser eyes

    /** Laser eyes: beams from both irises towards the gaze point (normalised screen coordinates). */
    public void updateLaser(int person, boolean active, Face f, boolean[] open, double targetX, double targetY, double dt, int w, int h) {
        updateLaser(person, active, f, open, targetX, targetY, false, dt, w, h);
    }

    /** As above; {@code hit} = the target point is another person's face: the beams end there and the face takes the impact. */
    public void updateLaser(int person, boolean active, Face f, boolean[] open, double targetX, double targetY, boolean hit, double dt, int w, int h) {
        viewW = w;
        viewH = h;
        boolean ok = active && f != null && f.hasMesh;
        if (ok && hit) hitBurst(targetX, targetY, true, dt);
        double[] ix = ok ? new double[] {f.x[IRIS_R], f.x[IRIS_L]} : null;
        double[] iy = ok ? new double[] {f.y[IRIS_R], f.y[IRIS_L]} : null;
        double faceH = ok ? f.dist(FOREHEAD, CHIN) : 100;
        lasers[person].update(ok, ix, iy, open, targetX, targetY, faceH, hit ? 0 : 0.22 * w, dt, particles, rnd);
    }

    /** Single-person convenience (previews). */
    public void updateLaser(boolean active, Face f, boolean[] open, double targetX, double targetY, double dt, int w, int h) {
        updateLaser(0, active, f, open, targetX, targetY, dt, w, h);
    }

    public boolean laserOn() {
        for (LaserEyes l : lasers) if (l.isOn()) return true;
        return false;
    }

    // ------------------------------------------------------------------ output

    public void render(Graphics2D g) {
        ink.render(g);
        for (LaserEyes l : lasers) l.render(g);
        shots.render(g);
        lightning.render(g);
        particles.render(g);
        fireballs.render(g);
    }

    public int particleCount() {
        return particles.count();
    }

    /** Current screen-shake amplitude in pixels. */
    public double shake() {
        return shake;
    }
}
