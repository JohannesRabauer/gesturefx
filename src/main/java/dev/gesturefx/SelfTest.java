package dev.gesturefx;

import static org.bytedeco.opencv.global.opencv_imgcodecs.imread;
import static org.bytedeco.opencv.global.opencv_imgcodecs.imwrite;
import static org.bytedeco.opencv.global.opencv_imgproc.circle;
import static org.bytedeco.opencv.global.opencv_imgproc.line;

import dev.gesturefx.gesture.GestureRecognizer;
import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.FaceTracker;
import dev.gesturefx.tracking.Hand;
import dev.gesturefx.tracking.HandTracker;
import dev.gesturefx.tracking.MeshIdx;
import java.nio.file.Path;
import java.util.List;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;

/**
 * Headless check on still images: hands + gestures and face + mesh + emotion.
 * Usage: SelfTest modelDir image[@x,y,w,h]...   (annotated copies go to $gesturefx.out if set)
 */
public final class SelfTest {
    public static void main(String[] args) {
        GestureRecognizer rules = new GestureRecognizer();
        String outDir = System.getProperty("gesturefx.out");
        try (HandTracker hands = new HandTracker(Path.of(args[0]), 2);
             FaceTracker faces = new FaceTracker(Path.of(args[0]))) {
            for (int i = 1; i < args.length; i++) {
                String[] parts = args[i].split("@");
                Mat img = imread(parts[0]);
                if (parts.length > 1 && !img.empty()) {
                    String[] r = parts[1].split(",");
                    img = new Mat(img, new Rect(Integer.parseInt(r[0]), Integer.parseInt(r[1]),
                        Integer.parseInt(r[2]), Integer.parseInt(r[3]))).clone();
                }
                if (img.empty()) {
                    System.out.println(args[i] + ": cannot read");
                    continue;
                }
                long t0 = System.nanoTime();
                List<Hand> hs = hands.detect(img);
                double msHands = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime();
                Face f = faces.detect(img, true);
                double msFace = (System.nanoTime() - t0) / 1e6;
                System.out.printf("%s: %dx%d  hands=%d (%.0f ms)  face=%s (%.0f ms)%n", args[i], img.cols(), img.rows(),
                    hs.size(), msHands, f != null, msFace);
                for (Hand h : hs) System.out.printf("  hand %.2f %s%n", h.score, rules.classify(h));
                if (f != null) {
                    StringBuilder sb = new StringBuilder("  emotion:");
                    for (int e = 0; e < 7; e++) sb.append(String.format(" %s=%.2f", Face.EMOTIONS[e], f.emotion[e]));
                    System.out.println(sb);
                    System.out.printf("  mesh=%s (%.2f)  box=(%.0f,%.0f,%.0f,%.0f)%n", f.hasMesh, f.meshScore, f.bx, f.by, f.bw, f.bh);
                    if (f.hasMesh) {
                        System.out.printf("  EAR R=%.2f L=%.2f  mouthGap=%.2f io=%.0f  yawZ=%.1f%n",
                            f.dist(MeshIdx.EYE_R_TOP, MeshIdx.EYE_R_BOT) / f.dist(MeshIdx.EYE_R_OUT, MeshIdx.EYE_R_IN),
                            f.dist(MeshIdx.EYE_L_TOP, MeshIdx.EYE_L_BOT) / f.dist(MeshIdx.EYE_L_OUT, MeshIdx.EYE_L_IN),
                            f.dist(MeshIdx.LIP_TOP, MeshIdx.LIP_BOT) / f.dist(MeshIdx.EYE_R_OUT, MeshIdx.EYE_L_OUT),
                            f.dist(MeshIdx.EYE_R_OUT, MeshIdx.EYE_L_OUT), f.z[MeshIdx.CHEEK_L] - f.z[MeshIdx.CHEEK_R]);
                    }
                    if (outDir != null) draw(img, f, Path.of(outDir, "face_" + i + ".png").toString());
                }
            }
        }
    }

    private static void draw(Mat img, Face f, String path) {
        double sc = Math.max(1, Math.max(img.cols(), img.rows()) / 700.0);
        Scalar green = new Scalar(120, 255, 80, 0), cyan = new Scalar(255, 229, 0, 0), red = new Scalar(60, 60, 255, 0);
        if (f.hasMesh) {
            for (int i = 0; i < 468; i++) circle(img, new Point((int) f.x[i], (int) f.y[i]), (int) Math.max(1, sc), green, -1, 8, 0);
            for (int i = 468; i < 478; i++) circle(img, new Point((int) f.x[i], (int) f.y[i]), (int) (2 * sc), cyan, -1, 8, 0);
            for (int[] loop : new int[][] {MeshIdx.FACE_OVAL, MeshIdx.LIPS, MeshIdx.EYE_R, MeshIdx.EYE_L}) {
                for (int k = 0; k < loop.length; k++) {
                    int a = loop[k], b = loop[(k + 1) % loop.length];
                    line(img, new Point((int) f.x[a], (int) f.y[a]), new Point((int) f.x[b], (int) f.y[b]), red, (int) Math.max(1, sc), 8, 0);
                }
            }
        }
        imwrite(path, img);
    }
}
