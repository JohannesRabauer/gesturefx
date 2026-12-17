package dev.gesturefx.fx;

import dev.gesturefx.gesture.HandSlots;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/**
 * Fireballs thrown from an open palm. A ball grows in the palm, then flies away "into the screen": it shrinks as if it
 * moved away from the camera, trailing flames, and explodes at its target (another person's face, else the middle of
 * the picture). Holding the palm open throws the next ball a moment later.
 */
final class Fireballs {
    private static final double FLIGHT = 0.85, FIRST_CHARGE = 0.3, NEXT_CHARGE = 0.8;

    private static final int TAIL = 16;

    private static final class Ball {
        double sx, sy, tx, ty, age, size0, px, py, size, seed;
        boolean face;
        final double[][] tail = new double[TAIL][3]; // recent x, y, size, newest first
        int tailN;
        double tailClock;
    }

    private final ParticleSystem ps;
    private final Random rnd;
    private final Consumer<double[]> onImpact; // x, y, size, 1 when it hit a face
    private final List<Ball> balls = new ArrayList<>();
    private final double[] charge = new double[HandSlots.N], ox = new double[HandSlots.N], oy = new double[HandSlots.N], os = new double[HandSlots.N];
    private final boolean[] fired = new boolean[HandSlots.N];
    private double clock;

    Fireballs(ParticleSystem ps, Random rnd, Consumer<double[]> onImpact) {
        this.ps = ps;
        this.rnd = rnd;
        this.onImpact = onImpact;
    }

    boolean active() {
        if (!balls.isEmpty()) return true;
        for (double c : charge) if (c > 0.03) return true;
        return false;
    }

    /** @return true in the frame a ball was thrown */
    boolean hand(int slot, boolean palm, double x, double y, double size, double tx, double ty, boolean face, double dt) {
        boolean thrown = false;
        if (palm) {
            ox[slot] = x;
            oy[slot] = y - size * 0.1;
            os[slot] = size;
            charge[slot] += dt / (fired[slot] ? NEXT_CHARGE : FIRST_CHARGE);
            if (charge[slot] >= 1) {
                charge[slot] = 0;
                fired[slot] = true;
                thrown = true;
                Ball b = new Ball();
                b.sx = ox[slot];
                b.sy = oy[slot];
                b.size0 = size * 1.0;
                b.tx = tx;
                b.ty = ty;
                b.face = face;
                b.px = b.sx;
                b.py = b.sy;
                b.size = b.size0;
                b.seed = rnd.nextDouble() * 6.28;
                balls.add(b);
                muzzle(b);
            }
        } else {
            charge[slot] = Math.max(0, charge[slot] - 4 * dt);
            if (charge[slot] == 0) fired[slot] = false;
        }
        return thrown;
    }

    private void flame(double x, double y, double size, double vx, double vy, double life) {
        Particle p = new Particle();
        p.shape = Particle.Shape.CIRCLE;
        p.x = x;
        p.y = y;
        p.vx = vx;
        p.vy = vy;
        p.drag = 1.5;
        p.gravity = -90; // flames rise
        p.size = size;
        p.endScale = 0.15f;
        p.flicker = 0.25f;
        p.maxLife = p.life = life;
        p.color = rnd.nextInt(3) == 0 ? new Color(255, 235, 150) : new Color(255, 170, 40);
        p.colorEnd = new Color(190, 35, 10);
        ps.add(p);
    }

    /** Leaving the hand: a ring and a burst of sparks along the flight direction. */
    private void muzzle(Ball b) {
        Particle ring = new Particle();
        ring.shape = Particle.Shape.RING;
        ring.immune = true;
        ring.x = b.sx;
        ring.y = b.sy;
        ring.size = b.size0 * 0.5;
        ring.growth = b.size0 * 4;
        ring.maxLife = ring.life = 0.3;
        ring.color = new Color(255, 200, 110);
        ps.add(ring);
        double dx = b.tx - b.sx, dy = b.ty - b.sy, dl = Math.hypot(dx, dy) + 1e-9;
        for (int i = 0; i < 24; i++) {
            Particle p = new Particle();
            p.shape = Particle.Shape.CIRCLE;
            p.x = b.sx;
            p.y = b.sy;
            double a = Math.atan2(dy, dx) + rnd.nextGaussian() * 0.35, v = 200 + rnd.nextDouble() * 700;
            p.vx = Math.cos(a) * v;
            p.vy = Math.sin(a) * v;
            p.drag = 3;
            p.size = 2 + rnd.nextDouble() * 4;
            p.trail = 0.06f;
            p.endScale = 0.2f;
            p.maxLife = p.life = 0.25 + rnd.nextDouble() * 0.3;
            p.color = rnd.nextBoolean() ? new Color(255, 240, 190) : new Color(255, 170, 60);
            p.colorEnd = new Color(200, 50, 10);
            ps.add(p);
        }
    }

