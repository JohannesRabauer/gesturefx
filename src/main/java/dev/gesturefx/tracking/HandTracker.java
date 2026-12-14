package dev.gesturefx.tracking;

import static org.bytedeco.opencv.global.opencv_core.CV_32F;
import static org.bytedeco.opencv.global.opencv_core.CV_64F;
import static org.bytedeco.opencv.global.opencv_dnn.readNetFromONNX;
import static org.bytedeco.opencv.global.opencv_imgproc.COLOR_BGR2RGB;
import static org.bytedeco.opencv.global.opencv_imgproc.INTER_LINEAR;
import static org.bytedeco.opencv.global.opencv_imgproc.WARP_INVERSE_MAP;
import static org.bytedeco.opencv.global.opencv_imgproc.cvtColor;
import static org.bytedeco.opencv.global.opencv_imgproc.warpAffine;
import static org.bytedeco.opencv.global.opencv_core.BORDER_CONSTANT;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.javacpp.FloatPointer;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.MatVector;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_dnn.Net;

/**
 * Two-stage local hand tracker (MediaPipe models, ONNX, run by OpenCV DNN on the CPU):
 * 1. palm detector (192x192) finds palms and 7 palm keypoints,
 * 2. hand landmark model (224x224) on a rotated crop returns 21 landmarks.
 * Fully deterministic inference: no cloud, no generative AI.
 */
public final class HandTracker implements AutoCloseable {
    private static final int PALM_SIZE = 192;
    private static final int HAND_SIZE = 224;
    private static final int NUM_ANCHORS = 2016;
    private static final float PALM_SCORE_THRESHOLD = 0.5f;
    private static final float NMS_IOU = 0.3f;
    private static final float HAND_SCORE_THRESHOLD = Float.parseFloat(System.getProperty("gesturefx.handScore", "0.7"));
    private static final double ROI_SCALE = 2.6; // hand ROI size relative to palm box
    private static final double ROI_SHIFT = 0.5; // move ROI from palm towards the fingers
    /** A tracked hand survives while its landmark confidence stays above this (hysteresis: new hands need handScore). */
    private static final float HAND_KEEP_THRESHOLD = Float.parseFloat(System.getProperty("gesturefx.handKeep", "0.5"));
    /** Palm detector cadence while at least one hand is tracked but fewer than maxHands (frames). */
    private static final int PALM_INTERVAL = Integer.getInteger("gesturefx.palmInterval", 5);
    private static final double TRACK_ROI_SCALE = 2.0; // landmark-extent -> ROI size (MediaPipe uses 2.0)
    private static final double TRACK_ROI_SHIFT = 0.1; // towards the fingers, in ROI sizes
    private static final long STALE_NANOS = 500_000_000L; // drop tracks if detect() was not called for this long

    private final Net palmNet;
    private final Net handNet;
    private final float[] anchorX = new float[NUM_ANCHORS];
    private final float[] anchorY = new float[NUM_ANCHORS];
    private volatile int maxHands;
    private volatile boolean tracking = !"false".equalsIgnoreCase(System.getProperty("gesturefx.handTrack", "true"));
    private List<Hand> tracked = new ArrayList<>(); // hands of the previous frame (detect() is single-threaded)
    private int framesSincePalm = Integer.MAX_VALUE / 2;
    private long lastDetectNanos;
    private volatile long palmRuns, frames;

    /** Tracking mode on (default): palm detector only when needed. Off: palm detector on every frame (old behaviour). */
    public void setTracking(boolean on) { tracking = on; reset(); }

    /** Forget tracked hands; the next frame runs the palm detector. */
    public synchronized void reset() { tracked = new ArrayList<>(); framesSincePalm = Integer.MAX_VALUE / 2; }

    /** Fraction of frames so far in which the palm detector ran (diagnostics). */
    public double palmRunRatio() { return frames == 0 ? 0 : (double) palmRuns / frames; }

    /** How many hands to track (2 per person). */
    public void setMaxHands(int n) { maxHands = Math.max(1, n); }

    public HandTracker(Path modelDir, int maxHands) {
        this.maxHands = maxHands;
        palmNet = readNetFromONNX(modelDir.resolve("palm_detection_mediapipe_2023feb.onnx").toString());
        handNet = readNetFromONNX(modelDir.resolve("handpose_estimation_mediapipe_2023feb.onnx").toString());
        buildAnchors();
    }

