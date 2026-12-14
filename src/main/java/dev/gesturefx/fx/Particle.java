package dev.gesturefx.fx;

import java.awt.Color;

/** One simulated sprite. Plain physics: position, velocity, gravity, drag, lifetime. */
public final class Particle {
    public enum Shape { RECT, CIRCLE, STAR, RING, HEART }

    public Shape shape = Shape.CIRCLE;
    public double x, y, vx, vy;
    public double gravity, drag;      // drag: fraction of velocity lost per second
    public double life, maxLife;
    public double size, growth;       // growth: size change per second (rings)
    public double rot, spin;
    public double flutter, flutterSpeed; // confetti tumbling
    public Color color = Color.WHITE;

    public boolean update(double dt) {
        life -= dt;
        if (life <= 0) return false;
        vy += gravity * dt;
        double k = Math.max(0, 1 - drag * dt);
        vx *= k;
        vy *= k;
        x += vx * dt;
        y += vy * dt;
        rot += spin * dt;
        flutter += flutterSpeed * dt;
        size = Math.max(0, size + growth * dt);
        return true;
    }

    public double alpha() {
        double t = life / maxLife;
        return t > 0.25 ? 1 : Math.max(0, t / 0.25);
    }
}
