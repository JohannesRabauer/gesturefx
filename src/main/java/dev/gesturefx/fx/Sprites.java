package dev.gesturefx.fx;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

/**
 * Pre-rendered soft sprites (glow blobs, glowing stars and hearts), cached per quantised colour and size bucket, so a
 * particle costs one image blit instead of a gradient fill. Sizes snap to a 1.22x geometric ladder, colours to 4 bits
 * per channel; both steps are below what the eye notices on moving particles.
 */
final class Sprites {
    record Sprite(BufferedImage img, double half) {}

    private static final double STEP = Math.log(1.22);
    // open-addressing table (no boxing, no per-lookup garbage); wiped when more than half full
    private static final int TABLE = 1 << 16;
    private static final long[] KEYS = new long[TABLE];
    private static final Sprite[] VALS = new Sprite[TABLE];
    private static int used;

    private Sprites() {}

    static final int GLOW = 0, STAR = 1, HEART = 2, CONFETTI = 3;
    /** Rotation steps: stars repeat every 90 degrees, hearts only tilt a little, confetti repeats every 180. */
    static final int STAR_BINS = 16, HEART_BINS = 9, CONF_BINS = 12;

    /** Quantise an rgb to the grid the cache is keyed on: 3 bits per channel for the freely varying glow/heart colours, 4 for palettes. */
    static int quant(int kind, int rgb) {
        if (kind == GLOW || kind == HEART) {
            int r = (rgb >> 21) & 7, g = (rgb >> 13) & 7, b = (rgb >> 5) & 7;
            return ((r * 255 / 7) << 16) | ((g * 255 / 7) << 8) | (b * 255 / 7);
        }
        int r = ((rgb >> 20) & 15) * 17, g = ((rgb >> 12) & 15) * 17, b = ((rgb >> 4) & 15) * 17;
        return (r << 16) | (g << 8) | b;
    }

    /** @param radius nominal radius of the shape; the sprite includes its halo. */
    static synchronized Sprite get(int kind, int variant, int rgb, double radius) {
        int bucket = Math.max(0, (int) Math.round(Math.log(Math.max(0.8, radius)) / STEP));
        int q = quant(kind, rgb);
        long key = ((long) kind << 52) | ((long) variant << 40) | ((long) bucket << 24) | q;
        key += 1; // 0 marks an empty slot
        int i = (int) ((key * 0x9E3779B97F4A7C15L) >>> 49) & (TABLE - 1);
        while (VALS[i] != null) {
            if (KEYS[i] == key) return VALS[i];
            i = (i + 1) & (TABLE - 1);
        }
        if (used >= TABLE * 3 / 8) {
            java.util.Arrays.fill(VALS, null);
            used = 0;
            i = (int) ((key * 0x9E3779B97F4A7C15L) >>> 49) & (TABLE - 1);
        }
        Sprite s = build(kind, variant, q, Math.exp(bucket * STEP));
        KEYS[i] = key;
        VALS[i] = s;
        used++;
        return s;
    }

    private static Sprite build(int kind, int variant, int rgb, double r) {
        double ext = kind == GLOW ? r : kind == CONFETTI ? r * 1.5 : r * 2.2; // star/heart sprites carry a halo wider than the shape
        int n = (int) Math.ceil(ext * 2) + 4;
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double c = n / 2.0;
        Color col = new Color(rgb);
        Color hot = mix(col, Color.WHITE, 0.7f);
        switch (kind) {
            case GLOW -> {
                // soft blob, white-hot centre: reads as an additive light even though it is composited SRC_OVER
                g.setPaint(new RadialGradientPaint((float) c, (float) c, (float) ext, new float[] {0f, 0.2f, 0.5f, 1f},
                    new Color[] {rgba(hot, 255), rgba(mix(col, Color.WHITE, 0.25f), 240), rgba(col, 100), rgba(col, 0)}));
                g.fill(new Ellipse2D.Double(c - ext, c - ext, 2 * ext, 2 * ext));
            }
            case STAR -> {
                halo(g, c, ext, col, 55);
                g.rotate(variant * (Math.PI / 2) / STAR_BINS, c, c);
                Path2D.Double p = new Path2D.Double();
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * i / 4 - Math.PI / 2, rad = (i % 2 == 0) ? r : r * 0.3;
                    if (i == 0) p.moveTo(c + Math.cos(a) * rad, c + Math.sin(a) * rad);
                    else p.lineTo(c + Math.cos(a) * rad, c + Math.sin(a) * rad);
                }
                p.closePath();
                g.setColor(col);
                g.fill(p);
                g.setColor(rgba(hot, 255));
                g.fill(new Ellipse2D.Double(c - r * 0.3, c - r * 0.3, r * 0.6, r * 0.6)); // hot centre
            }
            case HEART -> {
                halo(g, c, ext, col, 70);
                g.rotate((variant - HEART_BINS / 2) * 0.125, c, c);
                Path2D.Double p = heart(c, c, r);
                g.setPaint(new GradientPaint((float) c, (float) (c - r), mix(col, Color.WHITE, 0.35f), (float) c, (float) (c + r), mix(col, Color.BLACK, 0.12f)));
                g.fill(p);
                g.setColor(new Color(255, 255, 255, 150)); // little highlight on the left lobe
                g.fill(new Ellipse2D.Double(c - r * 0.85, c - r * 0.78, r * 0.38, r * 0.26));
            }
            case CONFETTI -> { // variant = rotBin * 12 + thickBin * 4 + shadeBin; r is the half length
                int rb = variant / 12, tb = (variant / 4) % 3, sb = variant % 4;
                float light = new float[] {0.05f, 0.3f, 0.12f, 0.4f}[sb]; // back faces dark, front faces bright; |cos| drives the rest
                Color base = sb >= 2 ? mix(col, Color.WHITE, light - 0.1f) : mix(col, Color.BLACK, 0.5f - light);
                double hh = Math.max(0.7, (tb + 0.5) / 3 * 0.3 * r * 2);
                g.rotate(rb * Math.PI / CONF_BINS, c, c);
                g.setColor(base);
                g.fill(new java.awt.geom.Rectangle2D.Double(c - r, c - hh, 2 * r, 2 * hh));
            }
            default -> { }
        }
        g.dispose();
        return new Sprite(img, n / 2.0);
    }

    private static void halo(Graphics2D g, double c, double ext, Color col, int a) {
        g.setPaint(new RadialGradientPaint((float) c, (float) c, (float) ext, new float[] {0f, 1f}, new Color[] {rgba(col, a), rgba(col, 0)}));
        g.fill(new Ellipse2D.Double(c - ext, c - ext, 2 * ext, 2 * ext));
    }

    static Path2D.Double heart(double cx, double cy, double s) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(cx, cy + s * 0.9);
        path.curveTo(cx - s * 1.6, cy - s * 0.2, cx - s * 0.7, cy - s * 1.3, cx, cy - s * 0.4);
        path.curveTo(cx + s * 0.7, cy - s * 1.3, cx + s * 1.6, cy - s * 0.2, cx, cy + s * 0.9);
        path.closePath();
        return path;
    }

    static Color rgba(Color c, int a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), a);
    }

    static Color mix(Color a, Color b, float t) {
        return new Color((int) (a.getRed() + (b.getRed() - a.getRed()) * t), (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
            (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    /** Linear blend of two packed rgb ints. */
    static int lerp(int a, int b, double t) {
        int r = (int) (((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = (int) (((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = (int) ((a & 255) + ((b & 255) - (a & 255)) * t);
        return (r << 16) | (g << 8) | bl;
    }
}
