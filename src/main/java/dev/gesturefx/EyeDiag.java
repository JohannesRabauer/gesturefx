package dev.gesturefx;

import dev.gesturefx.analysis.Snapshot;
import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.Hand;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Opt-in diagnostic (-Dgesturefx.eyeLog=true): one CSV row per frame so we can tell whether effects, a raised hand,
 * the face events that trigger effects, or monitor light correlate with the measured eye opening.
 * Effects are drawn after tracking, so a pixel feedback is impossible; this checks the indirect causes.
 * Summarise with: python tools/eyelog_summary.py eyelog.csv
 */
public final class EyeDiag implements AutoCloseable {
    private final PrintWriter out;
    private int rows;

    private EyeDiag(PrintWriter out) {
        this.out = out;
        out.println("t,mode,present,ear,ear_base,ear_ratio,brow,mouth,hands,hand_face_dist,fx_active,particles,laser,saber,face_events,face_luma");
    }

    /** @return a logger when -Dgesturefx.eyeLog is set (value true, or a file name), else null. */
    public static EyeDiag openIfEnabled() {
        String v = System.getProperty("gesturefx.eyeLog");
        if (v == null || v.equalsIgnoreCase("false")) return null;
        Path p = Path.of(v.equalsIgnoreCase("true") ? "eyelog.csv" : v);
        try {
            System.out.println("[eyelog] writing " + p.toAbsolutePath());
            return new EyeDiag(new PrintWriter(Files.newBufferedWriter(p)));
        } catch (IOException e) {
            System.out.println("[eyelog] cannot open " + p + ": " + e);
            return null;
        }
    }

    /** Mean brightness (0..255) of the central part of the face box, read from the unmodified camera image. */
    public static double faceLuma(BufferedImage raw, Face f) {
        if (f == null) return Double.NaN;
        byte[] d = ((DataBufferByte) raw.getRaster().getDataBuffer()).getData();
        int w = raw.getWidth(), h = raw.getHeight();
        int x0 = (int) Math.max(0, f.bx + f.bw * 0.2), x1 = (int) Math.min(w - 1, f.bx + f.bw * 0.8);
        int y0 = (int) Math.max(0, f.by + f.bh * 0.2), y1 = (int) Math.min(h - 1, f.by + f.bh * 0.8);
        long sum = 0;
        int n = 0;
        for (int y = y0; y <= y1; y += 4) {
            for (int x = x0; x <= x1; x += 4) {
                int i = (y * w + x) * 3;
                sum += (d[i] & 0xff) + (d[i + 1] & 0xff) + (d[i + 2] & 0xff);
                n++;
            }
        }
        return n == 0 ? Double.NaN : sum / (3.0 * n);
    }

    public void row(double t, String mode, Face face, Snapshot s, List<Hand> hands, boolean fxActive, int particles,
                    boolean laser, boolean saber, String faceEvents, double luma) {
        double hd = Double.NaN; // nearest hand centre to the face centre, in face widths
        if (face != null && face.bw > 0) {
            for (Hand h : hands) {
                double d = Math.hypot(h.centerX() - (face.bx + face.bw / 2), h.centerY() - (face.by + face.bh / 2)) / face.bw;
                if (Double.isNaN(hd) || d < hd) hd = d;
            }
        }
        double ratio = s.earBase() > 0 ? s.ear() / s.earBase() : Double.NaN;
        out.printf(java.util.Locale.ROOT, "%.3f,%s,%d,%.4f,%.4f,%.3f,%.3f,%.3f,%d,%.2f,%d,%d,%d,%d,%s,%.1f%n",
            t, mode, s.present() ? 1 : 0, s.ear(), s.earBase(), ratio, s.brow(), s.mouth(), hands.size(), hd,
            fxActive ? 1 : 0, particles, laser ? 1 : 0, saber ? 1 : 0, faceEvents, luma);
        if (++rows % 30 == 0) out.flush(); // survives System.exit / a killed process
    }

    @Override
    public void close() {
        out.close();
    }
}
