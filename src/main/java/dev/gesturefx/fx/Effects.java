package dev.gesturefx.fx;

import static dev.gesturefx.tracking.Hand.*;

import dev.gesturefx.gesture.Gesture;
import java.awt.Color;
import java.util.List;

/** The built-in effects. */
public final class Effects {
    private Effects() {}

    static final Color[] PARTY = {
        new Color(255, 82, 82), new Color(255, 193, 7), new Color(76, 175, 80),
        new Color(33, 150, 243), new Color(156, 39, 176), new Color(255, 105, 180), new Color(0, 229, 255)};

    static Color pick(EffectContext c, Color[] palette) {
        return palette[c.rnd().nextInt(palette.length)];
    }

    /** Thumbs up: confetti rains from the top of the frame. */
    public static final class Confetti implements Effect {
        private double carry;

        public Gesture trigger() { return Gesture.THUMBS_UP; }

        public void update(EffectContext c) {
            if (c.justActivated()) {
                for (int i = 0; i < 120; i++) { // burst out of the hand
                    Particle p = confetti(c, c.hand().x[THUMB_TIP], c.hand().y[THUMB_TIP]);
                    double a = c.rnd().nextDouble() * Math.PI * 2, v = 200 + c.rnd().nextDouble() * 500;
                    p.vx = Math.cos(a) * v;
                    p.vy = Math.sin(a) * v - 300;
                    c.particles().add(p);
                }
            }
            carry += c.dt() * 260; // particles per second
            for (; carry >= 1; carry--) {
                Particle p = confetti(c, c.rnd().nextDouble() * c.width(), -20);
                p.vy = 80 + c.rnd().nextDouble() * 140;
                c.particles().add(p, c.rnd().nextDouble() * c.dt());
            }
        }

        private static Particle confetti(EffectContext c, double x, double y) {
            Particle p = new Particle();
            p.shape = Particle.Shape.RECT;
            p.x = x;
            p.y = y;
            p.vx = (c.rnd().nextDouble() - 0.5) * 120;
            p.gravity = 260;
            p.drag = 0.9;
            p.size = 12 + c.rnd().nextDouble() * 12;
            p.rot = c.rnd().nextDouble() * Math.PI;
            p.spin = (c.rnd().nextDouble() - 0.5) * 8;
            p.flutter = c.rnd().nextDouble() * 6;
            p.flutterSpeed = 6 + c.rnd().nextDouble() * 8;
            p.maxLife = p.life = 4 + c.rnd().nextDouble() * 2;
            p.color = pick(c, PARTY);
            return p;
        }
    }

    /** Peace sign: golden stars fly off the two raised fingertips. */
    public static final class Sparkles implements Effect {
        private static final Color[] GOLD = {
            new Color(255, 236, 130), new Color(255, 213, 79), new Color(255, 255, 255), new Color(128, 222, 234)};
        private double carry;

        public Gesture trigger() { return Gesture.PEACE; }

        public void update(EffectContext c) {
            carry += c.dt() * 90;
            for (; carry >= 1; carry--) {
                for (int tip : List.of(INDEX_TIP, MIDDLE_TIP)) {
                    Particle p = new Particle();
                    p.shape = Particle.Shape.STAR;
                    p.pop = true;
                    p.flicker = 0.35f;
                    p.trail = 0.04f;
                    p.endScale = 0.3f;
                    p.x = c.hand().x[tip];
                    p.y = c.hand().y[tip];
                    double a = c.rnd().nextDouble() * Math.PI * 2, v = 40 + c.rnd().nextDouble() * 160;
                    p.vx = Math.cos(a) * v;
                    p.vy = Math.sin(a) * v - 40;
                    p.gravity = 60;
                    p.drag = 1.2;
                    p.size = 6 + c.rnd().nextDouble() * 12;
                    p.spin = (c.rnd().nextDouble() - 0.5) * 6;
                    p.maxLife = p.life = 0.8 + c.rnd().nextDouble() * 0.8;
                    p.color = pick(c, GOLD);
                    c.particles().add(p, c.rnd().nextDouble() * c.dt());
                }
            }
        }
    }

