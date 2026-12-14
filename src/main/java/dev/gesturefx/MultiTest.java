package dev.gesturefx;

import static org.bytedeco.opencv.global.opencv_core.CV_8UC3;
import static org.bytedeco.opencv.global.opencv_core.flip;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;
import static org.bytedeco.opencv.global.opencv_videoio.CAP_DSHOW;

import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.Hand;
import dev.gesturefx.tracking.FaceTracker;
import dev.gesturefx.tracking.HandTracker;
import java.nio.file.Path;
import java.util.List;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_videoio.VideoCapture;

/**
 * Multi-person check without a crowd: grabs one camera frame (or loads an image path), tiles it side by side
 * 1, 2 and 3 times into a 1280x720 frame and reports how many faces / hands are found and how long it takes.
 * Usage: MultiTest [modelDir] [camera]
 */
public final class MultiTest {
    public static void main(String[] a) {
        Path models = Path.of(a.length > 0 ? a[0] : "models");
        int cam = a.length > 1 ? Integer.parseInt(a[1]) : 0;
        Mat frame = new Mat();
        try (VideoCapture cap = new VideoCapture(cam, CAP_DSHOW)) {
            if (!cap.isOpened()) { System.out.println("camera not available"); return; }
            System.out.println("waiting up to 40 s for a frame with a face - please look at the camera");
            try (FaceTracker probe = new FaceTracker(models)) {
                long end = System.currentTimeMillis() + 40_000;
                while (System.currentTimeMillis() < end) {
                    cap.read(frame);
                    if (!frame.empty() && !probe.detectAll(frame, false, 1).isEmpty()) break;
                }
            }
            flip(frame, frame, 1);
            if (System.getProperty("gesturefx.dump") != null) org.bytedeco.opencv.global.opencv_imgcodecs.imwrite(System.getProperty("gesturefx.dump"), frame);
        }
        try (FaceTracker ft = new FaceTracker(models); HandTracker ht = new HandTracker(models, 6)) {
            int W = 1280, H = 720;
            for (int n = 1; n <= 3; n++) {
                Mat canvas = new Mat(H, W, CV_8UC3, new Scalar(30, 30, 30, 0));
                double sc = Math.min((double) (W / n) / frame.cols(), (double) H / frame.rows());
                int tw = (int) (frame.cols() * sc), th = (int) (frame.rows() * sc);
                Mat tile = new Mat();
                resize(frame, tile, new Size(tw, th));
                for (int i = 0; i < n; i++) {
                    Mat roi = canvas.apply(new Rect(i * (W / n) + (W / n - tw) / 2, (H - th) / 2, tw, th));
                    tile.copyTo(roi);
                }
                ft.detectAll(canvas, true, n); // warm-up
                long t0 = System.nanoTime();
                List<Face> faces = null;
                List<Hand> hands = null;
                for (int k = 0; k < 5; k++) faces = ft.detectAll(canvas, true, n);
                long t1 = System.nanoTime();
                for (int k = 0; k < 5; k++) hands = ht.detect(canvas);
                long t2 = System.nanoTime();
                int mesh = 0;
                for (Face f : faces) if (f.hasMesh) mesh++;
                System.out.printf("%d tile(s): faces=%d (mesh %d)  face %.0f ms  hands=%d  hand %.0f ms%n",
                    n, faces.size(), mesh, (t1 - t0) / 5e6, hands.size(), (t2 - t1) / 5e6);
            }
            Mat canvas = frame;
            System.out.printf("cap test: ask for 1 face on a single frame -> %d%n", ft.detectAll(canvas, false, 1).size());
        }
    }
}
