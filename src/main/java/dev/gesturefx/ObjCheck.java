package dev.gesturefx;

import static org.bytedeco.opencv.global.opencv_imgcodecs.imread;

import dev.gesturefx.tracking.ObjectDetector;
import java.nio.file.Path;
import java.util.List;
import org.bytedeco.opencv.opencv_core.Mat;

/** Dev tool: object detector on a still photo, timing + detections. Compare -Dgesturefx.gpu=false with the default. */
public final class ObjCheck {
    public static void main(String[] a) {
        Mat m = imread(a[1]);
        try (ObjectDetector od = new ObjectDetector(Path.of(a[0]))) {
            System.out.println("backend: " + od.backend());
            List<ObjectDetector.Det> d = od.detect(m);
            long t0 = System.nanoTime();
            int n = 10;
            for (int i = 0; i < n; i++) d = od.detect(m);
            System.out.printf("avg %.1f ms, %d detections%n", (System.nanoTime() - t0) / 1e6 / n, d.size());
            for (ObjectDetector.Det x : d) System.out.printf("  %-12s %.2f (%.0f,%.0f,%.0f,%.0f)%n", x.label(), x.score(), x.x1(), x.y1(), x.x2(), x.y2());
        }
    }
}
