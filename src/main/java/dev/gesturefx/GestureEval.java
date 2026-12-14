package dev.gesturefx;

import static dev.gesturefx.tracking.Hand.*;

import dev.gesturefx.gesture.Gesture;
import dev.gesturefx.gesture.GestureRecognizer;
import dev.gesturefx.tracking.Hand;
import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

/**
 * Camera-free regression test for gesture recognition: a parametric synthetic hand (21 landmarks per gesture, with
 * in-plane rotation, tilt/foreshortening, scale and landmark noise) is classified by the legacy 2D rules and by the
 * current {@link GestureRecognizer}; prints accuracy per gesture and confusion tables.
 * Run: {@code java -cp target/classes dev.gesturefx.GestureEval [samplesPerCell]}.
 * <p>
 * CAVEAT: the hands come from my own simple kinematic model, so this only shows the rules are consistent with that
 * model and how they react to rotation/tilt/noise. It says nothing about real MediaPipe landmarks.
 */
public final class GestureEval {
    static final Gesture[] GESTURES = {Gesture.FIST, Gesture.THUMBS_UP, Gesture.OPEN_PALM, Gesture.PEACE, Gesture.ROCK,
        Gesture.LOVE, Gesture.POINT, Gesture.FINGER_GUN, Gesture.OK_SIGN, Gesture.PINCH};

    // ------------------------------------------------------------------ synthetic hand
    /** Lengths in units of wrist->middle knuckle. */
    static final double[][] MCP = {{-0.28, -0.95}, {0, -1.0}, {0.27, -0.95}, {0.50, -0.82}}; // index..pinky, palm plane
    static final double[][] FLEN = {{0.42, 0.25, 0.21}, {0.46, 0.28, 0.22}, {0.42, 0.26, 0.21}, {0.34, 0.20, 0.18}};

