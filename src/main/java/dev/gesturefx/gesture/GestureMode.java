package dev.gesturefx.gesture;

import static dev.gesturefx.gesture.Gesture.*;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Groups of hand gestures. Only the selected group is recognised, so shapes that look alike never compete across groups,
 * and a sloppy thumb is snapped to the look-alike that the group does allow (a finger gun counts as pointing in HAPPY and
 * DRAW, a thumbs up as a fist in HERO).
 */
public enum GestureMode {
    HAPPY("HAPPY", "POINT = HEARTS  /  I LOVE YOU = HEART RAIN  /  OPEN PALM = RAINBOW  /  THUMBS UP  /  PEACE  /  ROCK ON  /  OK",
        EnumSet.of(THUMBS_UP, PEACE, ROCK, LOVE, POINT, OPEN_PALM, OK_SIGN), Map.of(FINGER_GUN, POINT)),
    HERO("HERO", "FIST = FLAMES  /  FINGER GUN = LASER, STOPS AT FACES  /  TOUCH 2 FINGERTIPS = LIGHTNING  /  ROCK ON = FIREBALL ALONG THE ARM  /  HAND ON HEAD = LASER EYES  /  CLAP = SMASH",
        EnumSet.of(FIST, FINGER_GUN, POINT, ROCK), Map.of(THUMBS_UP, FIST, LOVE, ROCK)),
    DRAW("DRAW", "POINT = WRITE  /  2 FINGERS = ERASE  /  THUMB UP = NEW COLOR  /  BOTH PALMS 3 S = CLEAR",
        EnumSet.of(POINT, PEACE, THUMBS_UP, OPEN_PALM), Map.of(FINGER_GUN, POINT)),
    /** Instruments: the music stage reads finger counts and heights itself; the classifier result is not used. */
    MUSIC("MUSIC", "RIGHT HAND = SYNTH, HEIGHT = NOTE  /  RIGHT FINGERS = CHORD  /  THUMB OUT = ARP  /  TILT = VIBRATO  /  LEFT FINGERS = BEAT, STAYS ON  /  SIDE = STYLE  /  HEIGHT = TEMPO  /  FLICK = FILL  /  FIST = STOP BEAT  /  [T] DEMO",
        EnumSet.of(POINT, PEACE, OPEN_PALM, FIST), Map.of());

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
