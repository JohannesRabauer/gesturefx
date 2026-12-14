package dev.gesturefx.analysis;

import dev.gesturefx.tracking.Face;
import dev.gesturefx.tracking.OneEuroFilter;
import dev.gesturefx.tracking.Smoothing;
import java.util.ArrayList;
import java.util.List;

/**
 * Up to {@link #MAX} people in front of the camera. Each person keeps their own {@link FaceAnalyzer} (blink baseline,
 * gaze, smile ...) and is followed from frame to frame by face proximity. The HUD dashboard shows the "primary"
 * person: the largest face, with hysteresis so it does not flip between two similar faces.
 */
public final class People {
    public static final int MAX = 3;

    public static final class Person {
        public final FaceAnalyzer analyzer = new FaceAnalyzer();
        /** The face matched to this person this frame, or null. */
        public Face face;
        double cx, cy, w, age = 99;
        private final OneEuroFilter.Bank fx = new OneEuroFilter.Bank(478, Smoothing.FACE_MIN_CUTOFF, Smoothing.FACE_BETA, Smoothing.D_CUTOFF);
        private final OneEuroFilter.Bank fy = new OneEuroFilter.Bank(478, Smoothing.FACE_MIN_CUTOFF, Smoothing.FACE_BETA, Smoothing.D_CUTOFF);
        private final OneEuroFilter.Bank fz = new OneEuroFilter.Bank(478, Smoothing.FACE_MIN_CUTOFF, Smoothing.FACE_BETA, Smoothing.D_CUTOFF);
        private double scale;
    }

    public final Person[] persons = {new Person(), new Person(), new Person()};
    private int primary = 0;

    /** @param faces detected faces, largest first; only the first {@code count} are used */
    public void update(List<Face> faces, int count, double dt) {
        count = Math.max(1, Math.min(MAX, count));
        for (Person p : persons) {
            p.age += dt;
            p.face = null;
        }
        List<Face> fs = new ArrayList<>(faces.size() > count ? faces.subList(0, count) : faces);
        // closest (person, face) pairs first; a person that was seen in the last second keeps their identity
        record Pair(int person, int face, double d) {}
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Person p = persons[i];
            if (p.age >= 1.0) continue;
            for (int j = 0; j < fs.size(); j++) {
                Face f = fs.get(j);
                double d = Math.hypot(p.cx - (f.bx + f.bw / 2), p.cy - (f.by + f.bh / 2));
                if (d < 1.5 * Math.max(p.w, f.bw)) pairs.add(new Pair(i, j, d));
            }
        }
        pairs.sort((a, b) -> Double.compare(a.d(), b.d()));
        boolean[] faceUsed = new boolean[fs.size()];
        boolean[] personUsed = new boolean[MAX];
        for (Pair pr : pairs) {
            if (faceUsed[pr.face()] || personUsed[pr.person()]) continue;
            assign(persons[pr.person()], fs.get(pr.face()), dt);
            faceUsed[pr.face()] = personUsed[pr.person()] = true;
        }
        for (int j = 0; j < fs.size(); j++) { // a new face takes the longest-unseen free person
            if (faceUsed[j]) continue;
            int best = -1;
            for (int i = 0; i < count; i++) {
                if (!personUsed[i] && (best < 0 || persons[i].age > persons[best].age)) best = i;
            }
            if (best < 0) break;
            assign(persons[best], fs.get(j), dt);
            personUsed[best] = true;
        }

        Person cur = persons[primary];
        double bestArea = 0;
        int bestIdx = -1;
        for (int i = 0; i < count; i++) {
            Face f = persons[i].face;
            if (f != null && f.bw * f.bh > bestArea) { bestArea = f.bw * f.bh; bestIdx = i; }
        }
        boolean curOk = primary < count && cur.face != null && cur.face.bw * cur.face.bh * 1.3 >= bestArea;
        if (!curOk && bestIdx >= 0) primary = bestIdx;
    }

    /** Smooths the mesh in place (per person); filters restart when the person was unseen for a while or the face jumped. */
    private static void smooth(Person p, Face f, double dt) {
        if (!Smoothing.ENABLED || !f.hasMesh) {
            p.scale = 0; // no continuity through frames without a mesh
            return;
        }
        double width = Math.max(1, f.dist(234, 454)); // cheek to cheek
        boolean fresh = p.age > 0.25 || p.scale <= 0
            || Math.hypot(p.cx - (f.bx + f.bw / 2), p.cy - (f.by + f.bh / 2)) > 0.75 * Math.max(width, p.scale);
        if (fresh) {
            p.fx.reset(); p.fy.reset(); p.fz.reset();
            p.scale = width;
        } else {
            p.scale += 0.2 * (width - p.scale);
        }
        p.fx.apply(f.x, dt, p.scale);
        p.fy.apply(f.y, dt, p.scale);
        p.fz.apply(f.z, dt, p.scale);
    }

    private static void assign(Person p, Face f, double dt) {
        smooth(p, f, dt); // before the identity state below is overwritten
        p.face = f;
        p.cx = f.bx + f.bw / 2;
        p.cy = f.by + f.bh / 2;
        p.w = f.bw;
        p.age = 0;
    }

    public Person primary() {
        return persons[primary];
    }

    public int primaryIndex() {
        return primary;
    }

    /** How many people have a face this frame. */
    public int visible() {
        int n = 0;
        for (Person p : persons) if (p.face != null) n++;
        return n;
    }
}
