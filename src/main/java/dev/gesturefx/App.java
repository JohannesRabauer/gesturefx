package dev.gesturefx;

import static org.bytedeco.opencv.global.opencv_core.flip;
import static org.bytedeco.opencv.global.opencv_imgcodecs.imread;
import static org.bytedeco.opencv.global.opencv_core.CV_8UC3;
import static org.bytedeco.opencv.global.opencv_videoio.CAP_PROP_FPS;
import static org.bytedeco.opencv.global.opencv_videoio.CAP_PROP_POS_FRAMES;
import static org.bytedeco.opencv.global.opencv_videoio.CAP_PROP_FRAME_HEIGHT;
import static org.bytedeco.opencv.global.opencv_videoio.CAP_PROP_FRAME_WIDTH;

import dev.gesturefx.analysis.EventLog;
import dev.gesturefx.analysis.FaceAnalyzer;
import dev.gesturefx.analysis.People;
import dev.gesturefx.analysis.Snapshot;
import dev.gesturefx.fx.EffectManager;
import dev.gesturefx.gesture.ClapDetector;
import dev.gesturefx.gesture.Gesture;
import dev.gesturefx.gesture.GestureRecognizer;
import dev.gesturefx.gesture.FaceTargets;
import dev.gesturefx.gesture.GestureMode;
import dev.gesturefx.music.MusicStage;
import dev.gesturefx.output.VcamSetup;
import dev.gesturefx.output.VirtualCamera;
import dev.gesturefx.gesture.HandSlots;
import dev.gesturefx.gesture.HeadTouch;
import dev.gesturefx.hud.Hud;
import dev.gesturefx.hud.Theme;
import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.Hand;
import dev.gesturefx.tracking.HandTracker;
import dev.gesturefx.tracking.FaceTracker;
import dev.gesturefx.tracking.MeshIdx;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GradientPaint;
import java.awt.RenderingHints;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_videoio.VideoCapture;

/**
 * GestureFX: live webcam, local hand + face tracking, deterministic gesture / face rules,
 * particle effects and a real-time analytics HUD.
 * Usage: App [cameraIndex] [modelDir]   Keys: K next camera, V virtual camera, D mesh + timing, H hud, C calibrate gaze, M calm mode, Esc quit
 */
public final class App {
    /** Everything the UI thread needs to paint one frame. */
    private record Frame(BufferedImage image, Snapshot snapshot, List<EventLog.Item> events, Hud.Info info, double shake) {}

    private volatile Frame shown;
    private volatile boolean running = true;
    private volatile boolean debug = false;
    private volatile GestureMode mode = GestureMode.HAPPY; // selected hand-gesture group; null = hands off
    private volatile int people = People.MAX;  // key P: at most how many people are tracked (1-3). Default: up to 3, only the ones present cost time
    private volatile boolean faceOn = true;    // face effects and face events (the dashboard always analyses the face)
    // ---- laser aim: the finger gun points where the beams go. Heavily smoothed; never uses the (noisy) gaze.
    private final double[] aimXs = {Double.NaN, Double.NaN, Double.NaN}, aimYs = new double[3];

    /** Laser target = where the person looks (the gaze point of the attention panel), lightly smoothed. */
    private double[] laserAim(int p, Snapshot sn, double dt, int w, int h) {
        if (Double.isNaN(aimXs[p])) { aimXs[p] = w / 2.0; aimYs[p] = h * 0.4; }
        if (sn != null && sn.present()) {
            double tx = sn.gazeX() * w, ty = sn.gazeY() * h;
            double a = 1 - Math.exp(-dt / 0.06);
            aimXs[p] += (tx - aimXs[p]) * a;
            aimYs[p] += (ty - aimYs[p]) * a;
        }
        return new double[] {aimXs[p], aimYs[p]};
    }

    private static String gestureLabel(HandSlots hs) {
        StringBuilder sb = new StringBuilder();
        java.util.Set<Gesture> seen = new java.util.LinkedHashSet<>();
        for (HandSlots.Slot s : hs.slots) if (s.hand != null && s.active() != Gesture.NONE) seen.add(s.active());
        for (Gesture g : seen) sb.append(sb.length() == 0 ? "" : " + ").append(g.label);
        return sb.length() == 0 ? "None" : sb.toString();
    }

    private final VirtualCamera vcam = new VirtualCamera();
    private volatile JFrame mainFrame;
    private volatile boolean vcamSetupAsked; // the one-time setup dialog is shown at most once per run
    private volatile int camSwitched = -1;  // capture thread result: opened index, or -2-index when it failed
    private final java.util.concurrent.atomic.AtomicReference<VideoCapture> camReady = new java.util.concurrent.atomic.AtomicReference<>();
    private volatile boolean camBusy;      // a camera is being tested in the background
    private final MusicStage music = new MusicStage();
    private volatile boolean musicDemoToggle; // key T: the MUSIC teacher
    private volatile boolean camNext;       // key K: switch to the next camera
    private volatile int camRequest = -1;  // capture thread: open this camera index next
    private volatile boolean vcamWanted;   // key V: publish the video (effects, no overlay) as a virtual webcam
    private volatile boolean guideOn = true;   // gesture guide; auto-hides once after a while
    private volatile boolean guideTouched = false;
    private volatile boolean overlayOn = true; // hand skeleton + face outlines drawn on the video
    private volatile boolean hudVisible = true;
    private volatile boolean calm = false;
    private volatile boolean calibrate = false;
    private final Hud hud = new Hud();
    private final Random rnd = new Random();

    public static void main(String[] args) {
        int camera = args.length > 0 ? Integer.parseInt(args[0]) : 0;
        Path models = Path.of(args.length > 1 ? args[1] : "models");
        new App().run(camera, models);
    }

    private void run(int camera, Path modelDir) {
        JPanel panel = new JPanel() {
            @Override
            protected void paintComponent(Graphics g0) {
                super.paintComponent(g0);
                Frame f = shown;
                if (f == null) return;
                Graphics2D g = (Graphics2D) g0;
                BufferedImage img = f.image();
                double s = Math.min((double) getWidth() / img.getWidth(), (double) getHeight() / img.getHeight());
                int w = (int) (img.getWidth() * s), h = (int) (img.getHeight() * s);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                double sx = f.shake() > 0.5 ? (rnd.nextDouble() - 0.5) * f.shake() : 0;
                double sy = f.shake() > 0.5 ? (rnd.nextDouble() - 0.5) * f.shake() : 0;
                g.drawImage(img, (int) ((getWidth() - w) / 2 + sx), (int) ((getHeight() - h) / 2 + sy), w, h, null);
                if (hudVisible) hud.draw(g, getWidth(), getHeight(), f.snapshot(), f.events(), f.info());
            }
        };
        panel.setBackground(Theme.BG);
        panel.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                if (hudVisible) toggle(hud.buttonAt(e.getX(), e.getY()));
            }

