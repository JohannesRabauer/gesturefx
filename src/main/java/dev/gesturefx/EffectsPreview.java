package dev.gesturefx;

import static org.bytedeco.opencv.global.opencv_imgcodecs.imread;

import dev.gesturefx.analysis.FaceAnalyzer;
import dev.gesturefx.analysis.Snapshot;
import dev.gesturefx.fx.EffectManager;
import dev.gesturefx.gesture.GestureRecognizer;
import dev.gesturefx.gesture.SaberTracker;
import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.FaceTracker;
import dev.gesturefx.tracking.Hand;
import dev.gesturefx.tracking.HandTracker;
import dev.gesturefx.tracking.ObjectDetector;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import org.bytedeco.opencv.opencv_core.Mat;

/** Renders lightsaber / laser-eyes on a still photo. Usage: EffectsPreview modelDir image out.png [laser] */
public final class EffectsPreview {
    public static void main(String[] a) throws Exception {
        boolean laser = a.length > 3 && a[3].equals("laser");
        Mat m = imread(a[1]);
        BufferedImage img = new BufferedImage(m.cols(), m.rows(), BufferedImage.TYPE_3BYTE_BGR);
        m.data().get(((DataBufferByte) img.getRaster().getDataBuffer()).getData());
        Path models = Path.of(a[0]);
        EffectManager fx = new EffectManager();
        GestureRecognizer rules = new GestureRecognizer();
        try (HandTracker ht = new HandTracker(models, 2); FaceTracker ft = new FaceTracker(models);
             ObjectDetector od = new ObjectDetector(models)) {
            List<Hand> hands = ht.detect(m);
            Face face = ft.detect(m, true);
            long t0 = System.nanoTime();
            List<ObjectDetector.Det> dets = od.detect(m);
            System.out.printf("hands=%d face=%s objects=%d (%.0f ms)%n", hands.size(), face != null, dets.size(), (System.nanoTime() - t0) / 1e6);
            for (Hand h : hands) System.out.printf("  hand gesture=%s size=%.0f%n", rules.classify(h), h.size());
            for (ObjectDetector.Det d : dets) System.out.printf("  object %s %.2f box=(%.0f,%.0f,%.0f,%.0f)%n", d.label(), d.score(), d.x1(), d.y1(), d.x2(), d.y2());

            SaberTracker st = new SaberTracker();
            FaceAnalyzer an = new FaceAnalyzer();
            SaberTracker.State state = null;
            double t = 0;
            for (int i = 0; i < 40; i++) {
                t += 0.033;
                state = st.update(hands, dets, 0.033);
                an.update(face, 0.033, t);
                fx.updateSaber(state, 0.033);
                fx.updateLaser(laser, face, new boolean[] {an.rightEyeOpen() || true, an.leftEyeOpen() || true}, 0.85 * img.getWidth(), 0.6 * img.getHeight(), 0.033, img.getWidth(), img.getHeight());
                fx.update(0.033, img.getWidth(), img.getHeight(), dev.gesturefx.gesture.Gesture.NONE, null, false, 0);
            }
            System.out.println("saber status=" + st.status() + " active=" + state.active() + " dir=(" + state.dx() + "," + state.dy() + ") laser=" + fx.laserOn());
            Snapshot sn = an.snapshot(t);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            App.drawFace(g, face, sn, false, t, true);
            App.drawHands(g, hands);
            App.drawObjects(g, dets, state.active());
            fx.render(g);
            g.dispose();
            ImageIO.write(img, "png", new java.io.File(a[2]));
        }
    }
}
