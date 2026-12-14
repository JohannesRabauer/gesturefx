package dev.gesturefx.tracking;

import static org.bytedeco.opencv.global.opencv_core.CV_8UC3;
import static org.bytedeco.opencv.global.opencv_dnn.blobFromImage;
import static org.bytedeco.opencv.global.opencv_dnn.readNetFromONNX;
import static org.bytedeco.opencv.global.opencv_imgproc.COLOR_BGR2RGB;
import static org.bytedeco.opencv.global.opencv_imgproc.cvtColor;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.bytedeco.javacpp.FloatPointer;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.MatVector;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_dnn.Net;

/**
 * Local COCO object detector (YOLOX-S: int8 ONNX on OpenCV DNN, or float32 on ONNX Runtime + DirectML when {@code gpu/} is set up), restricted to things you can hold in a hand:
 * bottles, cups, bats, umbrellas, phones, remotes ... Used to decide whether a grip is holding something.
 */
public final class ObjectDetector implements AutoCloseable {
    /** A detection in frame pixels. */
    public record Det(double x1, double y1, double x2, double y2, float score, int cls) {
        public double w() { return x2 - x1; }
        public double h() { return y2 - y1; }
        public double cx() { return (x1 + x2) / 2; }
        public double cy() { return (y1 + y2) / 2; }
        public String label() { return HELD.getOrDefault(cls, "OBJECT").toUpperCase(); }
    }

    /** COCO class id -> name, limited to hand-holdable, roughly cylindrical / elongated objects. */
    public static final Map<Integer, String> HELD = Map.ofEntries(
        Map.entry(25, "umbrella"), Map.entry(34, "baseball bat"), Map.entry(38, "tennis racket"),
        Map.entry(39, "bottle"), Map.entry(40, "wine glass"), Map.entry(41, "cup"), Map.entry(42, "fork"),
        Map.entry(43, "knife"), Map.entry(44, "spoon"), Map.entry(64, "mouse"), Map.entry(65, "remote"),
        Map.entry(67, "cell phone"), Map.entry(75, "vase"), Map.entry(76, "scissors"), Map.entry(79, "toothbrush"));

    private static final int SIZE = 640;
    private static final int ANCHORS = 8400;
    private static final float SCORE_THRESHOLD = Float.parseFloat(System.getProperty("gesturefx.objScore", "0.15"));

    private final Net net;       // CPU path: int8 model on OpenCV DNN
    private OrtYolo gpu;          // optional GPU path (float32 model, DirectML); null = use the CPU
    private final float[] raw = new float[3 * SIZE * SIZE];
    private final java.nio.FloatBuffer gpuOut = java.nio.FloatBuffer.allocate(ANCHORS * 85);
    private final float[] gx = new float[ANCHORS], gy = new float[ANCHORS], gs = new float[ANCHORS];

    public ObjectDetector(Path modelDir) {
        net = readNetFromONNX(modelDir.resolve("object_detection_yolox_2022nov_int8.onnx").toString());
        gpu = OrtYolo.tryCreate(modelDir, SIZE);
        int i = 0;
        for (int stride : new int[] {8, 16, 32}) {
            int n = SIZE / stride;
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++, i++) {
                    gx[i] = x;
                    gy[i] = y;
                    gs[i] = stride;
                }
            }
        }
    }

    public List<Det> detect(Mat bgr) {
        try (PointerScope scope = new PointerScope()) {
            double ratio = Math.min((double) SIZE / bgr.rows(), (double) SIZE / bgr.cols());
            int nw = (int) (bgr.cols() * ratio), nh = (int) (bgr.rows() * ratio);
            Mat resized = new Mat();
            resize(bgr, resized, new Size(nw, nh));
            Mat padded = new Mat(SIZE, SIZE, CV_8UC3, new Scalar(114, 114, 114, 0));
            resized.copyTo(new Mat(padded, new Rect(0, 0, nw, nh))); // letterbox: image at top-left, grey padding
            Mat rgb = new Mat();
            cvtColor(padded, rgb, COLOR_BGR2RGB);
            Mat blob = blobFromImage(rgb); // NCHW float32, raw 0..255 as the model expects
            float[] out = null;
            if (gpu != null) {
                try {
                    new FloatPointer(blob.data()).get(raw);
                    gpu.run(raw, gpuOut);
                    out = new float[ANCHORS * 85];
                    gpuOut.get(out);
                } catch (Throwable t) { // GPU hiccup (driver reset ...): fall back to the CPU for good
                    System.out.println("[gpu] disabled after an error: " + t.getMessage());
                    gpu.close();
                    gpu = null;
                    out = null;
                }
            }
            if (out == null) {
                net.setInput(blob);
                MatVector outs = new MatVector();
                net.forward(outs, net.getUnconnectedOutLayersNames());
                Mat o = outs.get(0);
                out = new float[(int) o.total() * o.channels()];
                new FloatPointer(o.data()).get(out);
            }
            if (out.length < ANCHORS * 85) return List.of();

            List<Det> cands = new ArrayList<>();
            for (int i = 0; i < ANCHORS; i++) {
                int b = i * 85;
                float obj = out[b + 4];
                if (obj < 0.1f) continue;
                float best = 0;
                int bestCls = -1;
                for (int cls : HELD.keySet()) {
                    float sc = obj * out[b + 5 + cls];
                    if (sc > best) { best = sc; bestCls = cls; }
                }
                if (best < SCORE_THRESHOLD) continue;
                double cx = (out[b] + gx[i]) * gs[i], cy = (out[b + 1] + gy[i]) * gs[i];
                double w = Math.exp(out[b + 2]) * gs[i], h = Math.exp(out[b + 3]) * gs[i];
                cands.add(new Det((cx - w / 2) / ratio, (cy - h / 2) / ratio, (cx + w / 2) / ratio, (cy + h / 2) / ratio, best, bestCls));
            }
            cands.sort(Comparator.comparingDouble((Det d) -> d.score()).reversed());
            List<Det> kept = new ArrayList<>();
            for (Det c : cands) {
                boolean dup = false;
                for (Det k : kept) {
                    if (iou(c, k) > 0.5) { dup = true; break; }
                }
                if (!dup) kept.add(c);
                if (kept.size() >= 8) break;
            }
            return kept;
        }
    }

    private static double iou(Det a, Det b) {
        double ix = Math.max(0, Math.min(a.x2(), b.x2()) - Math.max(a.x1(), b.x1()));
        double iy = Math.max(0, Math.min(a.y2(), b.y2()) - Math.max(a.y1(), b.y1()));
        double inter = ix * iy, ua = a.w() * a.h() + b.w() * b.h() - inter;
        return ua <= 0 ? 0 : inter / ua;
    }

    /** "DirectML GPU n" or "CPU", for the status line. */
    public String backend() { return gpu != null ? "GPU " + gpu.device() : "CPU"; }

    @Override
    public void close() {
        if (gpu != null) gpu.close();
        net.close();
    }
}
