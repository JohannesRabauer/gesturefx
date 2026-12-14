package dev.gesturefx.fx;

import static dev.gesturefx.tracking.Hand.*;

import dev.gesturefx.gesture.Gesture;
import java.awt.Color;

/** Second batch of hand-gesture effects. */
public final class MoreEffects {
    private MoreEffects() {}

    /** Fist: flames lick up from the knuckles. */
    public static final class Fire implements Effect {
        private double carry;

        public Gesture trigger() { return Gesture.FIST; }

        public void update(EffectContext c) {
            carry += c.dt() * 160;
            double s = c.hand().size();
            for (; carry >= 1; carry--) {
                Particle p = new Particle();
                p.shape = Particle.Shape.CIRCLE;
                double kx = c.hand().x[INDEX_MCP] + (c.hand().x[PINKY_MCP] - c.hand().x[INDEX_MCP]) * c.rnd().nextDouble();
                double ky = c.hand().y[INDEX_MCP] + (c.hand().y[PINKY_MCP] - c.hand().y[INDEX_MCP]) * c.rnd().nextDouble();
                p.x = kx;
                p.y = ky - s * 0.2;
                p.vx = (c.rnd().nextDouble() - 0.5) * 70;
                p.vy = -120 - c.rnd().nextDouble() * 220;
                p.drag = 0.8;
                p.size = s * (0.10 + c.rnd().nextDouble() * 0.14);
                p.growth = -s * 0.12;
                p.flicker = 0.3f;
                p.maxLife = p.life = 0.5 + c.rnd().nextDouble() * 0.5;
                float heat = c.rnd().nextFloat();
                p.color = Color.getHSBColor(0.06f + heat * 0.09f, 0.85f, 1f); // yellow-orange at the base ...
                p.colorEnd = new Color(150, 24, 8);                              // ... cooling to dark red
                c.particles().add(p, c.rnd().nextDouble() * c.dt());
            }
        }
    }

    /** OK sign: a ring of gold stars blooms out of the circle. */
    public static final class Starburst implements Effect {
        private double timer;

        public Gesture trigger() { return Gesture.OK_SIGN; }

        public void update(EffectContext c) {
            timer -= c.dt();
            if (c.justActivated()) timer = 0;
            if (timer > 0) return;
            timer = 0.9;
            double x = (c.hand().x[THUMB_TIP] + c.hand().x[INDEX_TIP]) / 2, y = (c.hand().y[THUMB_TIP] + c.hand().y[INDEX_TIP]) / 2;
            starburst(c, x, y, 26, new Color(255, 223, 90));
        }
    }

    /** I-love-you sign: hearts rise from the bottom of the frame and burst from the hand. */
    public static final class HeartRain implements Effect {
        private double carry;

        public Gesture trigger() { return Gesture.LOVE; }

        public void update(EffectContext c) {
            if (c.justActivated()) {
                for (int i = 0; i < 40; i++) heart(c, c.hand().centerX(), c.hand().centerY(), true);
            }
            carry += c.dt() * 18;
            for (; carry >= 1; carry--) heart(c, c.rnd().nextDouble() * c.width(), c.height() + 20, false);
        }

        private static void heart(EffectContext c, double x, double y, boolean burst) {
            Particle p = new Particle();
            p.shape = Particle.Shape.HEART;
            p.pop = true;
            p.x = x;
            p.y = y;
            if (burst) {
                double a = c.rnd().nextDouble() * Math.PI * 2, v = 120 + c.rnd().nextDouble() * 260;
                p.vx = Math.cos(a) * v;
                p.vy = Math.sin(a) * v - 100;
                p.drag = 1.4;
                p.gravity = -60;
            } else {
                p.vx = (c.rnd().nextDouble() - 0.5) * 60;
                p.vy = -140 - c.rnd().nextDouble() * 120;
            }
            p.size = 10 + c.rnd().nextDouble() * 16;
            p.rot = (c.rnd().nextDouble() - 0.5) * 0.7;
            p.maxLife = p.life = 2.2 + c.rnd().nextDouble();
            p.color = new Color(255, 40 + c.rnd().nextInt(70), 100 + c.rnd().nextInt(80));
            c.particles().add(p, burst ? 0 : c.rnd().nextDouble() * c.dt());
        }
    }

    static void starburst(EffectContext c, double x, double y, int n, Color base) {
        for (int i = 0; i < n; i++) {
            Particle p = new Particle();
            p.shape = Particle.Shape.STAR;
            p.pop = true;
            p.trail = 0.05f;
            p.flicker = 0.25f;
            p.endScale = 0.4f;
            p.x = x;
            p.y = y;
            double a = Math.PI * 2 * i / n + c.rnd().nextDouble() * 0.2, v = 140 + c.rnd().nextDouble() * 260;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v;
            p.drag = 1.8;
            p.size = 7 + c.rnd().nextDouble() * 10;
            p.spin = (c.rnd().nextDouble() - 0.5) * 8;
            p.maxLife = p.life = 0.9 + c.rnd().nextDouble() * 0.5;
            p.color = c.rnd().nextInt(3) == 0 ? Color.WHITE : base;
            c.particles().add(p);
        }
        ring(c, x, y, 20, 380, base);
    }

    static void ring(EffectContext c, double x, double y, double size, double growth, Color color) {
        Particle r = new Particle();
        r.shape = Particle.Shape.RING;
        r.x = x;
        r.y = y;
        r.size = size;
        r.growth = growth;
        r.maxLife = r.life = 0.9;
        r.color = color;
        c.particles().add(r);
    }
}
