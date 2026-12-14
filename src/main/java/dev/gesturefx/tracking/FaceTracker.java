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

    private final FaceDetectorYN yunet;
    private final Net meshNet;
    private final Net ferNet;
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
        try (PointerScope scope = new PointerScope()) {
            List<Face> faces = detectBoxes(bgr, Math.max(1, maxFaces));
            for (Face f : faces) {
                java.util.Arrays.fill(f.emotion, 1f / 7);
                Face near = nearest(f);
                if (near != null) System.arraycopy(near.emotion, 0, f.emotion, 0, 7);
                runMesh(bgr, f);
                if (withEmotion) runEmotion(bgr, f);
            }
            prev = faces;
            return faces;
        }
    }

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

    private void runMesh(Mat bgr, Face f) {
        double roll = Math.atan2(f.ky[1] - f.ky[0], f.kx[1] - f.kx[0]);
        double rx = Math.cos(roll), ry = Math.sin(roll);   // crop "right" in frame coords
        double dx = -ry, dy = rx;                           // crop "down"
        double size = Math.max(f.bw, f.bh) * ROI_SCALE;
        double cx = f.bx + f.bw / 2 - dx * ROI_SHIFT * size;
        double cy = f.by + f.bh / 2 - dy * ROI_SHIFT * size;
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
        if (lm == null) return; // the exported presence output is not a usable gate; YuNet already vetted the face
        f.meshScore = presence;
        for (int i = 0; i < 478; i++) {
            double px = lm[3 * i], py = lm[3 * i + 1];
            f.x[i] = a * px + b * py + c;
            f.y[i] = d * px + e * py + g;
            f.z[i] = lm[3 * i + 2] * k;
        }
        f.hasMesh = true;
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
