package dev.gesturefx.tracking;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Optional GPU path for the object detector: the float32 YOLOX-S model on ONNX Runtime with DirectML (any DirectX 12 GPU).
 * Needs the files fetched by {@code tools/setup-gpu.ps1} in {@code gpu/}; {@link #tryCreate} returns null when they are
 * missing or anything fails, and the caller then keeps using OpenCV on the CPU. Kept in its own class so the ONNX Runtime
 * classes are only loaded when this path is actually used.
 */
final class OrtYolo implements AutoCloseable {
    private final OrtEnvironment env;
    private final OrtSession session;
    private final String input;
    private final int device;
    private final int n;

    private OrtYolo(OrtEnvironment env, OrtSession session, String input, int device, int n) {
        this.env = env;
        this.session = session;
        this.input = input;
        this.device = device;
        this.n = n;
    }

    int device() { return device; }

    static OrtYolo tryCreate(Path modelDir, int size) {
        if ("false".equalsIgnoreCase(System.getProperty("gesturefx.gpu", "auto"))) return null;
        try {
            Path gpu = modelDir.toAbsolutePath().resolveSibling("gpu");
            Path model = gpu.resolve("yolox_fp32.onnx");
            Path natives = gpu.resolve("native");
            if (!Files.exists(model) || !Files.exists(natives.resolve("DirectML.dll")) || !Files.exists(natives.resolve("onnxruntime.dll"))) return null;
            System.setProperty("onnxruntime.native.path", natives.toString());
            OrtEnvironment env = OrtEnvironment.getEnvironment();
            int forced = Integer.getInteger("gesturefx.gpuDevice", -1);
            OrtYolo best = null;
            double bestMs = Double.MAX_VALUE;
            for (int dev = forced >= 0 ? forced : 0; dev < (forced >= 0 ? forced + 1 : 4); dev++) {
                OrtYolo cand = null;
                try {
                    OrtSession.SessionOptions so = new OrtSession.SessionOptions();
                    so.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL); // required by the DirectML provider
                    so.setMemoryPatternOptimization(false);
                    so.addDirectML(dev);
                    OrtSession s = env.createSession(model.toString(), so);
                    cand = new OrtYolo(env, s, s.getInputNames().iterator().next(), dev, size);
                    float[] zeros = new float[3 * size * size];
                    FloatBuffer out = FloatBuffer.allocate(8400 * 85);
                    for (int i = 0; i < 2; i++) cand.run(zeros, out);
                    long t0 = System.nanoTime();
                    for (int i = 0; i < 3; i++) cand.run(zeros, out);
                    double ms = (System.nanoTime() - t0) / 3e6;
                    if (ms < bestMs) {
                        if (best != null) best.close();
                        best = cand;
                        bestMs = ms;
                        cand = null;
                    }
                } catch (Throwable t) {
                    if (forced >= 0) System.out.println("[gpu] adapter " + dev + " unusable: " + t.getMessage());
                } finally {
                    if (cand != null) cand.close();
                }
            }
            if (best != null) System.out.printf("[gpu] object detector on DirectML adapter %d (%.0f ms per frame)%n", best.device, bestMs);
            return best;
        } catch (Throwable t) {
            System.out.println("[gpu] not available, using the CPU: " + t.getMessage());
            return null;
        }
    }

    /** @param nchw RGB planes, 0..255, 1x3xSxS. @param out receives the 8400x85 raw predictions */
    void run(float[] nchw, FloatBuffer out) throws Exception {
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(nchw), new long[] {1, 3, n, n});
             OrtSession.Result r = session.run(Map.of(input, t))) {
            FloatBuffer fb = ((OnnxTensor) r.get(0)).getFloatBuffer();
            out.clear();
            out.put(fb);
            out.flip();
        }
    }

    @Override
    public void close() {
        try { session.close(); } catch (Exception ignored) { }
    }
}