    /** Open palm held up: concentric shockwave rings pulse out of the palm. */
    public static final class Shockwave implements Effect {
        private double timer;

        public Gesture trigger() { return Gesture.OPEN_PALM; }

        public void update(EffectContext c) {
            timer -= c.dt();
            if (timer > 0) return;
            timer = 0.45;
            Color[] rainbow = {new Color(255, 82, 82), new Color(255, 193, 7), new Color(76, 175, 80), new Color(33, 150, 243)};
            for (int i = 0; i < rainbow.length; i++) {
                Particle p = new Particle();
                p.shape = Particle.Shape.RING;
                p.x = c.hand().centerX();
                p.y = c.hand().centerY();
                p.size = c.hand().size() * 0.5 + i * 6;
                p.growth = 520 - i * 40;
                p.maxLife = p.life = 1.1;
                p.color = rainbow[i];
                c.particles().add(p);
            }
        }
    }

    /** Rock-on sign: fireworks burst around the hand. */
    public static final class Fireworks implements Effect {
        private double timer;

        public Gesture trigger() { return Gesture.ROCK; }

        public void update(EffectContext c) {
            timer -= c.dt();
            if (c.justActivated()) timer = 0;
            if (timer > 0) return;
            timer = 0.38;
            double bx = c.hand().centerX() + (c.rnd().nextDouble() - 0.5) * c.width() * 0.5;
            double by = Math.max(60, c.hand().centerY() - 120 - c.rnd().nextDouble() * 200);
            Color base = Color.getHSBColor(c.rnd().nextFloat(), 0.8f, 1f);
            Color ember = Sprites.mix(base, new Color(90, 20, 10), 0.6f);
            Particle flash = new Particle(); // brief burst flash
            flash.x = bx;
            flash.y = by;
            flash.size = 70;
            flash.maxLife = flash.life = 0.18;
            flash.color = Color.WHITE;
            flash.colorEnd = base;
            c.particles().add(flash);
            for (int i = 0; i < 130; i++) {
                Particle p = new Particle();
                p.shape = Particle.Shape.CIRCLE;
                p.x = bx;
                p.y = by;
                double a = c.rnd().nextDouble() * Math.PI * 2, v = 80 + c.rnd().nextDouble() * 460;
                p.vx = Math.cos(a) * v;
                p.vy = Math.sin(a) * v;
                p.gravity = 220;
                p.drag = 1.6;
                p.size = 3.2 + c.rnd().nextDouble() * 4.2;
                p.trail = 0.07f;
                p.endScale = 0.45f;
                p.flicker = 0.3f;
                p.maxLife = p.life = 1.0 + c.rnd().nextDouble() * 0.9;
                p.color = c.rnd().nextInt(4) == 0 ? Color.WHITE : Sprites.mix(base, Color.WHITE, 0.35f);
                p.colorEnd = ember;
                c.particles().add(p);
            }
        }
    }

    /** Pointing: a trail of little hearts from the fingertip. */
    public static final class Hearts implements Effect {
        private double carry;

        public Gesture trigger() { return Gesture.POINT; }

        public void update(EffectContext c) {
            carry += c.dt() * 14;
            for (; carry >= 1; carry--) {
                Particle p = new Particle();
                p.shape = Particle.Shape.HEART;
                p.pop = true;
                p.x = c.hand().x[INDEX_TIP] + (c.rnd().nextDouble() - 0.5) * 20;
                p.y = c.hand().y[INDEX_TIP];
                p.vx = (c.rnd().nextDouble() - 0.5) * 50;
                p.vy = -60 - c.rnd().nextDouble() * 60;
                p.size = 9 + c.rnd().nextDouble() * 9;
                p.rot = (c.rnd().nextDouble() - 0.5) * 0.6;
                p.maxLife = p.life = 1.6;
                p.color = new Color(255, 64 + c.rnd().nextInt(60), 110 + c.rnd().nextInt(60));
                c.particles().add(p, c.rnd().nextDouble() * c.dt());
            }
        }
    }
}
