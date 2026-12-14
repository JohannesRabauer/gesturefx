package dev.gesturefx.analysis;

import static dev.gesturefx.tracking.MeshIdx.*;

import dev.gesturefx.tracking.Face;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Turns raw face landmarks into stable, human-meaningful signals: blinks, winks, head pose, gaze point,
 * smile / mouth / brow meters and discrete events. Pure geometry + smoothing, fully deterministic.
 */
public final class FaceAnalyzer {
    /** A discrete face event; (x, y) is in frame pixels where it happened. */
    public record Event(String type, String label, double x, double y) {}

    private static final int HEAT_W = 32, HEAT_H = 18;
    private static final int TL_LEN = 150;      // 30 s at 5 Hz
    private static final int EAR_LEN = 120;
    private static final int TRAIL_LEN = 24;
    private static final double GAZE_GAIN_X = Double.parseDouble(System.getProperty("gesturefx.gazeGainX", "60"));
    private static final double GAZE_GAIN_Y = Double.parseDouble(System.getProperty("gesturefx.gazeGainY", "45"));

    // ---- state ----
    private boolean present;
    private final double[] emotion = new double[7];
    private double yaw, pitch, roll;
    private double gazeX = 0.5, gazeY = 0.5, rawYaw, rawPitch, calYaw, calPitch;
    private double eyeGx, eyeGy;
    private double earR, earL, baseR, baseL;
    private boolean closedR, closedL, eyesClosed, baseInit;
    private double closeStart = -1, singleStart = -1;
    private boolean winkFired;
    private int blinkTotal;
    private final Deque<Double> blinkTimes = new ArrayDeque<>();
    private double firstSeen = -1;
    private double mouth, smile, brow, browBase = -1;

    private final float[][] heat = new float[HEAT_H][HEAT_W];
    private final float[][] timeline = new float[TL_LEN][7];
    private int tlCount;
    private final float[] earHist = new float[EAR_LEN];
    private int earCount;
    private final double[][] trail = new double[TRAIL_LEN][2];
    private int trailCount;
    private double sampleTimer;
    private int centerSamples, totalSamples;
    private final boolean[] attention = new boolean[TL_LEN];
    private int attIdx, attCount;

    // event bookkeeping
    private double smileHold, mouthHold, lookAwayHold, emoHold, surpriseHold, browHold;
    private double lastSmileEv = -99, lastSurpriseEv = -99, lastMouthEv = -99, lastBrowEv = -99;
    private boolean browWasUp, lookAwayFired;
    private int pendingEmotion = -1, shownEmotion = -1;

    public FaceAnalyzer() {
        java.util.Arrays.fill(emotion, 1.0 / 7);
    }

    /** Make the current gaze direction the screen centre (key C). */
    public void calibrate() {
        calYaw = rawYaw;
        calPitch = rawPitch;
    }

    /** True while the right/left eye is clearly open (used so laser eyes only fire from open eyes). */
    public boolean rightEyeOpen() { return baseInit && !closedR && earR > baseR * 0.75; }

    public boolean leftEyeOpen() { return baseInit && !closedL && earL > baseL * 0.75; }

    public boolean mouthWide() { return mouthHold > 0.35; }
    public boolean smiling() { return smileHold > 0.6; }
    public double mouth() { return mouth; }
    public double smile() { return smile; }

