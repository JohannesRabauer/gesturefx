package dev.gesturefx;

import static org.bytedeco.opencv.global.opencv_imgcodecs.imread;

import dev.gesturefx.analysis.EventLog;
import dev.gesturefx.analysis.FaceAnalyzer;
import dev.gesturefx.analysis.Snapshot;
import dev.gesturefx.fx.EffectManager;
import dev.gesturefx.gesture.Gesture;
import dev.gesturefx.hud.Hud;
import dev.gesturefx.hud.Theme;
import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.FaceTracker;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.bytedeco.opencv.opencv_core.Mat;

/** Renders the full HUD for a still photo (no camera needed). Usage: HudPreview modelDir image out.png [W H] */
public final class HudPreview {
    public static void main(String[] a) throws Exception {
        int W = a.length > 4 ? Integer.parseInt(a[3]) : 1280, H = a.length > 4 ? Integer.parseInt(a[4]) : 720;
        Mat m = imread(a[1]);
        BufferedImage img = new BufferedImage(m.cols(), m.rows(), BufferedImage.TYPE_3BYTE_BGR);
        m.data().get(((DataBufferByte) img.getRaster().getDataBuffer()).getData());

        FaceAnalyzer an = new FaceAnalyzer();
        EventLog log = new EventLog(12);
        EffectManager fx = new EffectManager();
        Face face = null;
        List<FaceAnalyzer.Event> evs = new ArrayList<>();
        try (FaceTracker ft = new FaceTracker(Path.of(a[0]))) {
            face = ft.detect(m, true);
            double t = 0;
            for (int i = 0; i < 150; i++) { // let smoothing / histories fill, as in a live session
                t += 0.033;
                evs = an.update(face, 0.033, t);
                for (FaceAnalyzer.Event e : evs) log.add(EventLog.Kind.FACE, e.label(), t);
                fx.updateFace(face, an, evs, 0.033, img.getWidth(), img.getHeight());
                fx.update(0.033, img.getWidth(), img.getHeight(), Gesture.NONE, null, false, 0);
            }
            log.add(EventLog.Kind.GESTURE, "Thumbs up", t - 6);
            log.add(EventLog.Kind.EMOTION, "MOOD: SURPRISE", t - 3);
            log.add(EventLog.Kind.GAZE, "GAZE CALIBRATED", t - 1);

            Snapshot sn = an.snapshot(t);
            Graphics2D g2 = img.createGraphics();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            App.drawFace(g2, face, sn, false, t, false);
            fx.render(g2);
            g2.dispose();

            BufferedImage out = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = out.createGraphics();
            g.setColor(Theme.BG);
            g.fillRect(0, 0, W, H);
            double s = Math.min((double) W / img.getWidth(), (double) H / img.getHeight());
            int w = (int) (img.getWidth() * s), h = (int) (img.getHeight() * s);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(img, (W - w) / 2, (H - h) / 2, w, h, null);
            new Hud().draw(g, W, H, sn, log.snapshot(), new Hud.Info(29, 34, 1, "Thumbs up", t, false, dev.gesturefx.gesture.GestureMode.valueOf(System.getProperty("mode", "HAPPY")).ordinal(), true, true, a.length > 5 && a[5].equals("guide"), dev.gesturefx.gesture.GestureMode.valueOf(System.getProperty("mode", "HAPPY")).hint, "OFF"));
            g.dispose();
            ImageIO.write(out, "png", new java.io.File(a[2]));
            System.out.println("wrote " + a[2] + "  dominant=" + Face.EMOTIONS[sn.dominant()] + " smile=" + sn.smile()
                + " mouth=" + sn.mouth() + " brow=" + sn.brow() + " yaw=" + sn.yaw() + " pitch=" + sn.pitch() + " roll=" + sn.roll()
                + " gaze=" + sn.gazeLabel() + String.format(" (%.2f,%.2f)", sn.gazeX(), sn.gazeY()));
        }
    }
}
