package dev.gesturefx.tracking;

import static org.bytedeco.opencv.global.opencv_core.BORDER_CONSTANT;
import static org.bytedeco.opencv.global.opencv_core.CV_32F;
import static org.bytedeco.opencv.global.opencv_core.CV_64F;
import static org.bytedeco.opencv.global.opencv_dnn.blobFromImage;
import static org.bytedeco.opencv.global.opencv_dnn.readNetFromONNX;
import static org.bytedeco.opencv.global.opencv_imgproc.COLOR_BGR2RGB;
import static org.bytedeco.opencv.global.opencv_imgproc.INTER_LINEAR;
import static org.bytedeco.opencv.global.opencv_imgproc.WARP_INVERSE_MAP;
import static org.bytedeco.opencv.global.opencv_imgproc.cvtColor;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;
import static org.bytedeco.opencv.global.opencv_imgproc.warpAffine;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.javacpp.FloatPointer;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.MatVector;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_dnn.Net;
import org.bytedeco.opencv.opencv_objdetect.FaceDetectorYN;

/**
 * Local face pipeline (all ONNX, OpenCV DNN, CPU):
 * YuNet finds the face + 5 keypoints -> MediaPipe face mesh (478 landmarks incl. irises) on a rotated crop
 * -> MobileFaceNet expression classifier (7 emotions) on a 112x112 aligned crop.
 */
public final class FaceTracker implements AutoCloseable {
    private static final int DET_WIDTH = 640;
    private static final int MESH = 256;
    private static final int FER = 112;
    private static final double ROI_SCALE = Double.parseDouble(System.getProperty("gesturefx.roiScale", "1.75"));
    private static final double ROI_SHIFT = Double.parseDouble(System.getProperty("gesturefx.roiShift", "0.04"));
    private static final double[][] STD = {
        {38.2946, 51.6963}, {73.5318, 51.5014}, {56.0252, 71.7366}, {41.5493, 92.3655}, {70.7299, 92.2041}};

    /** Mesh tracking (MediaPipe style): follow faces with the mesh net alone, run YuNet only now and then. */
    private static final boolean TRACK = !"false".equalsIgnoreCase(System.getProperty("gesturefx.faceTrack", "true"));
    private static final int DETECT_EVERY = Math.max(1, Integer.getInteger("gesturefx.faceDetectEvery", 5));
    /** Non-primary faces refresh their emotion about every EMO_OTHERS-th emotion pass (= every 2*EMO_OTHERS-th frame). */
    private static final int EMO_OTHERS = Math.max(1, Integer.getInteger("gesturefx.faceEmotionOthers", 3));
    private static final double TRACK_SCALE = Double.parseDouble(System.getProperty("gesturefx.trackScale", "1.5"));

    private final FaceDetectorYN yunet;
    private final Net meshNet;
    private final Net ferNet;
    private static final boolean DBG = Boolean.getBoolean("gesturefx.faceTrackDebug");
    private int sinceDetect, lastMax, emoTick;
    private List<Face> prev = List.of(); // last frame's faces: a face that skips the emotion net inherits its neighbour's result

    public FaceTracker(Path modelDir) {
        yunet = FaceDetectorYN.create(modelDir.resolve("face_detection_yunet_2023mar.onnx").toString(), "",
            new Size(DET_WIDTH, 360), 0.7f, 0.3f, 50, 0, 0);
        meshNet = readNetFromONNX(modelDir.resolve("face_landmarks.onnx").toString());
        ferNet = readNetFromONNX(modelDir.resolve("facial_expression_recognition_mobilefacenet_2022july.onnx").toString());
    }

    /** @return the most prominent face, or null. {@code withEmotion=false} reuses the previous emotion result. */
    public Face detect(Mat bgr, boolean withEmotion) {
        List<Face> all = detectAll(bgr, withEmotion, 1);
        return all.isEmpty() ? null : all.get(0);
    }

