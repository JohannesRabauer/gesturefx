package dev.gesturefx.gesture;

import dev.gesturefx.tracking.Hand;
import java.util.ArrayList;
import java.util.List;

/**
 * Two independent hand "slots", each with its own debounced gesture, so both hands can make gestures at the same time
 * (two thumbs up, two rock-on ...). A hand keeps its slot from frame to frame by proximity.
 */
public final class HandSlots {
    /** Hard maximum: 3 people, 2 hands each. */
    public static final int N = 6;

    public static final class Slot {
        public final GestureStabilizer stab = new GestureStabilizer(0.45, 0.4);
        /** The hand in this slot this frame, or null. */
        public Hand hand;
        /** Instant (undebounced) gesture of the hand this frame. */
        public Gesture raw = Gesture.NONE;
        double lx, ly, age = 99;

        public Gesture active() { return stab.active(); }
    }

    public final Slot[] slots = {new Slot(), new Slot(), new Slot(), new Slot(), new Slot(), new Slot()};
    private int capacity = 2;

    /** Slots in use (2 per person). Extra slots stay empty. */
    public void setCapacity(int n) { capacity = Math.max(1, Math.min(N, n)); }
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
        List<Hand> hs = new ArrayList<>(hands.size() > capacity ? hands.subList(0, capacity) : hands);
        // greedy matching: the closest (slot, hand) pairs first, so a hand keeps its slot from frame to frame
        record Pair(int slot, int hand, double d) {}
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < capacity; i++) {
            if (slots[i].age >= 1.0) continue;
            for (int j = 0; j < hs.size(); j++) {
                pairs.add(new Pair(i, j, Math.hypot(slots[i].lx - hs.get(j).centerX(), slots[i].ly - hs.get(j).centerY())));
            }
        }
        pairs.sort((p, q) -> Double.compare(p.d(), q.d()));
        boolean[] handUsed = new boolean[hs.size()];
        boolean[] slotUsed = new boolean[N];
        for (Pair p : pairs) {
            if (handUsed[p.hand()] || slotUsed[p.slot()]) continue;
            put(slots[p.slot()], hs.get(p.hand()));
            handUsed[p.hand()] = slotUsed[p.slot()] = true;
        }
        for (int j = 0; j < hs.size(); j++) { // new hands take the longest-idle free slot
            if (handUsed[j]) continue;
            int best = -1;
            for (int i = 0; i < capacity; i++) {
                if (!slotUsed[i] && (best < 0 || slots[i].age > slots[best].age)) best = i;
            }
            if (best < 0) break;
            put(slots[best], hs.get(j));
            slotUsed[best] = true;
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
