package dev.gesturefx;

import static org.bytedeco.opencv.global.opencv_imgcodecs.imread;

import dev.gesturefx.tracking.Hand;
import dev.gesturefx.tracking.HandTracker;
import java.nio.file.Path;
import java.util.List;
import org.bytedeco.opencv.opencv_core.Mat;

/**
 * Compares hand tracking mode with the palm-detector-every-frame path on a still image.
 * Usage: TrackBench modelDir image|cam:N [frames]
 */
public final class TrackBench {
    public static void main(String[] a) {
        Mat img = new Mat();
        if (a[1].startsWith("cam:")) { // grab a mirrored frame from the camera after a short warm-up
            try (org.bytedeco.opencv.opencv_videoio.VideoCapture cap = new org.bytedeco.opencv.opencv_videoio.VideoCapture(
                    Integer.parseInt(a[1].substring(4)), org.bytedeco.opencv.global.opencv_videoio.CAP_DSHOW)) {
                for (int i = 0; i < 30; i++) cap.read(img);
                org.bytedeco.opencv.global.opencv_core.flip(img, img, 1);
            }
            if (System.getProperty("gesturefx.dump") != null) org.bytedeco.opencv.global.opencv_imgcodecs.imwrite(System.getProperty("gesturefx.dump"), img);
        } else img = imread(a[1]);
        int n = a.length > 2 ? Integer.parseInt(a[2]) : 30;
        try (HandTracker full = new HandTracker(Path.of(a[0]), 2); HandTracker trk = new HandTracker(Path.of(a[0]), 2)) {
            full.setTracking(false);
            full.detect(img);
            trk.detect(img); // warm-up (also seeds the tracker)
            trk.reset();
            List<Hand> ref = full.detect(img);
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) full.detect(img);
            double msFull = (System.nanoTime() - t0) / 1e6 / n;
            List<Hand> first = trk.detect(img);
            t0 = System.nanoTime();
            List<Hand> last = null;
            for (int i = 0; i < n; i++) last = trk.detect(img);
            double msTrk = (System.nanoTime() - t0) / 1e6 / n;
            System.out.printf("hands: palm-every-frame=%d, tracking first=%d, tracking after %d frames=%d%n",
                ref.size(), first.size(), n, last.size());
            System.out.printf("ms/frame: palm-every-frame %.1f   tracking %.1f   (palm ran in %.0f%% of frames)%n",
                msFull, msTrk, trk.palmRunRatio() * 100);
            for (Hand r : ref) {
                double best = 1e9;
                for (Hand h : last) {
                    double d = 0;
                    for (int i = 0; i < 21; i++) d = Math.max(d, Math.hypot(h.x[i] - r.x[i], h.y[i] - r.y[i]));
                    best = Math.min(best, d);
                }
                System.out.printf("  max landmark deviation tracking vs palm path: %.1f px (hand size %.0f px, conf %.2f)%n", best, r.size(), r.score);
            }
        }
    }
}