    /** SSD anchors of the palm model: 24x24 grid x2 anchors, then 12x12 grid x6 anchors. */
    private void buildAnchors() {
        int i = 0;
        int[][] layers = {{24, 2}, {12, 6}};
        for (int[] layer : layers) {
            int g = layer[0];
            for (int gy = 0; gy < g; gy++) {
                for (int gx = 0; gx < g; gx++) {
                    for (int k = 0; k < layer[1]; k++, i++) {
                        anchorX[i] = (gx + 0.5f) / g;
                        anchorY[i] = (gy + 0.5f) / g;
                    }
                }
            }
        }
    }

    /** A palm candidate in frame pixel coordinates. */
    private record Palm(double x1, double y1, double x2, double y2, double[] kx, double[] ky, float score) {}

    /** @param bgr 8-bit 3-channel frame (already mirrored if you want a selfie view) */
    public synchronized List<Hand> detect(Mat bgr) {
        try (PointerScope scope = new PointerScope()) {
            int max = maxHands;
            long now = System.nanoTime();
            frames++;
            if (!tracking || now - lastDetectNanos > STALE_NANOS) tracked = new ArrayList<>();
            lastDetectNanos = now;

            // 1. follow last frame's hands: landmark net only, on an ROI derived from their previous landmarks
            List<Hand> hands = new ArrayList<>();
            boolean lost = false;
            for (Hand prev : tracked) {
                Hand h = hands.size() >= max ? null : trackHand(bgr, prev);
                if (h == null) { lost = true; continue; }
                boolean dup = false; // two tracks that converged on the same hand
                for (Hand o : hands) {
                    if (Math.hypot(o.centerX() - h.centerX(), o.centerY() - h.centerY()) < 0.5 * Math.max(o.size(), h.size())) { dup = true; break; }
                }
                if (dup) { lost = true; continue; }
                hands.add(h);
            }

            // 2. look for new hands: when tracking is off, a hand was lost, or every few frames while a slot is free
            framesSincePalm++;
            int every = hands.isEmpty() ? Math.min(2, PALM_INTERVAL) : PALM_INTERVAL;
            if (hands.size() < max && (!tracking || lost || framesSincePalm >= every)) {
                framesSincePalm = 0;
                palmRuns++;
                for (Palm p : detectPalms(bgr)) {
                    if (hands.size() >= max) break;
                    if (coversTracked(p, hands)) continue;
                    Hand h = landmarks(bgr, p);
                    if (h != null) hands.add(h);
                }
            }
            tracked = hands;
            return new ArrayList<>(hands);
        }
    }

    /** Is this palm the same hand as one we already follow? (palm-box centre near the hand's palm centre) */
    private static boolean coversTracked(Palm p, List<Hand> hands) {
        double pcx = (p.x1() + p.x2()) / 2, pcy = (p.y1() + p.y2()) / 2;
        double box = Math.max(p.x2() - p.x1(), p.y2() - p.y1());
        for (Hand h : hands) {
            if (Math.hypot(pcx - h.centerX(), pcy - h.centerY()) < 0.7 * Math.max(box, h.size())) return true;
        }
        return false;
    }

    /** Re-run the landmark net on an ROI built from the hand's previous landmarks; null when it is lost. */
    private Hand trackHand(Mat bgr, Hand prev) {
        double ux = prev.x[Hand.MIDDLE_MCP] - prev.x[Hand.WRIST], uy = prev.y[Hand.MIDDLE_MCP] - prev.y[Hand.WRIST];
        double len = Math.hypot(ux, uy);
        if (len < 4) return null;
        ux /= len;
        uy /= len;
        double rx = -uy, ry = ux;
        // extent of all landmarks in the hand's own (right, up) frame
        double minR = 1e18, maxR = -1e18, minU = 1e18, maxU = -1e18;
        for (int i = 0; i < 21; i++) {
            double r = prev.x[i] * rx + prev.y[i] * ry, u = prev.x[i] * ux + prev.y[i] * uy;
            minR = Math.min(minR, r); maxR = Math.max(maxR, r);
            minU = Math.min(minU, u); maxU = Math.max(maxU, u);
        }
        double size = Math.max(maxR - minR, maxU - minU) * TRACK_ROI_SCALE;
        double mr = (minR + maxR) / 2, mu = (minU + maxU) / 2 + TRACK_ROI_SHIFT * size;
        double cx = rx * mr + ux * mu, cy = ry * mr + uy * mu;
        if (size < 24 || size > 4.0 * Math.max(bgr.cols(), bgr.rows())) return null;
        return runLandmarks(bgr, cx, cy, size, ux, uy, HAND_KEEP_THRESHOLD, null);
    }

