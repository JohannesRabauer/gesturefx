package dev.gesturefx.fx;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;

public final class ParticleSystem {
    private static final int MAX = 4000;
    private final List<Particle> particles = new ArrayList<>();

    public void add(Particle p) {
        if (particles.size() < MAX) particles.add(p);
    }

    public int count() {
        return particles.size();
    }

    public void update(double dt) {
        particles.removeIf(p -> !p.update(dt));
    }

    public void render(Graphics2D g) {
        AffineTransform base = g.getTransform();
        for (Particle p : particles) {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) p.alpha()));
            g.setColor(p.color);
            g.translate(p.x, p.y);
            g.rotate(p.rot);
            double s = p.size;
            switch (p.shape) {
                case RECT -> {
                    double h = s * Math.cos(p.flutter); // fake 3D tumble
                    g.fillRect((int) (-s / 2), (int) (-Math.abs(h) * 0.3), (int) s, Math.max(1, (int) (Math.abs(h) * 0.6)));
                }
                case CIRCLE -> g.fillOval((int) -s, (int) -s, (int) (2 * s), (int) (2 * s));
                case RING -> {
                    g.setStroke(new BasicStroke((float) Math.max(2, s * 0.06)));
                    g.drawOval((int) -s, (int) -s, (int) (2 * s), (int) (2 * s));
                }
                case STAR -> g.fill(star(s));
                case HEART -> g.fill(heart(s));
            }
            g.setTransform(base);
        }
        g.setComposite(AlphaComposite.SrcOver);
    }

    private static Polygon star(double r) {
        Polygon poly = new Polygon();
        for (int i = 0; i < 8; i++) {
            double ang = Math.PI * i / 4 - Math.PI / 2;
            double rad = (i % 2 == 0) ? r : r * 0.28;
            poly.addPoint((int) (Math.cos(ang) * rad), (int) (Math.sin(ang) * rad));
        }
        return poly;
    }

    private static Path2D heart(double s) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(0, s * 0.9);
        path.curveTo(-s * 1.6, -s * 0.2, -s * 0.7, -s * 1.3, 0, -s * 0.4);
        path.curveTo(s * 0.7, -s * 1.3, s * 1.6, -s * 0.2, 0, s * 0.9);
        path.closePath();
        return path;
    }
}