    /** @param jit random joint-angle jitter in degrees */
    static Hand make(Gesture g, double roll, double pitch, double yaw, double scale, double noise, boolean flip,
                     boolean mirror, Random r) {
        double sgn = flip ? 1 : -1; // curl direction in z (toward the camera when the palm faces it)
        boolean[] curled = new boolean[4]; // index, middle, ring, pinky
        boolean thumbOut = false, thumbTucked = false;
        boolean touch = false; // thumb tip meets index tip
        switch (g) {
            case FIST -> { java.util.Arrays.fill(curled, true); thumbTucked = true; }
            case THUMBS_UP -> { java.util.Arrays.fill(curled, true); thumbOut = true; }
            case OPEN_PALM -> thumbOut = r.nextBoolean();
            case PEACE -> { curled[2] = curled[3] = true; thumbTucked = true; }
            case ROCK -> { curled[1] = curled[2] = true; thumbTucked = true; }
            case LOVE -> { curled[1] = curled[2] = true; thumbOut = true; }
            case POINT -> { curled[1] = curled[2] = curled[3] = true; thumbTucked = true; }
            case FINGER_GUN -> { curled[1] = curled[2] = curled[3] = true; thumbOut = true; }
            case OK_SIGN -> { touch = true; }
            case PINCH -> { touch = true; curled[1] = curled[2] = curled[3] = true; }
            default -> throw new IllegalArgumentException();
        }
        double[][] p = new double[21][3];
        p[WRIST] = new double[] {0, 0, 0};
        for (int f = 0; f < 4; f++) {
            double[] base = MCP[f];
            int b = INDEX_MCP + 4 * f;
            p[b] = new double[] {base[0], base[1], 0};
            double[] a; // MCP, PIP, DIP flexion in degrees
            if (touch && f == 0) a = new double[] {35, 50, 25};
            else if (curled[f]) a = new double[] {75, 100, 55};
            else a = new double[] {0, 0, 0};
            double ang = 0, y = base[1], z = 0;
            for (int s = 0; s < 3; s++) {
                ang += Math.toRadians(a[s] + (r.nextGaussian() * 8) * (a[s] > 0 ? 1 : 0.4));
                y -= FLEN[f][s] * Math.cos(ang); // finger direction -y
                z += sgn * FLEN[f][s] * Math.sin(ang);
                // slight natural spread of the fingers away from the middle finger
                double spread = (f - 1) * 0.04 * (s + 1) * (curled[f] ? 0.3 : 1);
                p[b + 1 + s] = new double[] {base[0] + spread, y, z};
            }
        }
        // thumb
        double[] cmc = {-0.30, -0.22, 0};
        p[THUMB_CMC] = cmc;
        double[] L = {0.45, 0.35, 0.30};
        if (touch) {
            double[] tip = p[INDEX_TIP].clone();
            tip[0] += r.nextGaussian() * 0.03;
            tip[1] += r.nextGaussian() * 0.03;
            for (int s = 1; s <= 3; s++) {
                double t = s / 3.0;
                p[THUMB_CMC + s] = new double[] {cmc[0] + (tip[0] - cmc[0]) * t - 0.10 * Math.sin(Math.PI * t),
                    cmc[1] + (tip[1] - cmc[1]) * t, cmc[2] + (tip[2] - cmc[2]) * t};
            }
            p[THUMB_TIP] = tip;
        } else if (thumbOut) {
            // direction in the palm plane, measured from the hand's up axis towards -x (away from the palm)
            double deg = (g == Gesture.THUMBS_UP ? 15 : 45) + r.nextGaussian() * 8;
            double dxr = -Math.sin(Math.toRadians(deg)), dyr = -Math.cos(Math.toRadians(deg));
            double x = cmc[0], y = cmc[1], z = 0;
            for (int s = 0; s < 3; s++) {
                double bend = r.nextGaussian() * 6;
                double c = Math.cos(Math.toRadians(bend)), sn = Math.sin(Math.toRadians(bend));
                double ndx = dxr * c - dyr * sn, ndy = dxr * sn + dyr * c;
                x += L[s] * ndx; y += L[s] * ndy;
                p[THUMB_MCP + s] = new double[] {x, y, z};
            }
        } else { // tucked across the palm, in front of the curled fingers
            double[] tgt = {0.02 + r.nextGaussian() * 0.06, -0.62 + r.nextGaussian() * 0.06, sgn * (0.25 + r.nextGaussian() * 0.05)};
            double[] dir = {tgt[0] - cmc[0], tgt[1] - cmc[1], tgt[2]};
            double n = Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
            double reach = Math.min(1, (L[0] + L[1] + L[2]) * 0.85 / n);
            for (int s = 1; s <= 3; s++) {
                double t = s / 3.0 * reach;
                p[THUMB_CMC + s] = new double[] {cmc[0] + dir[0] * t, cmc[1] + dir[1] * t, cmc[2] + dir[2] * t};
            }
        }
        // global transform: tilt (about x, then y), then in-plane roll, then scale, mirror, noise
        Hand h = new Hand(1f);
        double cp = Math.cos(Math.toRadians(pitch)), sp = Math.sin(Math.toRadians(pitch));
        double cy = Math.cos(Math.toRadians(yaw)), sy = Math.sin(Math.toRadians(yaw));
        double cr = Math.cos(Math.toRadians(roll)), sr = Math.sin(Math.toRadians(roll));
        double[] centre = {p[WRIST][0], (p[WRIST][1] + p[MIDDLE_MCP][1]) / 2, 0};
        double zOff = 0;
        // rotation about the palm centre (as a wrist would turn it), reported relative to the wrist afterwards
        double[][] q = new double[21][3];
        for (int i = 0; i < 21; i++) {
            double x = p[i][0] - centre[0], y = p[i][1] - centre[1], z = p[i][2];
            double y1 = y * cp - z * sp, z1 = y * sp + z * cp;           // about x (pitch)
            double x2 = x * cy + z1 * sy, z2 = -x * sy + z1 * cy;        // about y (yaw)
            double x3 = x2 * cr - y1 * sr, y3 = x2 * sr + y1 * cr;       // about z (roll)
            q[i] = new double[] {mirror ? -x3 : x3, y3, z2};
        }
        double size0 = Math.hypot(q[MIDDLE_MCP][0] - q[WRIST][0], q[MIDDLE_MCP][1] - q[WRIST][1]);
        double px = scale; // pixels per unit
        for (int i = 0; i < 21; i++) {
            double sigma = noise * px;
            h.x[i] = 320 + q[i][0] * px + r.nextGaussian() * sigma;
            h.y[i] = 240 + q[i][1] * px + r.nextGaussian() * sigma;
            h.z[i] = q[i][2] * px + r.nextGaussian() * sigma * 2.5; // depth is the noisiest coordinate
        }
        return h;
    }