    void update(double dt) {
        clock += dt;
        for (int s = 0; s < charge.length; s++) {
            if (charge[s] < 0.05) continue;
            double r = os[s] * (0.2 + 0.5 * charge[s]);
            // flames licking off the growing ball in the palm
            if (rnd.nextDouble() < dt * 70) flame(ox[s] + rnd.nextGaussian() * r * 0.4, oy[s] + rnd.nextGaussian() * r * 0.3, r * (0.5 + rnd.nextDouble() * 0.5), rnd.nextGaussian() * 30, -60 - rnd.nextDouble() * 90, 0.35 + rnd.nextDouble() * 0.3);
            // energy sucked into the palm from all around, curving in: the Kamehameha charge
            int n = (int) (dt * 90 * charge[s]) + (rnd.nextDouble() < dt * 90 * charge[s] % 1 ? 1 : 0);
            for (int k = 0; k < n; k++) {
                double a = rnd.nextDouble() * Math.PI * 2, R = os[s] * (1.3 + rnd.nextDouble() * 1.1), life = 0.28 + rnd.nextDouble() * 0.15;
                Particle p = new Particle();
                p.shape = Particle.Shape.CIRCLE;
                p.x = ox[s] + Math.cos(a) * R;
                p.y = oy[s] + Math.sin(a) * R;
                double v = R / life; // arrives at the ball when it dies, with a sideways swirl
                p.vx = -Math.cos(a) * v - Math.sin(a) * v * 0.5;
                p.vy = -Math.sin(a) * v + Math.cos(a) * v * 0.5;
                p.size = 2 + rnd.nextDouble() * 3.2;
                p.trail = 0.07f;
                p.endScale = 0.4f;
                p.maxLife = p.life = life;
                p.color = rnd.nextInt(3) == 0 ? Color.WHITE : new Color(255, 205, 100);
                p.colorEnd = new Color(255, 90, 20);
                p.immune = true;
                ps.add(p);
            }
        }
        for (int i = balls.size() - 1; i >= 0; i--) {
            Ball b = balls.get(i);
            double lastX = b.px, lastY = b.py;
            b.age += dt;
            double u = Math.min(1, b.age / FLIGHT), e = 1 - Math.pow(1 - u, 2.2); // fast out of the hand, slower as it gets far away
            double dx = b.tx - b.sx, dy = b.ty - b.sy;
            b.px = b.sx + dx * e;
            b.py = b.sy + dy * e - Math.sin(Math.PI * u) * 0.05 * Math.hypot(dx, dy); // a slight arc
            b.size = b.size0 * (1 - 0.7 * e);
            double mx = b.px - lastX, my = b.py - lastY, ml = Math.hypot(mx, my) + 1e-9;
            b.tailClock += dt;
            if (b.tailClock >= 0.018) { // keep a short history of positions for the comet tail
                b.tailClock = 0;
                System.arraycopy(b.tail, 0, b.tail, 1, TAIL - 1);
                b.tail[0] = new double[] {b.px, b.py, b.size};
                b.tailN = Math.min(TAIL, b.tailN + 1);
            }
            int n = (int) (dt * 260) + (rnd.nextDouble() < dt * 260 % 1 ? 1 : 0);
            for (int k = 0; k < n; k++) { // trail: flames and a few embers flung back
                double back = -(0.6 + rnd.nextDouble() * 0.9);
                flame(b.px + rnd.nextGaussian() * b.size * 0.3, b.py + rnd.nextGaussian() * b.size * 0.3, b.size * (0.55 + rnd.nextDouble() * 0.6),
                    mx / ml * 70 * back + rnd.nextGaussian() * 25, my / ml * 70 * back + rnd.nextGaussian() * 25, 0.22 + rnd.nextDouble() * 0.3);
            }
            if (rnd.nextDouble() < dt * 40) {
                Particle p = new Particle();
                p.shape = Particle.Shape.CIRCLE;
                p.x = b.px;
                p.y = b.py;
                p.vx = rnd.nextGaussian() * 60 - mx / ml * 40;
                p.vy = rnd.nextGaussian() * 60 - my / ml * 40;
                p.gravity = 220;
                p.drag = 1.2;
                p.size = 1.8 + rnd.nextDouble() * 2.5;
                p.trail = 0.05f;
                p.maxLife = p.life = 0.4 + rnd.nextDouble() * 0.4;
                p.color = new Color(255, 215, 120);
                p.colorEnd = new Color(220, 60, 10);
                ps.add(p);
            }
            if (u >= 1) {
                onImpact.accept(new double[] {b.tx, b.ty, b.size0, b.face ? 1 : 0});
                balls.remove(i);
            }
        }
    }