    // ---------------------------------------------------------------- stage 1

    private List<Palm> detectPalms(Mat bgr) {
        int w = bgr.cols(), h = bgr.rows();
        double s = (double) PALM_SIZE / Math.max(w, h);
        double ox = (PALM_SIZE - w * s) / 2, oy = (PALM_SIZE - h * s) / 2;

        Mat letterboxed = new Mat();
        warpAffine(bgr, letterboxed, affine(s, 0, ox, 0, s, oy), new Size(PALM_SIZE, PALM_SIZE));
        Mat blob = toNhwcBlob(letterboxed, PALM_SIZE);

        palmNet.setInput(blob);
        MatVector outs = new MatVector();
        palmNet.forward(outs, palmNet.getUnconnectedOutLayersNames());

        float[] boxes = null, scores = null;
        for (int i = 0; i < outs.size(); i++) {
            float[] data = floats(outs.get(i));
            if (data.length == NUM_ANCHORS * 18) boxes = data;
            else if (data.length == NUM_ANCHORS) scores = data;
        }
        if (Boolean.getBoolean("gesturefx.debug")) {
            StringBuilder sb = new StringBuilder("palm outputs:");
            for (int i = 0; i < outs.size(); i++) sb.append(' ').append(floats(outs.get(i)).length);
            float max = -1e9f;
            if (scores != null) for (float v : scores) max = Math.max(max, v);
            System.out.println(sb + "  blob dims=" + blob.dims() + " max raw score=" + max + " sigmoid=" + 1 / (1 + Math.exp(-max)));
        }
        if (boxes == null || scores == null) throw new IllegalStateException("unexpected palm model outputs");

        List<Palm> cands = new ArrayList<>();
        for (int i = 0; i < NUM_ANCHORS; i++) {
            float score = (float) (1.0 / (1.0 + Math.exp(-scores[i])));
            if (score < PALM_SCORE_THRESHOLD) continue;
            int o = i * 18;
            double cx = boxes[o] / PALM_SIZE + anchorX[i];
            double cy = boxes[o + 1] / PALM_SIZE + anchorY[i];
            double bw = boxes[o + 2] / PALM_SIZE, bh = boxes[o + 3] / PALM_SIZE;
            double[] kx = new double[7], ky = new double[7];
            for (int k = 0; k < 7; k++) {
                kx[k] = ((boxes[o + 4 + 2 * k] / PALM_SIZE + anchorX[i]) * PALM_SIZE - ox) / s;
                ky[k] = ((boxes[o + 5 + 2 * k] / PALM_SIZE + anchorY[i]) * PALM_SIZE - oy) / s;
            }
            cands.add(new Palm(
                ((cx - bw / 2) * PALM_SIZE - ox) / s, ((cy - bh / 2) * PALM_SIZE - oy) / s,
                ((cx + bw / 2) * PALM_SIZE - ox) / s, ((cy + bh / 2) * PALM_SIZE - oy) / s,
                kx, ky, score));
        }
        cands.sort(Comparator.comparingDouble((Palm p) -> p.score()).reversed());

        List<Palm> kept = new ArrayList<>();
        for (Palm c : cands) {
            boolean overlaps = false;
            for (Palm k : kept) {
                if (iou(c, k) > NMS_IOU) { overlaps = true; break; }
            }
            if (!overlaps) kept.add(c);
        }
        return kept;
    }

    private static double iou(Palm a, Palm b) {
        double ix = Math.max(0, Math.min(a.x2(), b.x2()) - Math.max(a.x1(), b.x1()));
        double iy = Math.max(0, Math.min(a.y2(), b.y2()) - Math.max(a.y1(), b.y1()));
        double inter = ix * iy;
        double ua = (a.x2() - a.x1()) * (a.y2() - a.y1()) + (b.x2() - b.x1()) * (b.y2() - b.y1()) - inter;
        return ua <= 0 ? 0 : inter / ua;
    }

