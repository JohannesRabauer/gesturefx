package dev.gesturefx.gesture;

import static dev.gesturefx.gesture.Gesture.*;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Groups of hand gestures. Only the selected group is recognised, so shapes that differ only slightly (differing only
 * by the thumb: fist / thumbs-up, rock-on / I-love-you, pointing / finger gun) never compete: each look-alike pair is
 * split across groups, and a sloppy thumb is snapped to the look-alike that the group does allow.
 */
public enum GestureMode {
    CHEER("CHEER", "THUMBS UP  /  PEACE  /  ROCK ON  /  OPEN PALM  /  CLAP",
        EnumSet.of(THUMBS_UP, PEACE, ROCK, OPEN_PALM), Map.of(LOVE, ROCK)),
    MAGIC("MAGIC", "FIST  /  I LOVE YOU  /  POINTING  /  OK SIGN",
        EnumSet.of(FIST, LOVE, POINT, OK_SIGN), Map.of(THUMBS_UP, FIST, ROCK, LOVE, FINGER_GUN, POINT)),
    HERO("HERO", "FINGER GUN = LASER EYES  /  HOLD AN OBJECT = LIGHTSABER",
        EnumSet.of(FINGER_GUN), Map.of(POINT, FINGER_GUN)),
    DRAW("DRAW", "POINT = WRITE  /  2 FINGERS = ERASE  /  THUMB UP = NEW COLOR  /  BOTH PALMS 3 S = CLEAR",
        EnumSet.of(POINT, PEACE, THUMBS_UP, OPEN_PALM), Map.of(FINGER_GUN, POINT));

    public final String label, hint;
    private final Set<Gesture> allowed;
    private final Map<Gesture, Gesture> remap;

    GestureMode(String label, String hint, Set<Gesture> allowed, Map<Gesture, Gesture> remap) {
        this.label = label;
        this.hint = hint;
        this.allowed = allowed;
        this.remap = remap;
    }

    /** What a raw classifier result counts as in this group: the look-alike it allows, or NONE. */
    public Gesture filter(Gesture raw) {
        Gesture g = remap.getOrDefault(raw, raw);
        return allowed.contains(g) ? g : Gesture.NONE;
    }

    public boolean allows(Gesture g) {
        return allowed.contains(g);
    }
}
