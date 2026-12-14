package dev.gesturefx;

import static org.bytedeco.opencv.global.opencv_core.flip;
import static org.bytedeco.opencv.global.opencv_videoio.CAP_DSHOW;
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
import dev.gesturefx.gesture.GestureMode;
import dev.gesturefx.output.VirtualCamera;
import dev.gesturefx.gesture.HandSlots;
import dev.gesturefx.gesture.SaberTracker;
import dev.gesturefx.tracking.ObjectDetector;
import dev.gesturefx.tracking.ObjectWatcher;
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
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_videoio.VideoCapture;

/**
 * GestureFX: live webcam, local hand + face tracking, deterministic gesture / face rules,
 * particle effects and a real-time analytics HUD.
 * Usage: App [cameraIndex] [modelDir]   Keys: D mesh + timing, H hud, C calibrate gaze, M calm mode, Esc quit
 */
public final class App {
    /** Everything the UI thread needs to paint one frame. */
    private record Frame(BufferedImage image, Snapshot snapshot, List<EventLog.Item> events, Hud.Info info, double shake) {}

    private volatile Frame shown;
    private volatile boolean running = true;
    private volatile boolean debug = false;
    private volatile GestureMode mode = GestureMode.CHEER; // selected hand-gesture group; null = hands off
    private volatile int people = 1;           // key P: how many people are in front of the camera (1-3)
    private volatile boolean faceOn = true;    // face effects and face events (the dashboard always analyses the face)
    // ---- laser aim: the finger gun points where the beams go. Heavily smoothed; never uses the (noisy) gaze.
    private final double[] aimXs = {Double.NaN, Double.NaN, Double.NaN}, aimYs = new double[3];