    /**
     * @param maxFaces how many people to look for (the largest faces win); telling the tracker the real number of people
     *                 keeps small false detections (posters, reflections) out
     * @return faces, largest first; each with mesh and emotion
     */
    public List<Face> detectAll(Mat bgr, boolean withEmotion, int maxFaces) {
        maxFaces = Math.max(1, maxFaces);
        try (PointerScope scope = new PointerScope()) {
            if (withEmotion) emoTick++;
            List<Face> faces = new ArrayList<>(); // tracked this frame (mesh from the previous mesh)
            boolean detect = true;
            if (TRACK && !prev.isEmpty() && maxFaces == lastMax) {
                boolean lost = false;
                for (Face p : prev) {
                    Face f = p.hasMesh && p.trackOk ? track(bgr, p) : null;
                    if (f == null) lost = true; else faces.add(f);
                }
                detect = lost || ++sinceDetect >= DETECT_EVERY;
                if (DBG && lost) System.out.println("[track] lost; tracked=" + faces.size() + "/" + prev.size());
            }
            lastMax = maxFaces;
            if (detect) {
                sinceDetect = 0;
                faces = mergeDetections(faces, detectBoxes(bgr, maxFaces), maxFaces);
                for (Face f : faces) {
                    if (f.hasMesh) continue; // tracked already
                    Face near = nearest(f);
                    if (near != null) System.arraycopy(near.emotion, 0, f.emotion, 0, 7);
                    else { java.util.Arrays.fill(f.emotion, 1f / 7); f.needEmotion = true; }
                    f.trackOk = runMesh(bgr, f) && plausible(f, bgr.cols(), bgr.rows());
                }
            }
            for (int i = 0; i < faces.size(); i++) {
                Face f = faces.get(i);
                boolean due = i == 0 || (emoTick + i) % EMO_OTHERS == 0; // primary: every pass; others: staggered, rarely
                if ((withEmotion && due) || f.needEmotion) { runEmotion(bgr, f); f.needEmotion = false; }
            }
            prev = faces;
            return faces;
        }
    }