    /** @return events raised this frame (may be empty). Call once per frame; {@code f} may be null. */
    public List<Event> update(Face f, double dt, double now) {
        List<Event> events = new ArrayList<>();
        present = f != null;
        if (firstSeen < 0) firstSeen = now;
        if (f == null) {
            decayHeat(dt);
            sampleTimer += dt;
            sample(false);
            return events;
        }

        double a = 1 - Math.exp(-dt / 0.25);
        for (int i = 0; i < 7; i++) emotion[i] += (f.emotion[i] - emotion[i]) * a;
        if (!f.hasMesh) return events;

        // ---- face-local axes (roll removed) ----
        double rollRad = Math.atan2(f.y[EYE_L_OUT] - f.y[EYE_R_OUT], f.x[EYE_L_OUT] - f.x[EYE_R_OUT]);
        double rx = Math.cos(rollRad), ry = Math.sin(rollRad), dx = -ry, dy = rx;
        double io = f.dist(EYE_R_OUT, EYE_L_OUT);
        if (io < 1) return events;

        // ---- eyes: aspect ratio, blinks, winks ----
        earR = f.dist(EYE_R_TOP, EYE_R_BOT) / f.dist(EYE_R_OUT, EYE_R_IN);
        earL = f.dist(EYE_L_TOP, EYE_L_BOT) / f.dist(EYE_L_OUT, EYE_L_IN);
        if (!baseInit) { baseR = earR; baseL = earL; baseInit = true; }
        double ab = 1 - Math.exp(-dt / 3.0);
        if (earR > baseR * 0.85) baseR += (earR - baseR) * ab;
        if (earL > baseL * 0.85) baseL += (earL - baseL) * ab;
        closedR = closedR ? earR < baseR * 0.78 : earR < baseR * 0.60;
        closedL = closedL ? earL < baseL * 0.78 : earL < baseL * 0.60;
        boolean bothClosed = closedR && closedL;
        if (bothClosed && !eyesClosed) closeStart = now;
        if (!bothClosed && eyesClosed) {
            double dur = now - closeStart;
            if (dur >= 0.03 && dur <= 0.8) {
                blinkTotal++;
                blinkTimes.addLast(now);
            }
        }
        eyesClosed = bothClosed;
        while (!blinkTimes.isEmpty() && now - blinkTimes.peekFirst() > 60) blinkTimes.removeFirst();

        boolean single = closedR != closedL;
        if (single) {
            if (singleStart < 0) singleStart = now;
            if (!winkFired && now - singleStart > 0.4) {
                winkFired = true;
                int eye = closedR ? IRIS_R : IRIS_L;
                events.add(new Event("WINK", "WINK", f.x[eye], f.y[eye]));
            }
        } else {
            singleStart = -1;
            if (!closedR && !closedL) winkFired = false;
        }

        // ---- head pose from the mesh depth ----
        double d3 = Math.sqrt(sq(f.x[CHEEK_L] - f.x[CHEEK_R]) + sq(f.y[CHEEK_L] - f.y[CHEEK_R]) + sq(f.z[CHEEK_L] - f.z[CHEEK_R]));
        double yawRaw = Math.toDegrees(Math.asin(clamp((f.z[CHEEK_L] - f.z[CHEEK_R]) / d3, -1, 1)));
        double h3 = Math.sqrt(sq(f.x[FOREHEAD] - f.x[CHIN]) + sq(f.y[FOREHEAD] - f.y[CHIN]) + sq(f.z[FOREHEAD] - f.z[CHIN]));
        double pitchRaw = Math.toDegrees(Math.asin(clamp((f.z[FOREHEAD] - f.z[CHIN]) / h3, -1, 1)));
        double ap = 1 - Math.exp(-dt / 0.10);
        yaw += (yawRaw - yaw) * ap;
        pitch += (pitchRaw - pitch) * ap;
        roll += (Math.toDegrees(rollRad) - roll) * ap;

        // ---- gaze: iris position inside each eye socket (face-local coordinates) ----
        if (!eyesClosed) {
            double gxR = irisOffsetU(f, IRIS_R, EYE_R_OUT, EYE_R_IN, rx, ry);
            double gxL = irisOffsetU(f, IRIS_L, EYE_L_OUT, EYE_L_IN, rx, ry);
            double gyR = irisOffsetV(f, IRIS_R, EYE_R_TOP, EYE_R_BOT, EYE_R_OUT, EYE_R_IN, dx, dy);
            double gyL = irisOffsetV(f, IRIS_L, EYE_L_TOP, EYE_L_BOT, EYE_L_OUT, EYE_L_IN, dx, dy);
            double ag = 1 - Math.exp(-dt / 0.08);
            eyeGx += ((gxR + gxL) / 2 - eyeGx) * ag;
            eyeGy += ((gyR + gyL) / 2 - eyeGy) * ag;
        }
        rawYaw = yaw + eyeGx * GAZE_GAIN_X;
        rawPitch = pitch - eyeGy * GAZE_GAIN_Y;
        double tx = clamp(0.5 + (rawYaw - calYaw) / 60.0, 0, 1);
        double ty = clamp(0.5 - (rawPitch - calPitch) / 40.0, 0, 1);
        double agz = 1 - Math.exp(-dt / 0.12);
        gazeX += (tx - gazeX) * agz;
        gazeY += (ty - gazeY) * agz;

        // ---- mouth, smile, brows ----
        double gap = f.dist(LIP_TOP, LIP_BOT) / io;
        double mouthRaw = clamp((gap - 0.02) / 0.25, 0, 1);
        double mw = f.dist(MOUTH_L, MOUTH_R) / io;
        double lipMidV = (v(f, LIP_TOP, dx, dy) + v(f, LIP_BOT, dx, dy)) / 2;
        double cornerV = (v(f, MOUTH_L, dx, dy) + v(f, MOUTH_R, dx, dy)) / 2;
        double lift = (lipMidV - cornerV) / io;
        double smileRaw = clamp((mw - 0.70) / 0.22, 0, 1) * 0.6 + clamp((lift + 0.01) / 0.07, 0, 1) * 0.4;
        double browGap = ((v(f, EYE_R_TOP, dx, dy) - v(f, BROW_R_MID, dx, dy))
            + (v(f, EYE_L_TOP, dx, dy) - v(f, BROW_L_MID, dx, dy))) / 2 / io;
        if (browBase < 0) browBase = browGap;
        if (browGap < browBase * 1.08) browBase += (browGap - browBase) * (1 - Math.exp(-dt / 8.0));
        double browRaw = clamp((browGap / browBase - 1) / 0.22, 0, 1);
        double am = 1 - Math.exp(-dt / 0.08);
        mouth += (mouthRaw - mouth) * am;
        smile += (smileRaw - smile) * am;
        brow += (browRaw - brow) * am;

        // ---- discrete events ----
        double cx = (f.x[EYE_R_OUT] + f.x[EYE_L_OUT]) / 2, cy = (f.y[EYE_R_OUT] + f.y[EYE_L_OUT]) / 2;
        smileHold = smile > 0.68 ? smileHold + dt : 0;
        if (smileHold > 0.9 && now - lastSmileEv > 3) {
            lastSmileEv = now;
            events.add(new Event("SMILE", "BIG SMILE", cx, cy));
        }
        surpriseHold = (mouth > 0.55 && smile < 0.6 && brow > 0.45) ? surpriseHold + dt : 0;
        if (surpriseHold > 0.3 && now - lastSurpriseEv > 2.5) {
            lastSurpriseEv = now;
            events.add(new Event("SURPRISE", "SURPRISE", cx, cy));
        }
        // really open (not just a toothy smile): high threshold, and a smile must not be the reason the lips part
        boolean wideNow = mouthHold > 0 ? mouth > 0.62 && smile < 0.8 : mouth > 0.75 && smile < 0.6;
        mouthHold = wideNow ? mouthHold + dt : 0;
        if (mouthHold > 0.6 && now - lastMouthEv > 4) {
            lastMouthEv = now;
            events.add(new Event("MOUTH", "MOUTH OPEN", f.x[LIP_TOP], f.y[LIP_TOP]));
        }
        browHold = brow > 0.7 ? browHold + dt : 0;
        boolean browUp = browHold > 0.3;
        if (browUp && !browWasUp && now - lastBrowEv > 2) {
            lastBrowEv = now;
            events.add(new Event("BROW", "EYEBROWS UP", cx, cy));
        }
        browWasUp = browUp;

        int dom = dominant();
        if (emotion[dom] > 0.55 && dom != shownEmotion) {
            if (dom == pendingEmotion) emoHold += dt;
            else { pendingEmotion = dom; emoHold = 0; }
            if (emoHold > 1.5) {
                shownEmotion = dom;
                events.add(new Event("EMOTION", "MOOD: " + Face.EMOTIONS[dom], cx, cy));
            }
        } else {
            emoHold = 0;
            pendingEmotion = -1;
        }

        boolean away = Math.abs(gazeX - 0.5) > 0.3 || Math.abs(gazeY - 0.5) > 0.32;
        lookAwayHold = away ? lookAwayHold + dt : 0;
        if (lookAwayHold > 2.5 && !lookAwayFired) {
            lookAwayFired = true;
            events.add(new Event("LOOKAWAY", "LOOKING AWAY", cx, cy));
        }
        if (!away) lookAwayFired = false;

        // ---- sampled histories (5 Hz) and heatmap ----
        decayHeat(dt);
        int hx = (int) clamp(gazeX * HEAT_W, 0, HEAT_W - 1), hy = (int) clamp(gazeY * HEAT_H, 0, HEAT_H - 1);
        for (int j = -1; j <= 1; j++) {
            for (int i = -1; i <= 1; i++) {
                int px = hx + i, py = hy + j;
                if (px < 0 || py < 0 || px >= HEAT_W || py >= HEAT_H) continue;
                heat[py][px] += (float) (dt * ((i == 0 && j == 0) ? 1.0 : 0.35));
            }
        }
        pushEar((float) ((earR + earL) / 2));
        sampleTimer += dt;
        sample(!away);
        return events;
    }

