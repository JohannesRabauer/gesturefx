package dev.gesturefx.analysis;

import java.util.ArrayList;
import java.util.List;

/** Short rolling log of recognised events (gestures, face events). */
public final class EventLog {
    public enum Kind { GESTURE, FACE, EMOTION, GAZE }

    public record Item(Kind kind, String text, double time) {}

    private final List<Item> items = new ArrayList<>();
    private final int max;

    public EventLog(int max) {
        this.max = max;
    }

    public synchronized void add(Kind kind, String text, double now) {
        items.add(0, new Item(kind, text, now));
        while (items.size() > max) items.remove(items.size() - 1);
    }

    public synchronized List<Item> snapshot() {
        return new ArrayList<>(items);
    }
}