    // ---------------------------------------------------------------- stage 2

    private Hand landmarks(Mat bgr, Palm palm) {
        // Palm keypoint 0 = wrist, 2 = middle finger base: their direction is the hand's "up".
        double ux = palm.kx()[2] - palm.kx()[0], uy = palm.ky()[2] - palm.ky()[0];
        double len = Math.hypot(ux, uy);
        if (len < 1e-6) return null;
        ux /= len;
        uy /= len;
        double boxSize = Math.max(palm.x2() - palm.x1(), palm.y2() - palm.y1());
        double cx = (palm.x1() + palm.x2()) / 2 + ux * ROI_SHIFT * boxSize;
        double cy = (palm.y1() + palm.y2()) / 2 + uy * ROI_SHIFT * boxSize;
        return runLandmarks(bgr, cx, cy, boxSize * ROI_SCALE, ux, uy, HAND_SCORE_THRESHOLD, palm);
    }

    /** Landmark net on a rotated square ROI (centre, side, "up" unit vector); null if confidence < threshold. */
    private Hand runLandmarks(Mat bgr, double cx, double cy, double size, double ux, double uy, float threshold, Palm palm) {
        double rx = -uy, ry = ux; // hand "right" in the image
        double k = size / HAND_SIZE;

        // crop pixel (x, y) -> frame pixel: P = c + right*(k*x - size/2) - up*(k*y - size/2)
        double a = rx * k, b = -ux * k, c = cx - size / 2 * (rx - ux);
        double d = ry * k, e = -uy * k, f = cy - size / 2 * (ry - uy);

        Mat crop = new Mat();
        warpAffine(bgr, crop, affine(a, b, c, d, e, f), new Size(HAND_SIZE, HAND_SIZE),
            INTER_LINEAR | WARP_INVERSE_MAP, BORDER_CONSTANT, new Scalar(0.0));
        handNet.setInput(toNhwcBlob(crop, HAND_SIZE));
        MatVector outs = new MatVector();
        handNet.forward(outs, handNet.getUnconnectedOutLayersNames());

        // output order of the exported model: landmarks(63), confidence(1), handedness(1), world(63)
        float[] lm = floats(outs.get(0));
        float conf = floats(outs.get(1))[0];
        if (Boolean.getBoolean("gesturefx.debug")) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < outs.size(); i++) sb.append(' ').append(floats(outs.get(i)).length);
            System.out.printf("hand outputs:%s conf=%.3f palmScore=%.2f box=(%.0f,%.0f,%.0f,%.0f) roi c=(%.0f,%.0f) size=%.0f up=(%.2f,%.2f)%n",
                sb, conf, palm == null ? -1f : palm.score(), palm == null ? 0 : palm.x1(), palm == null ? 0 : palm.y1(),
                palm == null ? 0 : palm.x2(), palm == null ? 0 : palm.y2(), cx, cy, size, ux, uy);
        }
        if (conf < threshold || lm.length < 63) return null;

        Hand hand = new Hand(conf);
        for (int i = 0; i < 21; i++) {
            double px = lm[3 * i], py = lm[3 * i + 1];
            hand.x[i] = a * px + b * py + c;
            hand.y[i] = d * px + e * py + f;
            hand.z[i] = lm[3 * i + 2] * k;
        }
        return hand;
    }

    // ---------------------------------------------------------------- helpers

    private static Mat affine(double a, double b, double c, double d, double e, double f) {
        Mat m = new Mat(2, 3, CV_64F);
        new DoublePointer(m.data()).put(a, b, c, d, e, f);
        return m;
    }

    /** BGR uint8 image -> (1, size, size, 3) float32 RGB in [0,1] (the models take NHWC). */
    private static Mat toNhwcBlob(Mat bgr, int size) {
        Mat rgb = new Mat();
        cvtColor(bgr, rgb, COLOR_BGR2RGB);
        Mat f32 = new Mat();
        rgb.convertTo(f32, CV_32F, 1.0 / 255.0, 0.0);
        return new Mat(new int[] {1, size, size, 3}, CV_32F, f32.data());
    }

    private static float[] floats(Mat m) {
        float[] out = new float[(int) m.total() * m.channels()];
        new FloatPointer(m.data()).get(out);
        return out;
    }

    @Override
    public void close() {
        palmNet.close();
        handNet.close();
    }
}