    private void sample(boolean centered) {
        if (sampleTimer < 0.2) return;
        sampleTimer = 0;
        if (tlCount < TL_LEN) {
            for (int i = 0; i < 7; i++) timeline[tlCount][i] = (float) emotion[i];
            tlCount++;
        } else {
            float[] first = timeline[0];
            System.arraycopy(timeline, 1, timeline, 0, TL_LEN - 1);
            timeline[TL_LEN - 1] = first;
            for (int i = 0; i < 7; i++) first[i] = (float) emotion[i];
        }
        attention[attIdx] = present && centered;
        attIdx = (attIdx + 1) % TL_LEN;
        attCount = Math.min(TL_LEN, attCount + 1);
        if (present) {
            trail[trailCount % TRAIL_LEN][0] = gazeX;
            trail[trailCount % TRAIL_LEN][1] = gazeY;
            trailCount++;
        }
    }

    private void pushEar(float v) {
        if (earCount < EAR_LEN) earHist[earCount++] = v;
        else {
            System.arraycopy(earHist, 1, earHist, 0, EAR_LEN - 1);
            earHist[EAR_LEN - 1] = v;
        }
    }

    private void decayHeat(double dt) {
        float k = (float) Math.exp(-dt / 25.0);
        for (float[] row : heat) for (int i = 0; i < row.length; i++) row[i] *= k;
    }

