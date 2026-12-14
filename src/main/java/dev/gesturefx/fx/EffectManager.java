package dev.gesturefx.fx;

import static dev.gesturefx.tracking.MeshIdx.*;

import dev.gesturefx.analysis.FaceAnalyzer;
import dev.gesturefx.gesture.Gesture;
import dev.gesturefx.gesture.SaberTracker;
import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.Hand;
import java.awt.Color;
import java.awt.Graphics2D;
import java.util.List;
import java.util.Random;

/** Owns the particle system and routes hand gestures, face events and two-hand events to effects. */
public final class EffectManager {
    private final ParticleSystem particles = new ParticleSystem();
    private final Ink ink = new Ink();
    private final Random rnd;
    /** One independent effect set per hand slot, so two hands can run the same gesture at once. */
    private final List<List<Effect>> effectsBySlot = java.util.stream.IntStream.range(0, dev.gesturefx.gesture.HandSlots.N).mapToObj(i -> newEffects()).toList();
    private final Saber saber = new Saber();
    private final LaserEyes[] lasers = {new LaserEyes(), new LaserEyes(), new LaserEyes()}; // one per person
    private double shake;
    private double haloCarry, breathCarry;
    private double clock;

    public EffectManager() {
        this(System.nanoTime());
    }

    /** Seeded, so previews and benchmarks are reproducible. */
    public EffectManager(long seed) {
        rnd = new Random(seed);
    }

    private static List<Effect> newEffects() {
        return List.of(new Effects.Confetti(), new Effects.Sparkles(), new Effects.Shockwave(),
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
        for (Effect e : effectsBySlot.get(slot)) {
            if (e.trigger() == active) e.update(ctx);
        }
    }

    // ------------------------------------------------------------------ ink (DRAW group)

    /** The hand in {@code slot} is writing at (x, y). */
    public void inkDraw(int slot, double x, double y, int w, int h) {
        ink.setSize(w, h);
        ink.add(slot, x, y);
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

    /** Advance particles, ink and shake once per frame, after all hand/face/laser calls. */
    public void step(double dt) {
        clock += dt;
        ink.update(dt);
        particles.update(dt);
        shake *= Math.exp(-dt * 6);
    }

    /** Two hands met quickly: big burst plus a screen shake. */
    public void clap(double x, double y, int w, int h) {
        particles.viewport(w, h);
        shake = 14;
        EffectContext c = new EffectContext(0, w, h, null, true, 0, particles, rnd);
        MoreEffects.ring(c, x, y, 30, 900, Color.WHITE);
        MoreEffects.ring(c, x, y, 20, 650, new Color(0, 229, 255));
        MoreEffects.starburst(c, x, y, 44, new Color(255, 213, 79));
        for (int i = 0; i < 90; i++) {
            Particle p = new Particle();
            p.shape = Particle.Shape.RECT;
            p.x = x;
            p.y = y;
            double a = rnd.nextDouble() * Math.PI * 2, v = 200 + rnd.nextDouble() * 600;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v - 200;
            p.gravity = 600;
            p.drag = 0.8;
            p.size = 10 + rnd.nextDouble() * 10;
            p.spin = (rnd.nextDouble() - 0.5) * 10;
            p.flutterSpeed = 8;
            p.maxLife = p.life = 2 + rnd.nextDouble();
            p.color = Effects.PARTY[rnd.nextInt(Effects.PARTY.length)];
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

    // ------------------------------------------------------------------ laser eyes + lightsaber

    /** Laser eyes: beams from both irises towards the gaze point (normalised screen coordinates). */
    public void updateLaser(int person, boolean active, Face f, boolean[] open, double targetX, double targetY, double dt, int w, int h) {
        boolean ok = active && f != null && f.hasMesh;
        double[] ix = ok ? new double[] {f.x[IRIS_R], f.x[IRIS_L]} : null;
        double[] iy = ok ? new double[] {f.y[IRIS_R], f.y[IRIS_L]} : null;
        double faceH = ok ? f.dist(FOREHEAD, CHIN) : 100;
        lasers[person].update(ok, ix, iy, open, targetX, targetY, faceH, 0.22 * w, dt, particles, rnd);
    }

    /** Single-person convenience (previews). */
    public void updateLaser(boolean active, Face f, boolean[] open, double targetX, double targetY, double dt, int w, int h) {
        updateLaser(0, active, f, open, targetX, targetY, dt, w, h);
    }

    public boolean laserOn() {
        for (LaserEyes l : lasers) if (l.isOn()) return true;
        return false;
    }

    /** Lightsaber on a held object: the blade starts at the object's near end and runs along it, covering it. */
    public void updateSaber(SaberTracker.State st, double dt) {
        if (!st.active()) {
            saber.update(false, 0, 0, 0, -1, 0, 1, dt, particles, rnd);
            return;
        }
        double size = st.size();
        double blade = Math.max(1.3 * st.length(), 2.2 * size); // a bit longer than the object it replaces
        saber.update(true, st.bx(), st.by(), st.dx(), st.dy(), blade, Math.max(size * 0.07, blade * 0.016), dt, particles, rnd);
    }

    public boolean saberOn() {
        return saber.isOn();
    }

    // ------------------------------------------------------------------ output

    public void render(Graphics2D g) {
        ink.render(g);
        saber.render(g);
        for (LaserEyes l : lasers) l.render(g);
        particles.render(g);
    }

    public int particleCount() {
        return particles.count();
    }

    /** Current screen-shake amplitude in pixels. */
    public double shake() {
        return shake;
    }
}
