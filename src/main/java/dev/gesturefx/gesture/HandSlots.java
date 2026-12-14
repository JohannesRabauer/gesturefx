package dev.gesturefx.gesture;

import dev.gesturefx.tracking.Hand;
import java.util.ArrayList;
import java.util.List;

/**
 * Two independent hand "slots", each with its own debounced gesture, so both hands can make gestures at the same time
 * (two thumbs up, two rock-on ...). A hand keeps its slot from frame to frame by proximity.
 */
public final class HandSlots {
    public static final int N = 2;

    public static final class Slot {
        public final GestureStabilizer stab = new GestureStabilizer(0.45, 0.4);
        /** The hand in this slot this frame, or null. */
        public Hand hand;
        /** Instant (undebounced) gesture of the hand this frame. */
        public Gesture raw = Gesture.NONE;
        double lx, ly, age = 99;

        public Gesture active() { return stab.active(); }
    }

    public final Slot[] slots = {new Slot(), new Slot()};
    private final GestureRecognizer recognizer = new GestureRecognizer();

    public void update(List<Hand> hands, double dt) {
        update(hands, dt, null);
    }

    /** @param mode the selected gesture group; only its gestures are recognised (null = no filter) */
    public void update(List<Hand> hands, double dt, GestureMode mode) {
        for (Slot s : slots) {
            s.age += dt;
            s.hand = null;
        }
        List<Hand> hs = new ArrayList<>(hands.size() > N ? hands.subList(0, N) : hands);
        hs.sort((a, b) -> Double.compare(a.centerX(), b.centerX()));
        if (hs.size() == 1) {
            Hand h = hs.get(0);
            int best = -1;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < N; i++) {
                if (slots[i].age < 1.0) {
                    double d = Math.hypot(slots[i].lx - h.centerX(), slots[i].ly - h.centerY());
                    if (d < bd) { bd = d; best = i; }
                }
            }
            if (best < 0) best = slots[0].age >= slots[1].age ? 0 : 1;
            put(slots[best], h);
        } else if (hs.size() == 2) {
            double straight = cost(slots[0], hs.get(0)) + cost(slots[1], hs.get(1));
            double swapped = cost(slots[0], hs.get(1)) + cost(slots[1], hs.get(0));
            boolean swap = swapped < straight;
            put(slots[0], hs.get(swap ? 1 : 0));
            put(slots[1], hs.get(swap ? 0 : 1));
        }
        for (Slot s : slots) {
            Gesture r = s.hand == null ? Gesture.NONE : recognizer.classify(s.hand);
            s.raw = mode == null ? r : mode.filter(r);
            s.stab.update(s.raw, dt);
        }
    }

    private static double cost(Slot s, Hand h) {
        return s.age < 1.0 ? Math.hypot(s.lx - h.centerX(), s.ly - h.centerY()) : 0;
    }

    private static void put(Slot s, Hand h) {
        s.hand = h;
        s.lx = h.centerX();
        s.ly = h.centerY();
        s.age = 0;
    }

    /** The first slot whose debounced gesture is {@code g} and whose hand is visible, else null. */
    public Slot with(Gesture g) {
        for (Slot s : slots) {
            if (s.hand != null && s.active() == g) return s;
        }
        return null;
    }
}
