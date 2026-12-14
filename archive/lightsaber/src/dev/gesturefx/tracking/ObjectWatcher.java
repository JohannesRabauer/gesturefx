package dev.gesturefx.tracking;

import static org.bytedeco.opencv.global.opencv_core.CV_8UC3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;

/**
 * Runs the (slower) object detector on its own thread, on the newest frame offered, so the main loop never waits.
 * Results are a few frames old, which is fine for "is something being held".
 */
public final class ObjectWatcher implements AutoCloseable {
    private final ObjectDetector detector;
    private final Thread thread;
    private final Object lock = new Object();
    private byte[] pending;
    private int pw, ph, pox, poy;
    private volatile boolean running = true;
    private volatile List<ObjectDetector.Det> latest = List.of();
    private volatile long latestNanos;
    private volatile double lastCostMs;

    private ObjectWatcher(ObjectDetector detector) {
        this.detector = detector;
        thread = new Thread(this::loop, "gesturefx-objects");
        thread.setDaemon(true);
        thread.start();
    }

    /** @return null when the model file is missing (the lightsaber feature is then simply off). */
    public static ObjectWatcher create(Path modelDir) {
        Path model = modelDir.resolve("object_detection_yolox_2022nov_int8.onnx");
        if (!Files.exists(model)) return null;
        return new ObjectWatcher(new ObjectDetector(modelDir));
    }

    /**
     * Offer a frame; ignored while the detector is still busy with the previous one. The detector only looks at a
     * square around the hands (a held object is then much larger to the model than in the full frame, and objects
     * elsewhere in the room are ignored). Detections are mapped back to full-frame pixels.
     */
    public void offer(Mat bgr, List<Hand> hands) {
        synchronized (lock) {
            if (pending != null || hands.isEmpty()) return;
            double minX = 1e9, minY = 1e9, maxX = -1e9, maxY = -1e9, size = 0;
            for (Hand h : hands) {
                for (int i = 0; i < 21; i++) {
                    minX = Math.min(minX, h.x[i]); maxX = Math.max(maxX, h.x[i]);
                    minY = Math.min(minY, h.y[i]); maxY = Math.max(maxY, h.y[i]);
                }
                size = Math.max(size, h.size());
            }
            double side = Math.max(maxX - minX, maxY - minY) + 4.5 * size;
            side = Math.min(Math.max(side, 260), Math.min(bgr.cols(), bgr.rows()));
            int x = (int) Math.max(0, Math.min(bgr.cols() - side, (minX + maxX) / 2 - side / 2));
            int y = (int) Math.max(0, Math.min(bgr.rows() - side, (minY + maxY) / 2 - side / 2));
            Mat crop = new Mat(bgr, new Rect(x, y, (int) side, (int) side)).clone();
            byte[] b = new byte[(int) (crop.total() * crop.channels())];
            crop.data().get(b);
            crop.close();
            pending = b;
            pw = (int) side;
            ph = (int) side;
            pox = x;
            poy = y;
            lock.notifyAll();
        }
    }

    private void loop() {
        while (running) {
            byte[] data;
            int w, h, ox, oy;
            synchronized (lock) {
                while (pending == null && running) {
                    try {
                        lock.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (!running) return;
                data = pending;
                w = pw;
                h = ph;
                ox = pox;
                oy = poy;
            }
            try (PointerScope scope = new PointerScope()) {
                long t0 = System.nanoTime();
                Mat m = new Mat(h, w, CV_8UC3, new BytePointer(data));
                List<ObjectDetector.Det> raw = detector.detect(m), shifted = new ArrayList<>();
                for (ObjectDetector.Det d : raw) {
                    shifted.add(new ObjectDetector.Det(d.x1() + ox, d.y1() + oy, d.x2() + ox, d.y2() + oy, d.score(), d.cls()));
                }
                latest = shifted;
                latestNanos = System.nanoTime();
                lastCostMs = (latestNanos - t0) / 1e6;
            } catch (RuntimeException e) {
                e.printStackTrace();
            } finally {
                synchronized (lock) {
                    pending = null;
                }
            }
        }
    }

    public List<ObjectDetector.Det> latest() {
        return latest;
    }

    public double ageSeconds() {
        return latestNanos == 0 ? 1e9 : (System.nanoTime() - latestNanos) / 1e9;
    }

    public double lastCostMs() {
        return lastCostMs;
    }

    @Override
    public void close() {
        running = false;
        synchronized (lock) {
            lock.notifyAll();
        }
        detector.close();
    }
}