    public int dominant() {
        int best = 0;
        for (int i = 1; i < 7; i++) if (emotion[i] > emotion[best]) best = i;
        return best;
    }

    public Snapshot snapshot(double now) {
        float hm = 0;
        float[][] hc = new float[HEAT_H][];
        for (int j = 0; j < HEAT_H; j++) {
            hc[j] = heat[j].clone();
            for (float v : hc[j]) hm = Math.max(hm, v);
        }
        int n = Math.min(tlCount, TL_LEN);
        float[][] tl = new float[n][];
        for (int i = 0; i < n; i++) tl[i] = timeline[i].clone();
        int att = 0;
        for (int i = 0; i < attCount; i++) if (attention[i]) att++;
        double eyeContact = attCount == 0 ? 0 : (double) att / attCount;
        int tn = Math.min(trailCount, TRAIL_LEN);
        double[][] tr = new double[tn][];
        for (int i = 0; i < tn; i++) {
            int idx = trailCount >= TRAIL_LEN ? (trailCount + i) % TRAIL_LEN : i;
            tr[i] = trail[idx].clone();
        }
        double window = Math.max(5, Math.min(60, now - firstSeen));
        double rate = blinkTimes.size() * 60.0 / window;
        double ear = (earR + earL) / 2;
        return new Snapshot(present, emotion.clone(), dominant(), yaw, pitch, roll, gazeX, gazeY, gazeLabel(),
            eyeContact, tr, eyesClosed, blinkTotal, rate, ear, (baseR + baseL) / 2,
            java.util.Arrays.copyOf(earHist, earCount), mouth, smile, brow, hc, hm, tl);
    }

    private String gazeLabel() {
        if (!present) return "NO FACE";
        double dx = gazeX - 0.5, dy = gazeY - 0.5;
        if (Math.abs(dx) < 0.12 && Math.abs(dy) < 0.14) return "CENTER";
        String v = dy < -0.14 ? "UP" : dy > 0.14 ? "DOWN" : "";
        String h = dx < -0.12 ? "LEFT" : dx > 0.12 ? "RIGHT" : "";
        return (v + (v.isEmpty() || h.isEmpty() ? "" : "-") + h);
    }

    // ---- geometry helpers ----
    private static double u(Face f, int i, double rx, double ry) { return f.x[i] * rx + f.y[i] * ry; }
    private static double v(Face f, int i, double dx, double dy) { return f.x[i] * dx + f.y[i] * dy; }

    private static double irisOffsetU(Face f, int iris, int outer, int inner, double rx, double ry) {
        double uo = u(f, outer, rx, ry), ui = u(f, inner, rx, ry);
        double half = Math.abs(ui - uo) / 2;
        return half < 1e-6 ? 0 : (u(f, iris, rx, ry) - (uo + ui) / 2) / half;
    }

    private static double irisOffsetV(Face f, int iris, int top, int bot, int outer, int inner, double dx, double dy) {
        double half = Math.abs(u(f, inner, dy * -1, dx) - u(f, outer, dy * -1, dx)) / 2; // eye half-width, roll-free
        if (half < 1e-6) half = f.dist(outer, inner) / 2;
        double mid = (v(f, top, dx, dy) + v(f, bot, dx, dy)) / 2;
        return (v(f, iris, dx, dy) - mid) / half;
    }

    private static double sq(double x) { return x * x; }
    private static double clamp(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }
}