    private static void blob(Graphics2D g, int rgb, double cx, double cy, double r, double alpha) {
        Sprites.Sprite sp = Sprites.get(Sprites.GLOW, 0, rgb, r);
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.max(0, Math.min(1, alpha))));
        g.drawImage(sp.img(), (int) Math.round(cx - sp.half()), (int) Math.round(cy - sp.half()), null);
    }

    /** The glowing body: a wide orange halo, turbulent flame lobes circling a hot core, a white centre. */
    private void ball(Graphics2D g, double x, double y, double r, double power, double seed) {
        double fl = 1 + 0.07 * Math.sin(clock * 41 + seed) + 0.05 * Math.sin(clock * 23 + seed * 2);
        blob(g, 0xFF3A08, x, y, r * 2.3 * fl, 0.38 * power);
        blob(g, 0xFF6A12, x, y, r * 1.55 * fl, 0.7 * power);
        for (int k = 0; k < 6; k++) { // flame lobes tumbling around the core
            double a = clock * (5 + k * 0.7) * (k % 2 == 0 ? 1 : -1) + seed + k * 1.05, d = r * (0.28 + 0.14 * Math.sin(clock * 9 + k * 2 + seed));
            blob(g, k % 2 == 0 ? 0xFFA028 : 0xFF7A18, x + Math.cos(a) * d, y + Math.sin(a) * d * 0.9 - r * 0.1, r * (0.62 + 0.12 * Math.sin(clock * 13 + k)), 0.7 * power);
        }
        blob(g, 0xFFD060, x, y, r * 0.85 * fl, 0.95 * power);
        blob(g, 0xFFF6D8, x, y, r * 0.5 * fl, power);
        blob(g, 0xFFFFFF, x, y, r * 0.25 * fl, power);
    }

    /** The comet tail: glows along the recent path (two per step, so it is a smooth streak), orange outside, yellow inside. */
    private void tail(Graphics2D g, Ball b) {
        if (b.tailN < 2) return;
        double[] prev = {b.px, b.py, b.size};
        for (int i = 0; i < b.tailN; i++) {
            double[] q = b.tail[i];
            double k = 1 - (i + 1.0) / (b.tailN + 1);
            for (int h = 0; h < 2; h++) {
                double f = h / 2.0, x = prev[0] + (q[0] - prev[0]) * f, y = prev[1] + (q[1] - prev[1]) * f, r = (prev[2] + (q[2] - prev[2]) * f) * (0.55 + 0.6 * k);
                blob(g, 0xFF5A14, x, y, r * 1.1, 0.30 * k);
                blob(g, 0xFFB040, x, y, r * 0.6, 0.38 * k);
            }
            prev = q;
        }
    }

    void render(Graphics2D g) {
        for (int s = 0; s < charge.length; s++) {
            if (charge[s] < 0.05) continue;
            ball(g, ox[s], oy[s], os[s] * (0.18 + 0.5 * charge[s]), Math.min(1, charge[s] * 2), s);
        }
        for (Ball b : balls) {
            tail(g, b);
            ball(g, b.px, b.py, b.size, 1, b.seed);
        }
        g.setComposite(AlphaComposite.SrcOver);
    }
}