    /** Tracked faces + fresh detections: unmatched detections are new faces, tracked faces YuNet no longer sees get a strike. */
    private List<Face> mergeDetections(List<Face> tracked, List<Face> dets, int maxFaces) {
        List<Face> all = new ArrayList<>();
        boolean[] used = new boolean[dets.size()];
        for (Face t : tracked) {
            int bi = -1;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < dets.size(); i++) {
                Face d = dets.get(i);
                double dist = Math.hypot(d.bx + d.bw / 2 - t.bx - t.bw / 2, d.by + d.bh / 2 - t.by - t.bh / 2);
                if (!used[i] && dist < 0.5 * Math.max(t.bw, d.bw) && dist < bd) { bd = dist; bi = i; }
            }
            if (bi >= 0) { used[bi] = true; t.strikes = 0; } else t.strikes++;
            if (t.strikes < 2) all.add(t);
        }
        for (int i = 0; i < dets.size(); i++) if (!used[i]) all.add(dets.get(i));
        all.sort((a, b) -> Double.compare(b.bw * b.bh, a.bw * a.bh));
        return all.size() > maxFaces ? new ArrayList<>(all.subList(0, maxFaces)) : all;
    }

    // ------------------------------------------------------------ mesh tracking

    /** Runs the mesh net on a crop derived from last frame's mesh; null when the result is not a plausible face. */
    private Face track(Mat bgr, Face p) {
        double ux = p.x[263] - p.x[33], uy = p.y[263] - p.y[33];
        double ul = Math.hypot(ux, uy);
        if (ul < 4) return null;
        ux /= ul; uy /= ul;
        double vx = -uy, vy = ux;
        double u0 = Double.MAX_VALUE, u1 = -Double.MAX_VALUE, v0 = Double.MAX_VALUE, v1 = -Double.MAX_VALUE;
        for (int i = 0; i < 468; i++) {
            double pu = p.x[i] * ux + p.y[i] * uy, pv = p.x[i] * vx + p.y[i] * vy;
            u0 = Math.min(u0, pu); u1 = Math.max(u1, pu); v0 = Math.min(v0, pv); v1 = Math.max(v1, pv);
        }
        double cu = (u0 + u1) / 2, cv = (v0 + v1) / 2;
        double size = Math.max(u1 - u0, v1 - v0) * TRACK_SCALE;
        Face f = new Face();
        System.arraycopy(p.emotion, 0, f.emotion, 0, 7);
        f.detScore = p.detScore;
        if (!meshRoi(bgr, cu * ux + cv * vx, cu * uy + cv * vy, size, ux, uy, f)) return null;
        deriveBox(f);
        if (!plausible(f, bgr.cols(), bgr.rows())) return null;
        double ratio = Math.max(f.bw, f.bh) / Math.max(p.bw, p.bh);
        if (ratio < 0.5 || ratio > 2.0) return null; // runaway growth / collapse
        f.trackOk = true;
        return f;
    }

    /** Box and the 5 YuNet-style keypoints (R eye, L eye, nose, mouth R, mouth L) from the mesh. */
    private static void deriveBox(Face f) {
        double x0 = 1e9, x1 = -1e9, y0 = 1e9, y1 = -1e9;
        for (int i = 0; i < 468; i++) {
            x0 = Math.min(x0, f.x[i]); x1 = Math.max(x1, f.x[i]);
            y0 = Math.min(y0, f.y[i]); y1 = Math.max(y1, f.y[i]);
        }
        f.bx = x0; f.by = y0; f.bw = x1 - x0; f.bh = y1 - y0;
        int[][] k = {{33, 133}, {362, 263}, {1, 1}, {61, 61}, {291, 291}};
        for (int i = 0; i < 5; i++) {
            f.kx[i] = (f.x[k[i][0]] + f.x[k[i][1]]) / 2;
            f.ky[i] = (f.y[k[i][0]] + f.y[k[i][1]]) / 2;
        }
    }

    /** Cheap geometry check (the mesh net's presence output is useless): upright-ish face layout, sane proportions, mostly in frame. */
    private static boolean plausible(Face f, int w, int h) {
        int inside = 0;
        for (int i = 0; i < 478; i++) {
            if (!Double.isFinite(f.x[i]) || !Double.isFinite(f.y[i])) return false;
            if (f.x[i] >= 0 && f.x[i] < w && f.y[i] >= 0 && f.y[i] < h) inside++;
        }
        if (inside < 0.6 * 478) return fail("inside");
        double ex = f.x[263] - f.x[33], ey = f.y[263] - f.y[33];
        double ed = Math.hypot(ex, ey);
        if (ed < 4) return fail("ed");
        double ux = ex / ed, uy = ey / ed, vx = -uy, vy = ux;
        double mx = (f.x[33] + f.x[263]) / 2, my = (f.y[33] + f.y[263]) / 2;
        double nose = (f.x[1] - mx) * vx + (f.y[1] - my) * vy;
        double mouth = (f.x[13] - mx) * vx + (f.y[13] - my) * vy;
        double chin = (f.x[152] - mx) * vx + (f.y[152] - my) * vy;
        double brow = (f.x[10] - mx) * vx + (f.y[10] - my) * vy;
        double noseU = (f.x[1] - f.x[33]) * ux + (f.y[1] - f.y[33]) * uy;
        if (!(brow < 0 && 0 < nose && nose < mouth && mouth < chin)) return fail("order b" + (int) brow + " n" + (int) nose + " m" + (int) mouth + " c" + (int) chin);
        if (noseU < -0.1 * ed || noseU > 1.1 * ed) return fail("noseU");
        double ratio = ed / Math.max(1e-6, chin - brow); // eye distance vs face height
        return ratio > 0.3 && ratio < 1.2 || fail("ratio " + ratio);
    }
    private static boolean fail(String r) { if (DBG) System.out.println("[plausible] " + r); return false; }

    private Face nearest(Face f) {
        Face best = null;
        double bd = Double.MAX_VALUE;
        for (Face p : prev) {
            double d = Math.hypot(p.bx + p.bw / 2 - f.bx - f.bw / 2, p.by + p.bh / 2 - f.by - f.bh / 2);
            if (d < bd && d < Math.max(f.bw, p.bw)) { bd = d; best = p; }
        }
        return best;
    }

    // ------------------------------------------------------------ YuNet

    private List<Face> detectBoxes(Mat bgr, int maxFaces) {
        double s = Math.min(1.0, (double) DET_WIDTH / bgr.cols());
        Mat small = new Mat();
        resize(bgr, small, new Size((int) Math.round(bgr.cols() * s), (int) Math.round(bgr.rows() * s)));
        yunet.setInputSize(new Size(small.cols(), small.rows()));
        Mat faces = new Mat();
        yunet.detect(small, faces);
        List<Face> out = new ArrayList<>();
        if (faces.empty() || faces.rows() == 0) return out;
        float[] d = floats(faces);
        for (int i = 0; i < faces.rows(); i++) {
            int o = i * 15;
            Face f = new Face();
            f.bx = d[o] / s;
            f.by = d[o + 1] / s;
            f.bw = d[o + 2] / s;
            f.bh = d[o + 3] / s;
            for (int k = 0; k < 5; k++) {
                f.kx[k] = d[o + 4 + 2 * k] / s;
                f.ky[k] = d[o + 5 + 2 * k] / s;
            }
            f.detScore = d[o + 14];
            out.add(f);
        }
        out.sort((a, b) -> Double.compare(b.bw * b.bh, a.bw * a.bh));
        return out.size() > maxFaces ? new ArrayList<>(out.subList(0, maxFaces)) : out;
    }

    // ------------------------------------------------------------ face mesh

    private boolean runMesh(Mat bgr, Face f) {
        double roll = Math.atan2(f.ky[1] - f.ky[0], f.kx[1] - f.kx[0]);
        double rx = Math.cos(roll), ry = Math.sin(roll);   // crop "right" in frame coords
        double dx = -ry, dy = rx;                           // crop "down"
        double size = Math.max(f.bw, f.bh) * ROI_SCALE;
        double cx = f.bx + f.bw / 2 - dx * ROI_SHIFT * size;
        double cy = f.by + f.bh / 2 - dy * ROI_SHIFT * size;
        return meshRoi(bgr, cx, cy, size, rx, ry, f);
    }

    /** Mesh net on a size x size square centred at (cx,cy) whose "right" axis is (rx,ry); fills f's landmarks. */
    private boolean meshRoi(Mat bgr, double cx, double cy, double size, double rx, double ry, Face f) {
        double dx = -ry, dy = rx;
        double k = size / MESH;
        double a = rx * k, b = dx * k, c = cx - size / 2 * (rx + dx);
        double d = ry * k, e = dy * k, g = cy - size / 2 * (ry + dy);

        Mat crop = new Mat();
        warpAffine(bgr, crop, affine(a, b, c, d, e, g), new Size(MESH, MESH),
            INTER_LINEAR | WARP_INVERSE_MAP, BORDER_CONSTANT, new Scalar(0.0));
        meshNet.setInput(nhwc(crop, MESH));
        MatVector outs = new MatVector();
        meshNet.forward(outs, meshNet.getUnconnectedOutLayersNames());

        float[] lm = null;
        float presence = 1f;
        for (int i = 0; i < outs.size(); i++) {
            float[] v = floats(outs.get(i));
            if (v.length >= 1434) lm = v;
            else if (v.length == 1) presence = (float) (1 / (1 + Math.exp(-v[0])));
        }
        if (lm == null) return false; // the exported presence output is not a usable gate; see plausible()
        f.meshScore = presence;
        for (int i = 0; i < 478; i++) {
            double px = lm[3 * i], py = lm[3 * i + 1];
            f.x[i] = a * px + b * py + c;
            f.y[i] = d * px + e * py + g;
            f.z[i] = lm[3 * i + 2] * k;
        }
        f.hasMesh = true;
        return true;
    }

    // ------------------------------------------------------------ emotion

    private void runEmotion(Mat bgr, Face f) {
        // similarity transform: detected 5 keypoints -> canonical 112x112 positions
        double scx = 0, scy = 0, dcx = 0, dcy = 0;
        for (int i = 0; i < 5; i++) { scx += f.kx[i]; scy += f.ky[i]; dcx += STD[i][0]; dcy += STD[i][1]; }
        scx /= 5; scy /= 5; dcx /= 5; dcy /= 5;
        double num1 = 0, num2 = 0, den = 0;
        for (int i = 0; i < 5; i++) {
            double sx = f.kx[i] - scx, sy = f.ky[i] - scy, tx = STD[i][0] - dcx, ty = STD[i][1] - dcy;
            num1 += sx * tx + sy * ty;
            num2 += sx * ty - sy * tx;
            den += sx * sx + sy * sy;
        }
        if (den < 1e-6) return;
        double a = num1 / den, b = num2 / den;
        double tx = dcx - (a * scx - b * scy), ty = dcy - (b * scx + a * scy);

        Mat face = new Mat();
        warpAffine(bgr, face, affine(a, -b, tx, b, a, ty), new Size(FER, FER));
        Mat rgb = new Mat();
        cvtColor(face, rgb, COLOR_BGR2RGB);
        Mat f32 = new Mat();
        rgb.convertTo(f32, CV_32F, 2.0 / 255.0, -1.0); // (x/255 - 0.5) / 0.5
        ferNet.setInput(blobFromImage(f32));
        MatVector outs = new MatVector();
        ferNet.forward(outs, ferNet.getUnconnectedOutLayersNames());
        float[] logits = floats(outs.get(0));
        if (logits.length < 7) return;
        float max = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < 7; i++) max = Math.max(max, logits[i]);
        float sum = 0;
        for (int i = 0; i < 7; i++) { f.emotion[i] = (float) Math.exp(logits[i] - max); sum += f.emotion[i]; }
        for (int i = 0; i < 7; i++) f.emotion[i] /= sum;
    }

    // ------------------------------------------------------------ helpers

    private static Mat affine(double a, double b, double c, double d, double e, double f) {
        Mat m = new Mat(2, 3, CV_64F);
        new DoublePointer(m.data()).put(a, b, c, d, e, f);
        return m;
    }

    private static Mat nhwc(Mat bgr, int size) {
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
        meshNet.close();
        ferNet.close();
        yunet.close();
    }
}