    private double[] laserAim(int p, Hand gun, double dt, int w, int h) {
        if (Double.isNaN(aimXs[p])) { aimXs[p] = w / 2.0; aimYs[p] = h * 0.4; }
        if (gun != null) {
            double ox = gun.x[Hand.INDEX_TIP], oy = gun.y[Hand.INDEX_TIP];
            // finger direction from two joint pairs; averaging halves the landmark jitter
            double dx = (gun.x[Hand.INDEX_TIP] - gun.x[Hand.INDEX_MCP]) + (gun.x[Hand.INDEX_DIP] - gun.x[Hand.INDEX_MCP]) * 1.0;
            double dy = (gun.y[Hand.INDEX_TIP] - gun.y[Hand.INDEX_MCP]) + (gun.y[Hand.INDEX_DIP] - gun.y[Hand.INDEX_MCP]) * 1.0;
            double len = Math.hypot(dx, dy);
            if (len > 0.7 * gun.size()) { // pointing across the image, not straight at the camera
                dx /= len;
                dy /= len;
                double dist = 0.4 * Math.hypot(w, h), k = 1;
                double tx = ox + dx * dist, ty = oy + dy * dist;
                if (tx < 0) k = Math.min(k, ox / (ox - tx));
                if (tx > w) k = Math.min(k, (w - ox) / (tx - ox));
                if (ty < 0) k = Math.min(k, oy / (oy - ty));
                if (ty > h) k = Math.min(k, (h - oy) / (ty - oy));
                tx = ox + (tx - ox) * k;
                ty = oy + (ty - oy) * k;
                if (Math.hypot(tx - aimXs[p], ty - aimYs[p]) > 14) { // dead zone: ignore tiny wobbles
                    double a = 1 - Math.exp(-dt / 0.16);
                    aimXs[p] += (tx - aimXs[p]) * a;
                    aimYs[p] += (ty - aimYs[p]) * a;
                }
            }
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

    private String lastSaberLog = "", lastSaberLogKey = "";
    private final VirtualCamera vcam = new VirtualCamera();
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

    private void loop(int camera, Path modelDir, JPanel panel) {
        HandSlots handSlots = new HandSlots();
        ClapDetector clap = new ClapDetector();
        People crowd = new People();
        final EyeDiag eyeDiag = EyeDiag.openIfEnabled(); // null unless -Dgesturefx.eyeLog=true
        EventLog log = new EventLog(12);
        EffectManager fx = new EffectManager();
        SaberTracker saberTracker = new SaberTracker();
        ExecutorService pool = Executors.newFixedThreadPool(2);

        try (HandTracker handTracker = new HandTracker(modelDir, 2);
             FaceTracker faceTracker = new FaceTracker(modelDir);
             ObjectWatcher watcher = ObjectWatcher.create(modelDir); // null if the model file is absent
             VideoCapture cap = new VideoCapture(camera, CAP_DSHOW)) {
            if (!cap.isOpened()) {
                System.err.println("Cannot open camera " + camera);
                running = false;
                return;
            }
            cap.set(CAP_PROP_FRAME_WIDTH, 1280);
            cap.set(CAP_PROP_FRAME_HEIGHT, 720);

            long t0 = System.nanoTime(), last = t0;
            double fps = 0, latency = 0;
            long frameNo = 0;
            Gesture[] lastLogged = new Gesture[HandSlots.N];
            java.util.Arrays.fill(lastLogged, Gesture.NONE);
            int lastPeople = 1;
            boolean wasSaber = false, wasLaser = false, clearLatched = false, vcamActive = false;
            double clearHold = 0;
            double[] penGrace = new double[HandSlots.N];
            GestureMode lastMode = GestureMode.CHEER;
            List<ObjectDetector.Det> dets = List.of();
            double msCam = 0, msHand = 0, msFace = 0, msFx = 0; // smoothed per-stage timings, shown in debug (D)
            final long[] stageNs = new long[2]; // [0] hand, [1] face: written by the pool threads, read after get()
            while (running) {
                try (PointerScope scope = new PointerScope()) {
                    Mat bgr = new Mat();
                    long tCam = System.nanoTime();
                    if (!cap.read(bgr) || bgr.empty()) continue;
                    msCam = smooth(msCam, (System.nanoTime() - tCam) / 1e6);
                    flip(bgr, bgr, 1); // selfie view

                    long now = System.nanoTime();
                    if (!guideTouched && (now - t0) / 1e9 > 25) { guideOn = false; guideTouched = true; }
                    double dt = Math.min(0.1, (now - last) / 1e9);
                    double t = (now - t0) / 1e9;
                    last = now;
                    fps = fps == 0 ? 1 / dt : fps * 0.9 + (1 / dt) * 0.1;

                    // 1. perception: hands and face in parallel
                    final boolean withEmotion = frameNo++ % 2 == 0;
                    final GestureMode md = mode;
                    final boolean hands_on = md != null, face_on = faceOn, overlay_on = overlayOn;
                    final int ppl = people;
                    if (ppl != lastPeople) {
                        handTracker.setMaxHands(2 * ppl);
                        handSlots.setCapacity(2 * ppl);
                        log.add(EventLog.Kind.GESTURE, "PEOPLE: " + ppl, t);
                        lastPeople = ppl;
                    }
                    if (md != lastMode) { // switching groups: start clean and say so
                        saberTracker.reset();
                        fx.penOff();
                        log.add(EventLog.Kind.GESTURE, md == null ? "HANDS OFF" : "GROUP: " + md.label, t);
                        lastMode = md;
                    }
                    Future<List<Hand>> fh = hands_on ? pool.submit(() -> {
                        long a = System.nanoTime();
                        List<Hand> r = handTracker.detect(bgr);
                        stageNs[0] = System.nanoTime() - a;
                        return r;
                    }) : null;
                    stageNs[0] = 0;
                    Future<List<Face>> ff = pool.submit(() -> {
                        long a = System.nanoTime();
                        List<Face> r = faceTracker.detectAll(bgr, withEmotion, ppl);
                        stageNs[1] = System.nanoTime() - a;
                        return r;
                    });
                    List<Hand> hands;
                    List<Face> faces;
                    try {
                        hands = fh == null ? List.of() : fh.get();
                        faces = ff.get();
                    } catch (ExecutionException e) {
                        throw new RuntimeException(e.getCause());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    msHand = smooth(msHand, stageNs[0] / 1e6);
                    msFace = smooth(msFace, stageNs[1] / 1e6);
                    long tFx = System.nanoTime();
                    latency = latency == 0 ? (System.nanoTime() - now) / 1e6 : latency * 0.9 + (System.nanoTime() - now) / 1e5 * 0.1;

                    // 2. hand gestures: each hand has its own slot, so both hands can gesture at once
                    handSlots.update(hands_on ? hands : List.of(), dt, md);
                    if (hands_on) hands = handSlots.smoothedHands(); // clap, saber and the overlay use what the gestures use
                    for (int i = 0; i < HandSlots.N; i++) {
                        HandSlots.Slot sl = handSlots.slots[i];
                        if (sl.stab.justActivated() && sl.active() != lastLogged[i]) log.add(EventLog.Kind.GESTURE, sl.active().label, t);
                        lastLogged[i] = sl.active();
                    }

                    // 3. face analysis: one analyzer per person; the dashboard follows the primary (largest) face
                    crowd.update(faces, ppl, dt);
                    if (calibrate) {
                        crowd.primary().analyzer.calibrate();
                        calibrate = false;
                        log.add(EventLog.Kind.GAZE, "GAZE CALIBRATED", t);
                    }
                    @SuppressWarnings("unchecked")
                    List<FaceAnalyzer.Event>[] eventsOf = new List[People.MAX];
                    for (int i = 0; i < People.MAX; i++) {
                        People.Person pr = crowd.persons[i];
                        List<FaceAnalyzer.Event> ev = i < ppl ? pr.analyzer.update(pr.face, dt, t) : List.of();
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
                    final FaceAnalyzer analyzer = crowd.primary().analyzer;
                    final Face face = crowd.primary().face;
                    final List<FaceAnalyzer.Event> faceEvents = eventsOf[crowd.primaryIndex()];

                    // 4. effects
                    BufferedImage img = toImage(bgr);
                    int w = img.getWidth(), h = img.getHeight();
                    final double faceLuma = eyeDiag != null ? EyeDiag.faceLuma(img, face) : 0; // before anything is drawn
                    Snapshot snap = analyzer.snapshot(t);
                    double[] c = md == GestureMode.CHEER ? clap.update(hands, t) : null;
                    if (c != null) {
                        fx.clap(c[0], c[1], w, h);
                        log.add(EventLog.Kind.GESTURE, "CLAP", t);
                    }

                    // DRAW group: point = write, two fingers = erase, thumbs up = next colour, both palms 3 s = clear
                    if (md == GestureMode.DRAW) {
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
                                fx.inkDraw(i, hd.x[Hand.INDEX_TIP], hd.y[Hand.INDEX_TIP], w, h);
                                penGrace[i] = 0.12;
                            } else if (penGrace[i] > 0) { // a flickering frame: keep the stroke open for a moment
                                penGrace[i] -= dt;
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
                            clearHold += dt;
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
                            clearHold = Math.max(0, clearHold - dt * 2);
                        }
                    } else {
                        clearHold = 0;
                    }
                    if (md == GestureMode.CHEER || md == GestureMode.MAGIC) {
                        for (int i = 0; i < HandSlots.N; i++) {
                            HandSlots.Slot sl = handSlots.slots[i];
                            fx.hand(i, dt, w, h, sl.active(), sl.hand, sl.stab.justActivated(), sl.stab.heldSeconds());
                        }
                    }
                    if (face_on && md != GestureMode.HERO) {
                        for (int i = 0; i < People.MAX; i++) fx.updateFace(crowd.persons[i].face, crowd.persons[i].analyzer, eventsOf[i], dt, w, h);
                    }

                    // laser eyes: each finger gun belongs to the nearest person; aimed along the finger, fired only from open eyes
                    Hand[] gunOf = new Hand[People.MAX];
                    if (md == GestureMode.HERO) {
                        for (HandSlots.Slot sl : handSlots.slots) {
                            if (sl.hand == null || sl.active() != Gesture.FINGER_GUN) continue;
                            int best = -1;
                            double bd = Double.MAX_VALUE;
                            for (int i = 0; i < People.MAX; i++) {
                                Face pf = crowd.persons[i].face;
                                if (pf == null || gunOf[i] != null) continue;
                                double d = Math.hypot(sl.hand.centerX() - (pf.bx + pf.bw / 2), sl.hand.centerY() - (pf.by + pf.bh / 2));
                                if (d < bd) { bd = d; best = i; }
                            }
                            if (best >= 0) gunOf[best] = sl.hand;
                        }
                    }
                    boolean laserWanted = false;
                    for (int i = 0; i < People.MAX; i++) {
                        People.Person pr = crowd.persons[i];
                        boolean want = hands_on && gunOf[i] != null;
                        laserWanted |= want;
                        double[] aim = laserAim(i, gunOf[i], dt, w, h);
                        fx.updateLaser(i, want, pr.face, new boolean[] {pr.analyzer.rightEyeOpen(), pr.analyzer.leftEyeOpen()}, aim[0], aim[1], dt, w, h);
                    }
                    fx.step(dt);
                    if (fx.laserOn() != wasLaser && laserWanted) log.add(EventLog.Kind.GESTURE, "LASER EYES", t);
                    wasLaser = fx.laserOn();

                    // lightsaber: grip + a detected hand-holdable object (object detector runs on its own thread)
                    boolean hero = md == GestureMode.HERO; // saber + object detector only run in the HERO group
                    if (hero && watcher != null && !hands.isEmpty()) watcher.offer(bgr, hands);
                    dets = hero && watcher != null && watcher.ageSeconds() < 1.0 ? watcher.latest() : List.of();
                    SaberTracker.State saberState = hero ? saberTracker.update(hands, dets, dt) : SaberTracker.State.OFF;
                    String sst = saberTracker.status() + " | hands=" + hands.size() + " objs=" + dets.size()
                        + (watcher != null ? " lastDetMs=" + watcher.lastCostMs() + " age=" + String.format("%.1f", watcher.ageSeconds()) : " NO-WATCHER");
                    if (hero && !sst.equals(lastSaberLog) && !sst.replaceAll("[0-9.]+", "#").equals(lastSaberLogKey)) {
                        System.out.println("[saber] " + sst);
                    }
                    lastSaberLog = sst; lastSaberLogKey = sst.replaceAll("[0-9.]+", "#");
                    fx.updateSaber(saberState, dt);
                    if (saberState.active() != wasSaber) log.add(EventLog.Kind.GESTURE, saberState.active() ? "LIGHTSABER ON" : "LIGHTSABER OFF", t);
                    wasSaber = saberState.active();
                    if (eyeDiag != null) {
                        StringBuilder ev = new StringBuilder();
                        for (FaceAnalyzer.Event e : faceEvents) ev.append(ev.length() == 0 ? "" : "+").append(e.type());
                        eyeDiag.row(t, md == null ? "OFF" : md.name(), face, snap, hands,
                            fx.particleCount() > 0 || fx.laserOn() || fx.saberOn(), fx.particleCount(),
                            fx.laserOn(), fx.saberOn(), ev.length() == 0 ? "-" : ev.toString(), faceLuma);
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
                    if (overlay_on) {
                        drawHands(g2, hands);
                        if (hands_on) drawObjects(g2, dets, saberState.active());
                    }
                    g2.dispose();

                    // 6. virtual camera: the same video + effects, but without tracking overlays
                    if (vcamWanted != vcamActive) {
                        vcamActive = vcamWanted;
                        if (vcamActive) vcam.start(w, h); else vcam.stop();
                        log.add(EventLog.Kind.GESTURE, vcamActive ? "VIRTUAL CAMERA ON" : "VIRTUAL CAMERA OFF", t);
                    }
                    if (vcam.isOn()) {
                        BufferedImage clean = toImage(bgr);
                        Graphics2D cg = clean.createGraphics();
                        cg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        fx.render(cg);
                        cg.dispose();
                        vcam.send(clean);
                    }

                    msFx = smooth(msFx, (System.nanoTime() - tFx) / 1e6);
                    String timing = !debug ? null : String.format("CAM %.0f  HAND %.0f  FACE %.0f  FX %.0f MS  PALM %.0f%%",
                        msCam, msHand, msFace, msFx, handTracker.palmRunRatio() * 100);
                    Hud.Info info = new Hud.Info(fps, latency, hands.size(), gestureLabel(handSlots), t, calm, md == null ? -1 : md.ordinal(), face_on, overlay_on, guideOn, saberTracker.status(), saberState.active(), md == null ? "HANDS OFF  /  PICK A GROUP: KEYS 1-4" : md.hint, vcam.status(), ppl, crowd.visible(), timing);
                    shown = new Frame(img, snap, log.snapshot(), info, calm ? 0 : fx.shake());
                    SwingUtilities.invokeLater(panel::repaint);
                }
            }
        } catch (RuntimeException e) {
            e.printStackTrace();
            running = false;
        } finally {
            pool.shutdownNow();
            vcam.close();
            if (eyeDiag != null) eyeDiag.close();
        }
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

    /** Thin boxes around detected hand-holdable objects, so it is visible what the saber logic is looking at. */
    static void drawObjects(Graphics2D g, List<ObjectDetector.Det> dets, boolean saberOn) {
        for (ObjectDetector.Det d : dets) {
            g.setColor(Theme.alpha(saberOn ? Theme.PRIMARY : Theme.CYAN, 0.8));
            g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] {8, 6}, 0));
            g.draw(new RoundRectangle2D.Double(d.x1(), d.y1(), d.w(), d.h(), 8, 8));
            g.setFont(Theme.bold(14));
            String t = String.format("%s %.0f%%", d.label(), d.score() * 100);
            g.setColor(new Color(13, 17, 23, 215));
            double tw = g.getFontMetrics().stringWidth(t) + 12;
            g.fill(new RoundRectangle2D.Double(d.x1(), Math.max(0, d.y1() - 22), tw, 20, 6, 6));
            g.setColor(Theme.FG);
            g.drawString(t, (float) (d.x1() + 6), (float) Math.max(15, d.y1() - 7));
        }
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

    private static BufferedImage toImage(Mat bgr) {
        BufferedImage img = new BufferedImage(bgr.cols(), bgr.rows(), BufferedImage.TYPE_3BYTE_BGR);
        byte[] dst = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
        bgr.data().get(dst, 0, Math.min(dst.length, (int) (bgr.total() * bgr.channels())));
        return img;
    }
}