            @Override
            public void mouseExited(java.awt.event.MouseEvent e) {
                hud.setHover(-1);
            }
        });
        panel.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            @Override
            public void mouseMoved(java.awt.event.MouseEvent e) {
                int i = hudVisible ? hud.buttonAt(e.getX(), e.getY()) : -1;
                hud.setHover(i);
                panel.setCursor(i >= 0 ? java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR) : java.awt.Cursor.getDefaultCursor());
            }
        });
        panel.setPreferredSize(new Dimension(1280, 720));

        JFrame frame = new JFrame("GestureFX");
        mainFrame = frame;
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.getContentPane().setBackground(Theme.BG);
        frame.add(panel);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                running = false;
            }
        });
        frame.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_ESCAPE -> running = false;
                    case KeyEvent.VK_D -> debug = !debug;
                    case KeyEvent.VK_P -> people = people % People.MAX + 1;
                    case KeyEvent.VK_V -> vcamWanted = !vcamWanted;
                    case KeyEvent.VK_K -> camNext = true;
                    case KeyEvent.VK_H -> hudVisible = !hudVisible;
                    case KeyEvent.VK_M -> calm = !calm;
                    case KeyEvent.VK_C -> calibrate = true;
                    case KeyEvent.VK_1 -> toggle(0);
                    case KeyEvent.VK_2 -> toggle(1);
                    case KeyEvent.VK_3 -> toggle(2);
                    case KeyEvent.VK_4 -> toggle(3);
                    case KeyEvent.VK_5 -> toggle(4);
                    case KeyEvent.VK_6 -> toggle(5);
                    case KeyEvent.VK_7, KeyEvent.VK_G -> toggle(6);
                    case KeyEvent.VK_T -> musicDemoToggle = true;
                    default -> { }
                }
            }
        });
        frame.setVisible(true);

        Thread worker = new Thread(() -> loop(camera, modelDir, panel), "gesturefx-loop");
        worker.start();
        try {
            worker.join();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        frame.dispose();
        System.exit(0);
    }

    private void toggle(int button) {
        switch (button) {
            case 0, 1, 2, 3 -> mode = mode == GestureMode.values()[button] ? null : GestureMode.values()[button];
            case 4 -> faceOn = !faceOn;
            case 5 -> overlayOn = !overlayOn;
            case 6 -> { guideOn = !guideOn; guideTouched = true; }
            default -> { }
        }
    }

    private static double smooth(double avg, double v) { return avg == 0 ? v : avg * 0.9 + v * 0.1; }

    // ------------------------------------------------------------------ pipeline
    // capture thread -> newest CamFrame; tracking thread -> newest TrackResult; logic thread (this loop) renders at a steady rate.

    /** One mirrored camera frame; the pixel array is never modified after it is published. */
    private record CamFrame(long seq, long nanos, byte[] bgr, int w, int h) {}

    /** Raw detections for one camera frame. Lists are owned by the logic thread once read. */
    private record TrackResult(long seq, long frameNanos, long doneNanos, List<Hand> hands, List<Face> faces, boolean handsOn,
                               double msHand, double msFace) {}

    private final java.util.concurrent.atomic.AtomicReference<CamFrame> camLatest = new java.util.concurrent.atomic.AtomicReference<>();
    private final Object frameLock = new Object();
    private volatile TrackResult trackLatest;
    private volatile double msCam;
    private final java.util.concurrent.atomic.AtomicLong capCount = new java.util.concurrent.atomic.AtomicLong(), trkCount = new java.util.concurrent.atomic.AtomicLong();
    private static final double TARGET_FPS = Double.parseDouble(System.getProperty("gesturefx.fps", "30"));
    private static final long TRACK_DELAY_MS = Long.getLong("gesturefx.trackDelayMs", 0); // test flag: make tracking artificially slow
    private static final boolean STATS = Boolean.getBoolean("gesturefx.stats");
    private static final double RUN_SECONDS = Double.parseDouble(System.getProperty("gesturefx.runSeconds", "0")); // test flag: quit after n seconds

    /** Opens a camera on its own thread and only offers it when it delivers a picture; some devices open but stay black. */
    private void openCamera(int index) {
        VideoCapture next = null;
        boolean ok = false;
        try {
            next = new VideoCapture(index, CameraList.api());
            if (next.isOpened()) {
                next.set(CAP_PROP_FRAME_WIDTH, 1280);
                next.set(CAP_PROP_FRAME_HEIGHT, 720);
                Mat m = new Mat();
                long end = System.nanoTime() + 3_000_000_000L;
                while (System.nanoTime() < end && !ok) {
                    ok = next.read(m) && !m.empty();
                    if (!ok) Thread.sleep(50);
                }
                m.close();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            ok = false;
        }
        if (ok) {
            camSwitched = index;
            camReady.set(next);
        } else {
            if (next != null) next.release();
            camSwitched = -2 - index;
        }
        camBusy = false;
    }

    private void captureLoop(VideoCapture firstCap, Mat still, double srcFps) {
        VideoCapture cap = firstCap;
        long seq = 0, nextNs = System.nanoTime();
        byte[] stillBytes = null;
        int sw = 0, sh = 0;
        if (still != null) {
            Mat f = new Mat();
            flip(still, f, 1);
            sw = f.cols();
            sh = f.rows();
            stillBytes = new byte[(int) (f.total() * f.channels())];
            f.data().get(stillBytes);
            f.close();
        }
        while (running) {
            int req = camRequest;
            if (req >= 0 && !camBusy && still == null && cap != null && srcFps == 0) { // live camera: try the new one aside
                camRequest = -1;
                camBusy = true;
                Thread opener = new Thread(() -> openCamera(req), "gesturefx-camera-open");
                opener.setDaemon(true);
                opener.start();
            }
            VideoCapture ready = camReady.getAndSet(null);
            if (ready != null) { // only cameras that really delivered a frame get here
                VideoCapture old = cap;
                cap = ready;
                old.release();
            }
            try (PointerScope scope = new PointerScope()) {
                byte[] data;
                int w, h;
                long t0 = System.nanoTime();
                if (stillBytes != null) {
                    data = stillBytes; // shared on purpose: nobody writes to a published frame
                    w = sw;
                    h = sh;
                } else {
                    Mat bgr = new Mat();
                    if (!cap.read(bgr) || bgr.empty()) {
                        if (srcFps > 0) { cap.set(CAP_PROP_POS_FRAMES, 0); continue; } // video file: loop
                        continue;
                    }
                    flip(bgr, bgr, 1); // selfie view
                    w = bgr.cols();
                    h = bgr.rows();
                    data = new byte[(int) (bgr.total() * bgr.channels())];
                    bgr.data().get(data);
                }
                msCam = smooth(msCam, (System.nanoTime() - t0) / 1e6);
                camLatest.set(new CamFrame(++seq, System.nanoTime(), data, w, h));
                capCount.incrementAndGet();
                synchronized (frameLock) { frameLock.notifyAll(); }
            }
            if (srcFps > 0) { // file sources are paced like a camera
                nextNs += (long) (1e9 / srcFps);
                long wait = nextNs - System.nanoTime();
                if (wait > 0) java.util.concurrent.locks.LockSupport.parkNanos(wait); else if (wait < -500_000_000L) nextNs = System.nanoTime();
            }
        }
    }

    private void trackLoop(HandTracker handTracker, FaceTracker faceTracker) {
        ExecutorService pool = Executors.newSingleThreadExecutor(r -> { Thread th = new Thread(r, "gesturefx-hands"); th.setDaemon(true); return th; });
        long lastSeq = 0, n = 0;
        int lastMax = 0;
        try {
            while (running) {
                CamFrame cf = camLatest.get();
                if (cf == null || cf.seq() == lastSeq) {
                    synchronized (frameLock) {
                        try { frameLock.wait(50); } catch (InterruptedException e) { return; }
                    }
                    continue;
                }
                lastSeq = cf.seq();
                final GestureMode md = mode;
                final int ppl = people;
                final boolean handsOn = md != null, withEmotion = n++ % 2 == 0;
                if (ppl != lastMax) { handTracker.setMaxHands(2 * ppl); lastMax = ppl; }
                try (PointerScope scope = new PointerScope()) {
                    Mat bgr = new Mat(cf.h(), cf.w(), CV_8UC3, new BytePointer(cf.bgr()));
                    final long[] ns = new long[2];
                    Future<List<Hand>> fh = handsOn ? pool.submit(() -> {
                        long a = System.nanoTime();
                        List<Hand> r = handTracker.detect(bgr);
                        ns[0] = System.nanoTime() - a;
                        return r;
                    }) : null;
                    long a = System.nanoTime();
                    List<Face> faces = faceTracker.detectAll(bgr, withEmotion, ppl);
                    ns[1] = System.nanoTime() - a;
                    List<Hand> hands = fh == null ? List.of() : fh.get();
                    if (TRACK_DELAY_MS > 0) Thread.sleep(TRACK_DELAY_MS);
                    trackLatest = new TrackResult(cf.seq(), cf.nanos(), System.nanoTime(), hands, faces, handsOn, ns[0] / 1e6, ns[1] / 1e6);
                    trkCount.incrementAndGet();
                } catch (InterruptedException e) {
                    return;
                } catch (ExecutionException | RuntimeException e) {
                    e.printStackTrace();
                    running = false;
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private void loop(int camera, Path modelDir, JPanel panel) {
        HandSlots handSlots = new HandSlots();
        ClapDetector clap = new ClapDetector();
        People crowd = new People();
        final EyeDiag eyeDiag = EyeDiag.openIfEnabled(); // null unless -Dgesturefx.eyeLog=true
        EventLog log = new EventLog(12);
        EffectManager fx = new EffectManager();
        Thread capThread, trkThread;
        String source = System.getProperty("gesturefx.source"); // image or video file instead of the camera (testing)

        try (HandTracker handTracker = new HandTracker(modelDir, 2);
             FaceTracker faceTracker = new FaceTracker(modelDir);
             VideoCapture cap = source != null && !isImage(source) ? new VideoCapture(source) : source != null ? null : new VideoCapture(camera, CameraList.api())) {
            Mat still = null;
            double srcFps = 0;
            if (source != null && isImage(source)) {
                still = imread(source);
                if (still == null || still.empty()) { System.err.println("Cannot read image " + source); running = false; return; }
                srcFps = Double.parseDouble(System.getProperty("gesturefx.sourceFps", "30"));
            } else {
                if (!cap.isOpened()) {
                    System.err.println("Cannot open " + (source != null ? source : "camera " + camera));
                    running = false;
                    return;
                }
                if (source != null) {
                    srcFps = cap.get(CAP_PROP_FPS);
                    if (srcFps < 1 || srcFps > 240) srcFps = 30;
                } else {
                    cap.set(CAP_PROP_FRAME_WIDTH, 1280);
                    cap.set(CAP_PROP_FRAME_HEIGHT, 720);
                }
            }
            final Mat stillF = still;
            final double srcFpsF = srcFps;
            capThread = new Thread(() -> captureLoop(cap, stillF, srcFpsF), "gesturefx-capture");
            trkThread = new Thread(() -> trackLoop(handTracker, faceTracker), "gesturefx-track");
            capThread.start();
            trkThread.start();
            try { // the worker threads must be stopped before the resources above are closed

            final long t0 = System.nanoTime();
            long last = t0, nextTick = t0, statNs = t0, statShow = 0, statTrk = 0, statCap = 0, appliedSeq = 0, lastApply = t0;
            final long period = (long) (1e9 / TARGET_FPS);
            double fps = 0, latency = 0, trackFps = 0, msHand = 0, msFace = 0, msFx = 0, updDt = 0.03;
            Gesture[] lastLogged = new Gesture[HandSlots.N];
            java.util.Arrays.fill(lastLogged, Gesture.NONE);
            int lastPeople = 1;
            boolean wasLaser = false, clearLatched = false, vcamActive = false, audioWarned = false;
            int vcamW = 0, vcamH = 0;
            List<CameraList.Cam> cams = source == null ? CameraList.list(camera) : List.of();
            int curCam = camera, activeCam = camera; // curCam: cursor of the K cycle, activeCam: camera that delivers frames
            double clearHold = 0;
            double[] penGrace = new double[HandSlots.N];
            GestureMode lastMode = GestureMode.HAPPY;
            List<Hand> hands = List.of();
            @SuppressWarnings("unchecked")
            List<FaceAnalyzer.Event>[] eventsOf = new List[People.MAX];
            java.util.Arrays.fill(eventsOf, List.of());
            double[] gunGrace = new double[HandSlots.N];
            boolean[] gunWas = new boolean[HandSlots.N];
            double[] palmGrace = new double[HandSlots.N];   // rock-on sign (fireball) with a short grace for flickering frames
            double lightGrace = 0;                           // lightning: while latched, the two hand slots and the last fingertips
            int lightA = -1, lightB = -1;
            double[] lightTip = new double[4];
            double[][] armDir = new double[HandSlots.N][2];  // smoothed direction of each forearm (wrist towards the fingers)
            boolean lightWas = false, gunHitWas = false, eyeHitWas = false;
            Face[] cachedFace = new Face[People.MAX];      // last good face per person: a hand on the face hides it from the tracker for a moment
            double[] cachedAt = new double[People.MAX], headHold = new double[People.MAX];
            boolean[] eyesOn = new boolean[People.MAX];
            long lastResultNs = 0;
            while (running) {
                CamFrame cf = camLatest.get();
                if (cf == null) { // nothing captured yet
                    java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L);
                    continue;
                }
                try (PointerScope scope = new PointerScope()) {
                    long now = System.nanoTime();
                    if (!guideTouched && (now - t0) / 1e9 > 25) { guideOn = false; guideTouched = true; }
                    if (RUN_SECONDS > 0 && (now - t0) / 1e9 > RUN_SECONDS) { running = false; break; }
                    double dt = Math.min(0.1, (now - last) / 1e9); // real clock: effects behave the same at any rate
                    double t = (now - t0) / 1e9;
                    last = now;
                    if (dt > 1e-4) fps = fps == 0 ? 1 / dt : fps * 0.9 + (1 / dt) * 0.1;

                    final GestureMode md = mode;
                    final boolean hands_on = md != null, face_on = faceOn, overlay_on = overlayOn;
                    final int ppl = people;
                    if (ppl != lastPeople) {
                        handSlots.setCapacity(2 * ppl);
                        log.add(EventLog.Kind.GESTURE, "PEOPLE: " + ppl, t);
                        lastPeople = ppl;
                    }
                    if (md != lastMode) { // switching groups: start clean and say so
                        java.util.Arrays.fill(gunGrace, 0);
                        java.util.Arrays.fill(palmGrace, 0);
                        lightGrace = 0;
                        lightA = lightB = -1;
                        java.util.Arrays.fill(headHold, 0);
                        java.util.Arrays.fill(eyesOn, false);
                        fx.penOff();
                        log.add(EventLog.Kind.GESTURE, md == null ? "HANDS OFF" : "GROUP: " + md.label, t);
                        if (lastMode == GestureMode.MUSIC) music.silence(); // leaving the instruments: no hanging notes
                        lastMode = md;
                    }

                    // 1. perception: take the newest tracking result (once); everything between results runs on the old one
                    TrackResult res = trackLatest;
                    boolean fresh = res != null && res.seq() != appliedSeq;
                    if (fresh) {
                        appliedSeq = res.seq();
                        updDt = Math.min(0.1, (now - lastApply) / 1e9);
                        lastApply = now;
                        msHand = smooth(msHand, res.msHand());
                        msFace = smooth(msFace, res.msFace());
                        double age = (now - res.frameNanos()) / 1e6; // how old the frame the overlays come from is
                        latency = latency == 0 ? age : latency * 0.9 + age * 0.1;
                        if (lastResultNs != 0) { double d = (res.doneNanos() - lastResultNs) / 1e9; if (d > 1e-4) trackFps = trackFps == 0 ? 1 / d : trackFps * 0.9 + (1 / d) * 0.1; }
                        lastResultNs = res.doneNanos();
                        List<Hand> rawHands = hands_on && res.handsOn() ? res.hands() : List.of();

                        // 2. hand gestures: each hand has its own slot, so both hands can gesture at once
                        handSlots.update(rawHands, updDt, md);
                        hands = hands_on ? handSlots.smoothedHands() : List.of(); // clap, head touch and the overlay use what the gestures use
                        for (int i = 0; i < HandSlots.N; i++) {
                            HandSlots.Slot sl = handSlots.slots[i];
                            if (sl.stab.justActivated() && sl.active() != lastLogged[i]) log.add(EventLog.Kind.GESTURE, sl.active().label, t);
                            lastLogged[i] = sl.active();
                        }

                        // 3. face analysis: one analyzer per person; the dashboard follows the primary (largest) face
                        crowd.update(res.faces(), ppl, updDt);
                        for (int i = 0; i < People.MAX; i++) {
                            People.Person pr = crowd.persons[i];
                            List<FaceAnalyzer.Event> ev = i < ppl ? pr.analyzer.update(pr.face, updDt, t) : List.of();
                            eventsOf[i] = face_on ? ev : List.of();
                            for (FaceAnalyzer.Event e : eventsOf[i]) {
                                EventLog.Kind k = switch (e.type()) {
                                    case "EMOTION" -> EventLog.Kind.EMOTION;
                                    case "LOOKAWAY" -> EventLog.Kind.GAZE;
                                    default -> EventLog.Kind.FACE;
                                };
                                log.add(k, (ppl > 1 ? "P" + (i + 1) + " " : "") + e.label(), t);
                            }
                        }
                    } else {
                        java.util.Arrays.fill(eventsOf, List.of()); // one-shot events fire once per result, not once per tick
                    }
                    if (calibrate) {
                        crowd.primary().analyzer.calibrate();
                        calibrate = false;
                        log.add(EventLog.Kind.GAZE, "GAZE CALIBRATED", t);
                    }
                    final FaceAnalyzer analyzer = crowd.primary().analyzer;
                    final Face face = crowd.primary().face;
                    final List<FaceAnalyzer.Event> faceEvents = eventsOf[crowd.primaryIndex()];
                    long tFx = System.nanoTime();

                    // 4. effects
                    BufferedImage img = toImage(cf);
                    int w = img.getWidth(), h = img.getHeight();
                    final double faceLuma = eyeDiag != null ? EyeDiag.faceLuma(img, face) : 0; // before anything is drawn
                    Snapshot snap = analyzer.snapshot(t);
                    double[] c = fresh && md == GestureMode.HERO ? clap.update(hands, t) : null;
                    if (c != null) {
                        fx.smash(c[0], c[1], w, h);
                        log.add(EventLog.Kind.GESTURE, "HULK SMASH", t);
                    }

                    // DRAW group: point = write, two fingers = erase, thumbs up = next colour, both palms 3 s = clear
                    if (md == GestureMode.DRAW) {
                        if (fresh) { // strokes get one point per tracking result
                        for (int i = 0; i < HandSlots.N; i++) {
                            HandSlots.Slot sl = handSlots.slots[i];
                            Hand hd = sl.hand;
                            if (hd == null) {
                                fx.inkLift(i);
                                penGrace[i] = 0;
                                continue;
                            }
                            if (sl.raw == Gesture.PEACE && sl.active() == Gesture.PEACE) { // debounced: never erase by accident
                                fx.inkErase((hd.x[Hand.INDEX_TIP] + hd.x[Hand.MIDDLE_TIP]) / 2, (hd.y[Hand.INDEX_TIP] + hd.y[Hand.MIDDLE_TIP]) / 2,
                                    Math.max(30, 0.5 * hd.size()), w, h);
                                penGrace[i] = 0;
                            } else if (sl.raw == Gesture.POINT) {
                                fx.inkDraw(i, hd.x[Hand.INDEX_TIP], hd.y[Hand.INDEX_TIP], Math.max(0.5, Math.min(2.5, hd.size() / 130.0)), w, h); // closer hand = thicker line
                                penGrace[i] = 0.12;
                            } else if (penGrace[i] > 0) { // a flickering frame: keep the stroke open for a moment
                                penGrace[i] -= updDt;
                            } else {
                                fx.inkLift(i);
                            }
                            if (sl.stab.justActivated() && sl.active() == Gesture.THUMBS_UP) {
                                String cn = fx.nextInkColor(hd.x[Hand.THUMB_TIP], hd.y[Hand.THUMB_TIP], w, h);
                                log.add(EventLog.Kind.GESTURE, "INK COLOR: " + cn, t);
                            }
                        }
                        HandSlots.Slot s0 = null, s1 = null; // any two open palms (of any people) held together clear the screen
                        for (HandSlots.Slot sl : handSlots.slots) {
                            if (sl.hand == null || sl.raw != Gesture.OPEN_PALM) continue;
                            if (s0 == null) s0 = sl; else if (s1 == null) s1 = sl;
                        }
                        boolean both = s1 != null;
                        if (both && !clearLatched) {
                            clearHold += updDt;
                            double mx = (s0.hand.centerX() + s1.hand.centerX()) / 2, my = (s0.hand.centerY() + s1.hand.centerY()) / 2;
                            fx.inkClearProgress(mx, my, clearHold / 3.0);
                            if (clearHold >= 3.0) {
                                fx.inkClear(mx, my, w, h);
                                log.add(EventLog.Kind.GESTURE, "SCREEN CLEARED", t);
                                clearLatched = true;
                                clearHold = 0;
                            }
                        } else {
                            if (!both) clearLatched = false;
                            clearHold = Math.max(0, clearHold - updDt * 2);
                        }
                        }
                    } else {
                        clearHold = 0;
                    }
                    if (md == GestureMode.MUSIC) {
                        if (musicDemoToggle) {
                            musicDemoToggle = false;
                            music.toggleDemo();
                            log.add(EventLog.Kind.GESTURE, music.demoOn() ? "MUSIC DEMO ON" : "MUSIC DEMO OFF", t);
                        }
                        boolean audioWas = music.audioOk();
                        music.update(handSlots, w, h, updDt, fx);
                        if (!audioWas && !music.audioOk() && !audioWarned) {
                            audioWarned = true;
                            log.add(EventLog.Kind.GESTURE, "NO AUDIO OUTPUT: VISUALS ONLY", t);
                        }
                    }
                    if (md == GestureMode.HAPPY || md == GestureMode.HERO) {
                        for (int i = 0; i < HandSlots.N; i++) {
                            HandSlots.Slot sl = handSlots.slots[i];
                            Gesture eff = md == GestureMode.HERO && sl.active() != Gesture.FIST ? Gesture.NONE : sl.active(); // HERO: only fists burn, pointing is for the gun
                            fx.hand(i, dt, w, h, eff, sl.hand, fresh && sl.stab.justActivated(), sl.stab.heldSeconds());
                        }
                    }
                    if (face_on && md != GestureMode.HERO) {
                        for (int i = 0; i < People.MAX; i++) fx.updateFace(crowd.persons[i].face, crowd.persons[i].analyzer, eventsOf[i], dt, w, h);
                    }

                    // HERO: finger-gun shots and laser eyes. A hand on the face can hide it from the tracker, so the last good face is kept for a second.
                    Face[] heroFace = new Face[People.MAX];
                    for (int i = 0; i < People.MAX; i++) {
                        Face pf = crowd.persons[i].face;
                        if (pf != null && pf.hasMesh) { cachedFace[i] = pf; cachedAt[i] = t; }
                        heroFace[i] = pf != null && pf.hasMesh ? pf : t - cachedAt[i] < 2.0 ? cachedFace[i] : null;
                    }
                    // lightning: touch two index fingertips to start it, then pull them apart; it stays on, however far apart,
                    // for as long as both hands are visible with the index out. The finger gun of those two hands is off meanwhile.
                    if (md == GestureMode.HERO) {
                        if (lightA >= 0) {
                            Hand ha = handSlots.slots[lightA].hand, hb = handSlots.slots[lightB].hand;
                            boolean keep = ha != null && hb != null && handSlots.slots[lightA].recognizer.extended()[0] && handSlots.slots[lightB].recognizer.extended()[0];
                            lightGrace = keep ? 0.3 : lightGrace - dt;
                            if (lightGrace <= 0) lightA = lightB = -1;
                        } else {
                            for (int a = 0; a < HandSlots.N && lightA < 0; a++) {
                                Hand ha = handSlots.slots[a].hand;
                                if (ha == null || !handSlots.slots[a].recognizer.extended()[0]) continue;
                                for (int b = a + 1; b < HandSlots.N; b++) {
                                    Hand hb = handSlots.slots[b].hand;
                                    if (hb == null || !handSlots.slots[b].recognizer.extended()[0]) continue;
                                    double d = Math.hypot(ha.x[Hand.INDEX_TIP] - hb.x[Hand.INDEX_TIP], ha.y[Hand.INDEX_TIP] - hb.y[Hand.INDEX_TIP]);
                                    if (d < 0.55 * Math.min(ha.size(), hb.size())) { lightA = a; lightB = b; lightGrace = 0.3; break; }
                                }
                            }
                        }
                    } else { lightA = lightB = -1; lightGrace = 0; }
                    boolean lightOn = lightA >= 0;
                    if (lightOn) {
                        Hand ha = handSlots.slots[lightA].hand, hb = handSlots.slots[lightB].hand;
                        if (ha != null) { lightTip[0] = ha.x[Hand.INDEX_TIP]; lightTip[1] = ha.y[Hand.INDEX_TIP]; }
                        if (hb != null) { lightTip[2] = hb.x[Hand.INDEX_TIP]; lightTip[3] = hb.y[Hand.INDEX_TIP]; }
                        gunGrace[lightA] = 0;
                        gunGrace[lightB] = 0;
                    }
                    fx.lightning(lightOn, lightTip[0], lightTip[1], lightTip[2], lightTip[3], dt, w, h);
                    if (lightOn && !lightWas) log.add(EventLog.Kind.GESTURE, "LIGHTNING", t);
                    lightWas = lightOn;

                    // finger gun: the laser is on for as long as the gun is shown (short grace so a flickering frame does not cut it)
                    for (int i = 0; i < HandSlots.N; i++) {
                        HandSlots.Slot sl = handSlots.slots[i];
                        Hand hd = sl.hand;
                        if (md == GestureMode.HERO && hd != null && sl.raw == Gesture.FINGER_GUN && i != lightA && i != lightB) gunGrace[i] = 0.3;
                        else gunGrace[i] = Math.max(0, gunGrace[i] - dt);
                        boolean on = md == GestureMode.HERO && hd != null && gunGrace[i] > 0;
                        if (on) {
                            double dx = hd.x[Hand.INDEX_TIP] - hd.x[Hand.INDEX_MCP], dy = hd.y[Hand.INDEX_TIP] - hd.y[Hand.INDEX_MCP];
                            if (Math.hypot(dx, dy) < 0.35 * hd.size()) { // finger points at the camera: shoot away from the head, else up
                                Face nf = null;
                                double bd = Double.MAX_VALUE;
                                for (Face hf : heroFace) {
                                    if (hf == null) continue;
                                    double d = Math.hypot(hd.centerX() - (hf.bx + hf.bw / 2), hd.centerY() - (hf.by + hf.bh / 2));
                                    if (d < bd) { bd = d; nf = hf; }
                                }
                                dx = nf == null ? 0 : hd.x[Hand.INDEX_TIP] - (nf.bx + nf.bw / 2);
                                dy = nf == null ? -1 : hd.y[Hand.INDEX_TIP] - (nf.by + nf.bh / 2);
                            }
                            // the beam goes straight out of the finger and stops at the first face it crosses
                            double tx0 = hd.x[Hand.INDEX_TIP], ty0 = hd.y[Hand.INDEX_TIP];
                            double[] hit = FaceTargets.firstHit(tx0, ty0, dx, dy, heroFace, -1); // any face the beam crosses, yours too (a beam starting inside a face passes through it)
                            if (hit != null) {
                                double dl = Math.hypot(dx, dy);
                                fx.gunLaserTo(i, true, tx0, ty0, tx0 + dx / dl * hit[0], ty0 + dy / dl * hit[0], true, dt, w, h);
                                if (!gunHitWas) log.add(EventLog.Kind.GESTURE, "LASER HIT", t);
                            } else {
                                fx.gunLaser(i, true, tx0, ty0, dx, dy, dt, w, h);
                            }
                            gunHitWas = hit != null;
                            if (!gunWas[i]) log.add(EventLog.Kind.GESTURE, "FINGER LASER", t);
                        } else {
                            fx.gunLaser(i, false, 0, 0, 0, 0, dt, w, h);
                        }
                        gunWas[i] = on;
                    }

                    // fireball: the rock-on sign charges a ball of fire in the hand and throws it the way the arm points
                    for (int i = 0; i < HandSlots.N; i++) {
                        HandSlots.Slot sl = handSlots.slots[i];
                        Hand hd = sl.hand;
                        boolean palm = md == GestureMode.HERO && hd != null && sl.raw == Gesture.ROCK;
                        if (palm) { // not on the head (laser eyes); the other hand being near does not matter any more, a rock-on sign is never a clap
                            for (Face hf : heroFace) if (hf != null && HeadTouch.touches(hd, hf)) palm = false;
                        }
                        palmGrace[i] = palm ? 0.2 : Math.max(0, palmGrace[i] - dt);
                        if (hd == null || palmGrace[i] <= 0) {
                            fx.fireball(i, false, 0, 0, 0, 0, 0, false, dt, w, h);
                            armDir[i][0] = armDir[i][1] = 0;
                            continue;
                        }
                        // the fireball flies the way the forearm points (wrist towards the fingers), like a Kamehameha
                        double adx = hd.x[Hand.MIDDLE_MCP] - hd.x[Hand.WRIST], ady = hd.y[Hand.MIDDLE_MCP] - hd.y[Hand.WRIST], al = Math.hypot(adx, ady);
                        if (al < 1e-6) { adx = 0; ady = -1; al = 1; }
                        double[] ad = armDir[i];
                        if (ad[0] == 0 && ad[1] == 0) { ad[0] = adx / al; ad[1] = ady / al; } // fresh sign: take the pose as it is
                        else {
                            ad[0] = ad[0] * 0.8 + adx / al * 0.2;
                            ad[1] = ad[1] * 0.8 + ady / al * 0.2;
                            double nl = Math.hypot(ad[0], ad[1]) + 1e-9;
                            ad[0] /= nl;
                            ad[1] /= nl;
                        }
                        double sx = hd.centerX(), sy = hd.centerY();
                        int own = FaceTargets.owner(hd, heroFace);
                        double reach = Math.max(0.28 * h, Math.min(FaceTargets.edgeDistance(sx, sy, ad[0], ad[1], w, h), 0.8 * h));
                        double[] fh = FaceTargets.firstHit(sx, sy, ad[0], ad[1], heroFace, own);
                        boolean onFace = fh != null && fh[0] < reach * 1.15;
                        double ftx = sx + ad[0] * (onFace ? fh[0] : reach), fty = sy + ad[1] * (onFace ? fh[0] : reach);
                        int tg = onFace ? (int) fh[1] : -1;
                        if (fx.fireball(i, true, hd.centerX(), hd.centerY(), hd.size(), ftx, fty, tg >= 0, dt, w, h)) log.add(EventLog.Kind.GESTURE, tg >= 0 ? "FIREBALL AT FACE" : "FIREBALL", t);
                    }

                    // laser eyes: a hand pressed against the head or the eyes; aimed at the gaze point
                    boolean laserWanted = false;
                    for (int i = 0; i < People.MAX; i++) {
                        People.Person pr = crowd.persons[i];
                        Face hf = heroFace[i];
                        boolean touching = false, covered = false;
                        if (md == GestureMode.HERO && i < ppl && hf != null) {
                            for (Hand hd : hands) {
                                boolean isGun = false; // a finger gun is for shooting, it never triggers the eyes
                                for (int k = 0; k < HandSlots.N; k++) if (handSlots.slots[k].hand == hd && (gunGrace[k] > 0 || k == lightA || k == lightB)) isGun = true; // lightning hands never fire the eyes either
                                if (isGun || !HeadTouch.touches(hd, hf)) continue;
                                touching = true;
                                covered |= HeadTouch.coversEyes(hd, hf);
                            }
                        }
                        headHold[i] = touching ? Math.min(0.6, headHold[i] + dt) : Math.max(0, headHold[i] - dt); // a hand over the face makes tracking flicker: a dropped frame must not reset the hold
                        eyesOn[i] = headHold[i] >= 0.25 || (eyesOn[i] && headHold[i] > 0); // quick on, short grace when the hand leaves
                        laserWanted |= eyesOn[i];
                        double[] aim = laserAim(i, pr.analyzer.snapshot(t), dt, w, h);
                        boolean[] open = pr.face == null || covered ? new boolean[] {true, true} // a covered eye reads as closed: fire anyway
                            : new boolean[] {pr.analyzer.rightEyeOpen(), pr.analyzer.leftEyeOpen()};
                        boolean eyeHit = false; // a gaze that lands on (or near) another person's face hits that face
                        if (eyesOn[i]) {
                            int tf = FaceTargets.nearest(aim[0], aim[1], heroFace, i, 0.9);
                            if (tf >= 0) { aim = new double[] {FaceTargets.cx(heroFace[tf]), FaceTargets.cy(heroFace[tf])}; eyeHit = true; }
                        }
                        if (eyeHit && !eyeHitWas) log.add(EventLog.Kind.GESTURE, "LASER HIT", t);
                        if (i == 0 || eyeHit) eyeHitWas = eyeHit;
                        fx.updateLaser(i, eyesOn[i], hf, open, aim[0], aim[1], eyeHit, dt, w, h);
                    }
                    fx.step(dt);
                    if (fx.laserOn() != wasLaser && laserWanted) log.add(EventLog.Kind.GESTURE, "LASER EYES", t);
                    wasLaser = fx.laserOn();
                    if (eyeDiag != null) {
                        StringBuilder ev = new StringBuilder();
                        for (FaceAnalyzer.Event e : faceEvents) ev.append(ev.length() == 0 ? "" : "+").append(e.type());
                        eyeDiag.row(t, md == null ? "OFF" : md.name(), face, snap, hands,
                            fx.particleCount() > 0 || fx.laserOn(), fx.particleCount(),
                            fx.laserOn(), false, ev.length() == 0 ? "-" : ev.toString(), faceLuma);
                    }

                    // 5. compose video layer; the HUD is drawn crisply by the panel
                    Graphics2D g2 = img.createGraphics();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    if (overlay_on) {
                        for (int i = 0; i < People.MAX; i++) {
                            People.Person pr = crowd.persons[i];
                            if (pr.face != null) drawFace(g2, pr.face, i == crowd.primaryIndex() ? snap : pr.analyzer.snapshot(t), debug, t, calm);
                        }
                    }
                    fx.render(g2);
                    if (md == GestureMode.MUSIC) music.render(g2, w, h);
                    if (overlay_on) {
                        drawHands(g2, hands);
                    }
                    g2.dispose();

                    // camera switching (key K): next camera in the list, without our own virtual camera
                    if (camNext) {
                        camNext = false;
                        if (camBusy) log.add(EventLog.Kind.GESTURE, "CAMERA SWITCH IN PROGRESS", t);
                        else if (cams.size() < 2) log.add(EventLog.Kind.GESTURE, cams.isEmpty() ? "NO CAMERA LIST" : "ONLY ONE CAMERA", t);
                        else {
                            int pos = 0;
                            for (int i = 0; i < cams.size(); i++) if (cams.get(i).index() == curCam) pos = i;
                            CameraList.Cam nx = cams.get((pos + 1) % cams.size());
                            if (nx.index() == activeCam) { // back at the running camera: nothing to open
                                curCam = activeCam;
                                log.add(EventLog.Kind.GESTURE, "CAMERA: " + nx.name().toUpperCase(), t);
                            } else {
                                camRequest = nx.index();
                                log.add(EventLog.Kind.GESTURE, "CAMERA: " + nx.name().toUpperCase() + " ...", t);
                            }
                        }
                    }
                    int sw = camSwitched;
                    if (sw != -1) {
                        camSwitched = -1;
                        if (Boolean.getBoolean("gesturefx.debug")) System.out.println("[camera] switched result " + sw + " of " + cams);
                        if (sw >= 0) {
                            curCam = activeCam = sw;
                            String nm = "CAMERA " + sw;
                            for (CameraList.Cam cc : cams) if (cc.index() == sw) nm = cc.name();
                            log.add(EventLog.Kind.GESTURE, "CAMERA: " + nm.toUpperCase(), t);
                        } else {
                            curCam = -2 - sw; // the next press moves on to the camera after the broken one
                            String nm = "CAMERA " + curCam;
                            for (CameraList.Cam cc : cams) if (cc.index() == curCam) nm = cc.name();
                            log.add(EventLog.Kind.GESTURE, nm.toUpperCase() + " WON'T OPEN", t);
                        }
                    }

                    // 6. virtual camera: the same video + effects, but without tracking overlays
                    if (vcamWanted != vcamActive) {
                        vcamActive = vcamWanted;
                        if (vcamActive) { vcam.start(w, h); vcamW = w; vcamH = h; offerVcamSetup(); } else vcam.stop();
                        log.add(EventLog.Kind.GESTURE, vcamActive ? "VIRTUAL CAMERA ON" : "VIRTUAL CAMERA OFF", t);
                    }
                    if (vcam.isOn() && (w != vcamW || h != vcamH)) { // camera switched to another resolution
                        vcam.stop();
                        vcam.start(w, h);
                        vcamW = w;
                        vcamH = h;
                    }
                    if (vcam.isOn()) {
                        BufferedImage clean = toImage(cf);
                        Graphics2D cg = clean.createGraphics();
                        cg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        fx.render(cg);
                        cg.dispose();
                        vcam.send(clean);
                    }

                    msFx = smooth(msFx, (System.nanoTime() - tFx) / 1e6);
                    String timing = !debug ? null : String.format("CAM %.0f  HAND %.0f  FACE %.0f  FX %.0f MS  PALM %.0f%%  |  SHOW %.0f  TRACK %.0f FPS  OVERLAY AGE %.0f MS",
                        msCam, msHand, msFace, msFx, handTracker.palmRunRatio() * 100, fps, trackFps, latency);
                    Hud.Info info = new Hud.Info(fps, latency, hands.size(), gestureLabel(handSlots), t, calm, md == null ? -1 : md.ordinal(), face_on, overlay_on, guideOn, md == null ? "HANDS OFF  /  PICK A GROUP: KEYS 1-4" : md.hint, vcam.status(), ppl, crowd.visible(), timing);
                    shown = new Frame(img, snap, log.snapshot(), info, calm ? 0 : fx.shake()); // img is never touched again
                    SwingUtilities.invokeLater(panel::repaint);
                    statShow++;
                }
                if (STATS && System.nanoTime() - statNs >= 2_000_000_000L) {
                    long n2 = System.nanoTime(), tk = trkCount.get(), cp = capCount.get();
                    double s = (n2 - statNs) / 1e9;
                    System.out.printf("[stats] show=%.1f fps  track=%.1f fps  capture=%.1f fps  overlayAge=%.0f ms  trackMs(hand/face)=%.0f/%.0f  fxMs=%.1f%n",
                        statShow / s, (tk - statTrk) / s, (cp - statCap) / s, latency, msHand, msFace, msFx);
                    statNs = n2; statShow = 0; statTrk = tk; statCap = cp;
                }
                // steady pacing: sleep to the next tick; if we fell far behind, resync instead of bursting
                nextTick += period;
                long wait = nextTick - System.nanoTime();
                if (wait > 0) java.util.concurrent.locks.LockSupport.parkNanos(wait);
                else if (wait < -3 * period) nextTick = System.nanoTime();
            }
            } finally {
                running = false;
                synchronized (frameLock) { frameLock.notifyAll(); }
                for (Thread th : new Thread[] {capThread, trkThread}) {
                    th.interrupt();
                    try { th.join(5000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                    if (th.isAlive()) System.err.println("thread " + th.getName() + " did not stop");
                }
            }
        } catch (RuntimeException e) {
            e.printStackTrace();
            running = false;
        } finally {
            running = false;
            vcam.close();
            music.close();
            if (eyeDiag != null) eyeDiag.close();
        }
    }

    private static boolean isImage(String p) {
        String s = p.toLowerCase();
        return s.endsWith(".png") || s.endsWith(".jpg") || s.endsWith(".jpeg") || s.endsWith(".bmp") || s.endsWith(".webp");
    }

    // ------------------------------------------------------------------ video-layer overlays

    static void drawFace(Graphics2D g, Face f, Snapshot sn, boolean mesh, double t, boolean calm) {
        if (f == null) return;
        double pad = 0.10 * f.bh;
        double x0 = f.bx - pad, y0 = f.by - pad, x1 = f.bx + f.bw + pad, y1 = f.by + f.bh + pad;
        double L = 0.22 * Math.min(x1 - x0, y1 - y0);
        double lw = Math.max(2, f.bh / 110);

        // tracking brackets
        g.setStroke(new BasicStroke((float) lw, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER));
        g.setColor(Theme.alpha(Theme.PRIMARY, 0.95));
        corner(g, x0, y0, L, 1, 1);
        corner(g, x1, y0, L, -1, 1);
        corner(g, x0, y1, L, 1, -1);
        corner(g, x1, y1, L, -1, -1);

        // scan line sweeping over the face
        if (!calm) {
            double ph = (t % 2.6) / 2.6, yy = y0 + (y1 - y0) * (ph < 0.5 ? ph * 2 : 2 - ph * 2);
            g.setPaint(new GradientPaint((float) x0, (float) yy, Theme.alpha(Theme.CYAN, 0), (float) ((x0 + x1) / 2), (float) yy,
                Theme.alpha(Theme.CYAN, 0.75), true));
            g.setStroke(new BasicStroke((float) lw));
            g.draw(new Line2D.Double(x0, yy, x1, yy));
            g.setPaint(null);
        }

        // emotion tag
        double fs = Math.max(14, f.bh * 0.085);
        String tag = Face.EMOTIONS[sn.dominant()] + String.format("  %.0f%%", sn.emotion()[sn.dominant()] * 100);
        g.setFont(Theme.bold(fs));
        double tw = g.getFontMetrics().stringWidth(tag) + fs, th = fs * 1.6;
        double ty = Math.max(y0 - th - 6, 6); // keep the tag on screen when the face is at the top edge
        g.setColor(new Color(13, 17, 23, 215));
        g.fill(new RoundRectangle2D.Double(x0, ty, tw, th, th / 3, th / 3));
        g.setColor(Theme.EMOTION[sn.dominant()]);
        g.drawString(tag, (float) (x0 + fs / 2), (float) (ty + th * 0.72));

        if (!f.hasMesh) return;

        // contours of eyes, brows, lips and face oval
        g.setStroke(new BasicStroke((float) Math.max(1, lw * 0.5), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Theme.alpha(Theme.PRIMARY, 0.55));
        for (int[] loop : new int[][] {MeshIdx.FACE_OVAL, MeshIdx.LIPS, MeshIdx.EYE_R, MeshIdx.EYE_L}) loop(g, f, loop, true);
        for (int[] open : new int[][] {MeshIdx.BROW_R, MeshIdx.BROW_L, MeshIdx.NOSE}) loop(g, f, open, false);

        if (mesh) {
            g.setColor(Theme.alpha(Theme.PRIMARY, 0.45));
            double r = Math.max(1, lw * 0.4);
            for (int i = 0; i < 468; i++) g.fill(new Ellipse2D.Double(f.x[i] - r, f.y[i] - r, 2 * r, 2 * r));
        }

        // irises with gaze rays
        int[][] eyes = {{MeshIdx.IRIS_R, MeshIdx.EYE_R_OUT, MeshIdx.EYE_R_IN}, {MeshIdx.IRIS_L, MeshIdx.EYE_L_OUT, MeshIdx.EYE_L_IN}};
        for (int[] e : eyes) {
            double ir = Math.hypot(f.x[e[0] + 1] - f.x[e[0]], f.y[e[0] + 1] - f.y[e[0]]);
            double ex = (f.x[e[1]] + f.x[e[2]]) / 2, ey = (f.y[e[1]] + f.y[e[2]]) / 2;
            double vx = f.x[e[0]] - ex, vy = f.y[e[0]] - ey;
            double len = Math.hypot(vx, vy);
            g.setColor(Theme.alpha(Theme.CYAN, 0.22));
            g.fill(new Ellipse2D.Double(f.x[e[0]] - ir * 1.9, f.y[e[0]] - ir * 1.9, ir * 3.8, ir * 3.8));
            g.setColor(Theme.CYAN);
            g.setStroke(new BasicStroke((float) Math.max(1.5, lw * 0.8)));
            g.draw(new Ellipse2D.Double(f.x[e[0]] - ir * 1.15, f.y[e[0]] - ir * 1.15, ir * 2.3, ir * 2.3));
            if (len > 0.5) {
                double k = Math.min(6, 0.9 * f.bw / (len * 3));
                g.setColor(Theme.alpha(Theme.CYAN, 0.8));
                g.draw(new Line2D.Double(f.x[e[0]], f.y[e[0]], f.x[e[0]] + vx * k, f.y[e[0]] + vy * k));
            }
        }
    }

    private static void corner(Graphics2D g, double x, double y, double l, int dx, int dy) {
        Path2D.Double p = new Path2D.Double();
        p.moveTo(x, y + dy * l);
        p.lineTo(x, y);
        p.lineTo(x + dx * l, y);
        g.draw(p);
    }

    private static void loop(Graphics2D g, Face f, int[] idx, boolean closed) {
        Path2D.Double p = new Path2D.Double();
        for (int i = 0; i < idx.length; i++) {
            if (i == 0) p.moveTo(f.x[idx[i]], f.y[idx[i]]);
            else p.lineTo(f.x[idx[i]], f.y[idx[i]]);
        }
        if (closed) p.closePath();
        g.draw(p);
    }

    static void drawHands(Graphics2D g, List<Hand> hands) {
        g.setStroke(new BasicStroke(2f));
        for (Hand h : hands) {
            g.setColor(new Color(0, 255, 180, 200));
            for (int[] b : Hand.BONES) g.drawLine((int) h.x[b[0]], (int) h.y[b[0]], (int) h.x[b[1]], (int) h.y[b[1]]);
            g.setColor(Color.WHITE);
            for (int i = 0; i < 21; i++) g.fillOval((int) h.x[i] - 3, (int) h.y[i] - 3, 6, 6);
        }
    }

    /** The built-in virtual camera has to be registered once: ask the user (in the background, never blocking the loop). */
    private void offerVcamSetup() {
        if (!vcam.setupNeeded() || vcamSetupAsked) return;
        vcamSetupAsked = true;
        Thread t = new Thread(() -> {
            for (int i = 0; i < 40 && vcam.status().equals("STARTING"); i++) { // a working fallback needs no setup
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            }
            if (vcam.status().startsWith("ON")) return;
            vcamWanted = false; // the failed start is over; the user presses V again after the setup
            if (VcamSetup.offer(mainFrame)) vcamSetupAsked = false;
        }, "gesturefx-vcam-setup");
        t.setDaemon(true);
        t.start();
    }

    private static BufferedImage toImage(CamFrame f) {
        BufferedImage img = new BufferedImage(f.w(), f.h(), BufferedImage.TYPE_3BYTE_BGR);
        byte[] dst = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
        System.arraycopy(f.bgr(), 0, dst, 0, Math.min(dst.length, f.bgr().length));
        return img;
    }
}