    // ------------------------------------------------------------------ legacy classifier (the one before this change)
    static final class Legacy {
        Gesture classify(Hand h) {
            boolean index = ext(h, INDEX_PIP, INDEX_TIP), middle = ext(h, MIDDLE_PIP, MIDDLE_TIP);
            boolean ring = ext(h, RING_PIP, RING_TIP), pinky = ext(h, PINKY_PIP, PINKY_TIP);
            boolean thumb = h.dist(THUMB_TIP, PINKY_MCP) > h.dist(THUMB_IP, PINKY_MCP) * 1.15;
            int four = (index ? 1 : 0) + (middle ? 1 : 0) + (ring ? 1 : 0) + (pinky ? 1 : 0);
            boolean pinch = h.dist(THUMB_TIP, INDEX_TIP) < 0.30 * h.size();
            if (pinch) {
                if (middle && ring && pinky) return Gesture.OK_SIGN;
                if (!middle && !ring && !pinky) return Gesture.PINCH;
            }
            if (four == 0) return thumb && up(h) ? Gesture.THUMBS_UP : Gesture.FIST;
            if (four == 4) return Gesture.OPEN_PALM;
            if (index && middle && !ring && !pinky) return Gesture.PEACE;
            if (index && pinky && !middle && !ring) return thumb ? Gesture.LOVE : Gesture.ROCK;
            if (index && !middle && !ring && !pinky) return thumb ? Gesture.FINGER_GUN : Gesture.POINT;
            return Gesture.NONE;
        }
        static boolean ext(Hand h, int pip, int tip) { return h.dist(WRIST, tip) > h.dist(WRIST, pip) * 1.15; }
        static boolean up(Hand h) {
            double size = h.size();
            double kt = Math.min(Math.min(h.y[INDEX_MCP], h.y[MIDDLE_MCP]), Math.min(h.y[RING_MCP], h.y[PINKY_MCP]));
            return h.y[THUMB_TIP] < kt - 0.25 * size
                && (h.y[THUMB_MCP] - h.y[THUMB_TIP]) > 0.8 * Math.abs(h.x[THUMB_TIP] - h.x[THUMB_MCP]);
        }
    }

    // ------------------------------------------------------------------ evaluation
    static final class Stats {
        final int[][] conf = new int[10][11]; // [true][predicted], last column = NONE/other
        final int[] total = new int[10];
        int ok, n;
        void add(int t, Gesture pred) {
            int c = idx(pred);
            conf[t][c]++; total[t]++; n++;
            if (c == t) ok++;
        }
        double acc() { return n == 0 ? 0 : 100.0 * ok / n; }
        double acc(int t) { return total[t] == 0 ? 0 : 100.0 * conf[t][t] / total[t]; }
    }

    static int idx(Gesture g) {
        for (int i = 0; i < GESTURES.length; i++) if (GESTURES[i] == g) return i;
        return 10;
    }

    /** One scenario: fixed tilt range and noise; rotation 0..360 in 15 degree steps (thumbs up: +-40 around upright). */
    static void scenario(double maxTilt, double noise, int perCell, Stats oldS, Stats newS, long seed) {
        Random r = new Random(seed);
        for (int t = 0; t < GESTURES.length; t++) {
            Gesture g = GESTURES[t];
            for (int rot = 0; rot < 360; rot += 15) {
                double roll = g == Gesture.THUMBS_UP ? ((rot % 60) - 30) : rot; // thumbs up stays near upright
                if (g == Gesture.THUMBS_UP && rot >= 60) continue;
                for (int k = 0; k < perCell; k++) {
                    double pitch = (r.nextDouble() * 2 - 1) * maxTilt, yaw = (r.nextDouble() * 2 - 1) * maxTilt;
                    double scale = 60 + r.nextDouble() * 200;
                    Hand h = make(g, roll, pitch, yaw, scale, noise, r.nextBoolean(), r.nextBoolean(), r);
                    oldS.add(t, new Legacy().classify(h));
                    // a fresh recogniser per sample = no hysteresis help; the stateful path is checked separately
                    newS.add(t, new GestureRecognizer().classify(h));
                }
            }
        }
    }

    static void table(String title, Stats o, Stats n) {
        System.out.printf("%n== %s  (old %.1f%%  new %.1f%%, n=%d)%n", title, o.acc(), n.acc(), n.n);
        System.out.printf("%-12s %7s %7s%n", "gesture", "old", "new");
        for (int t = 0; t < GESTURES.length; t++) {
            System.out.printf("%-12s %6.1f%% %6.1f%%  %s%n", GESTURES[t].label, o.acc(t), n.acc(t),
                n.acc(t) + 0.5 < o.acc(t) ? "<-- new worse" : "");
        }
    }

