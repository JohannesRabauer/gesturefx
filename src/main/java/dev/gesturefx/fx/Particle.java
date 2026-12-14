package dev.gesturefx.fx;

import java.awt.Color;

/**
 * One simulated sprite: position, velocity, gravity, drag, lifetime, plus the look curves (colour, size, flicker, trail).
 * {@link #update} is exact for any dt (drag is exponential), and {@link ParticleSystem} calls it in small sub-steps.
 */
public final class Particle {
    public enum Shape { RECT, CIRCLE, STAR, RING, HEART }

    public Shape shape = Shape.CIRCLE;
    public double x, y, vx, vy;
    public double gravity, drag;      // drag: fraction of velocity lost per second
    public double life, maxLife;
    public double size, growth;       // growth: size change per second (rings: total growth, eased out over the life)
    public double rot, spin;
    public double flutter, flutterSpeed; // confetti tumbling
    public Color color = Color.WHITE;
    /** If set, the colour drifts from {@link #color} to this over the life (fire cooling, fireworks fading to ember). */
    public Color colorEnd;
    /** 0..1 brightness flicker depth. */
    public float flicker;
    /** Motion streak length in seconds of travel (0 = none). */
    public float trail;
    /** Size multiplier reached at the end of life. */
    public float endScale = 1f;
    /** Stars and hearts pop in with a small overshoot. */
    public boolean pop;
    /** Survives {@link ParticleSystem#erase}: the rainbow wave's own sparkles and rings. */
    public boolean immune;

    float phase;        // set by ParticleSystem, desynchronises flicker
    Color[] shades;     // lazily built confetti shades

    public boolean update(double dt) {
        life -= dt;
        if (life <= 0) return false;
        vy += gravity * dt;
        double k = Math.exp(-drag * dt);
        vx *= k;
        vy *= k;
        x += vx * dt;
        y += vy * dt;
        rot += spin * dt;
        flutter += flutterSpeed * dt;
        if (shape == Shape.RING) size = Math.max(0, size + growth * 2 * (life / maxLife) * dt); // ease-out: same total, fast start
        else size = Math.max(0, size + growth * dt);
        return true;
    }

    /** Remaining life 1 -> 0. */
    public double t() {
        return life / maxLife;
    }

    /** Opacity: quick fade-in, smooth fade-out over the last third, optional flicker. */
    public double alpha() {
        double t = life / maxLife, age = maxLife - life;
        double a = t > 0.35 ? 1 : smooth(t / 0.35);
        if (age < 0.06 && shape != Shape.RECT) a *= age / 0.06;
        if (flicker > 0) a *= 1 - flicker * (0.5 + 0.5 * Math.sin(phase + age * 38));
        return a;
    }

    /** Current size including pop-in and size-over-life. */
    public double scaledSize() {
        double s = size;
        if (endScale != 1f) s *= 1 + (endScale - 1) * (1 - life / maxLife);
        if (pop) {
            double a = (maxLife - life) / 0.14;
            if (a < 1) s *= 0.3 + 0.7 * easeOutBack(a);
        }
        return s;
    }

    /** Packed rgb at the current point of the colour-over-life curve. */
    public int rgb() {
        int c = color.getRGB() & 0xFFFFFF;
        if (colorEnd == null) return c;
        double u = 1 - life / maxLife;
        return Sprites.lerp(c, colorEnd.getRGB() & 0xFFFFFF, u * u);
    }

    static double smooth(double x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    static double easeOutBack(double x) {
        double c1 = 1.9, c3 = c1 + 1, u = x - 1;
        return 1 + c3 * u * u * u + c1 * u * u;
    }
}