    static void confusion(String title, Stats s) {
        System.out.printf("%nConfusion (%s), rows = true, columns = predicted, %% of row%n%-12s", title, "");
        for (Gesture g : GESTURES) System.out.printf("%6.6s", g.label.replace(" ", ""));
        System.out.printf("%6s%n", "other");
        for (int t = 0; t < GESTURES.length; t++) {
            System.out.printf("%-12s", GESTURES[t].label);
            for (int c = 0; c < 11; c++) System.out.printf("%6.0f", s.total[t] == 0 ? 0 : 100.0 * s.conf[t][c] / s.total[t]);
            System.out.println();
        }
    }

    /** Stateful path: a hand sequence with noise, count flicker (changes of raw result) old vs new on a static pose. */
    static void flicker(double noise) {
        Random r = new Random(7);
        long oc = 0, nc = 0, frames = 0;
        for (Gesture g : GESTURES) {
            for (int run = 0; run < 20; run++) {
                double roll = g == Gesture.THUMBS_UP ? 0 : r.nextDouble() * 360, pitch = r.nextGaussian() * 15, yaw = r.nextGaussian() * 15;
                boolean flip = r.nextBoolean(), mirror = r.nextBoolean();
                // pose is fixed per run: regenerate with the same seed so only landmark noise differs per frame
                long poseSeed = r.nextLong();
                GestureRecognizer rec = new GestureRecognizer();
                Legacy leg = new Legacy();
                Gesture po = null, pn = null;
                for (int f = 0; f < 60; f++) {
                    Random pr = new Random(poseSeed);
                    Hand h = make(g, roll, pitch, yaw, 150, 0, flip, mirror, pr); // noiseless pose
                    for (int i = 0; i < 21; i++) { // add per-frame noise on top
                        h.x[i] += r.nextGaussian() * noise * 150; h.y[i] += r.nextGaussian() * noise * 150;
                        h.z[i] += r.nextGaussian() * noise * 150 * 2.5;
                    }
                    Gesture a = leg.classify(h), b = rec.classify(h);
                    if (po != null && a != po) oc++;
                    if (pn != null && b != pn) nc++;
                    po = a; pn = b; frames++;
                }
            }
        }
        System.out.printf("noise %.0f%%: raw gesture changes per 100 frames on a held pose: old %.1f  new %.1f%n",
            noise * 100, 100.0 * oc / frames, 100.0 * nc / frames);
    }

    public static void main(String[] args) {
        int per = args.length > 0 ? Integer.parseInt(args[0]) : 8;
        double[] tilts = {0, 25, 50};
        double[] noises = {0, 0.02, 0.04};
        Stats allO = new Stats(), allN = new Stats();
        System.out.println("Synthetic hands (own kinematic model): rotation sweep 15 deg steps, random tilt (pitch+yaw) up to T deg,\n"
            + "landmark noise N (% of hand size; depth noise 2.5x), palm toward/away, left/right, scale 60-260 px. Thumbs up: +-30 deg around upright.");
        System.out.printf("%ntilt/noise grid, accuracy old -> new:%n%-10s", "tilt\\noise");
        for (double nz : noises) System.out.printf("%16s", String.format("N=%.0f%%", nz * 100));
        System.out.println();
        for (double tl : tilts) {
            System.out.printf("T=%-8.0f", tl);
            for (double nz : noises) {
                Stats o = new Stats(), n = new Stats();
                scenario(tl, nz, per, o, n, 42);
                System.out.printf("%16s", String.format("%.1f -> %.1f", o.acc(), n.acc()));
                merge(allO, o); merge(allN, n);
            }
            System.out.println();
        }
        table("all scenarios pooled", allO, allN);
        confusion("old, pooled", allO);
        confusion("new, pooled", allN);
        for (double tl : new double[] {0, 50}) {
            Stats o = new Stats(), n = new Stats();
            scenario(tl, 0.02, per, o, n, 43);
            table("tilt " + tl + " deg, noise 2%", o, n);
        }
        System.out.println();
        flicker(0.02);
        flicker(0.04);
    }

    static void merge(Stats a, Stats b) {
        for (int t = 0; t < 10; t++) {
            for (int c = 0; c < 11; c++) a.conf[t][c] += b.conf[t][c];
            a.total[t] += b.total[t];
        }
        a.ok += b.ok; a.n += b.n;
    }
}
