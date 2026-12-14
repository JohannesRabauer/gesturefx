package dev.gesturefx.gesture;

public enum Gesture {
    NONE("-"),
    THUMBS_UP("Thumbs up"),
    PEACE("Peace"),
    OPEN_PALM("Open palm"),
    FIST("Fist"),
    ROCK("Rock on"),
    POINT("Pointing"),
    OK_SIGN("OK sign"),
    LOVE("I love you"),
    PINCH("Pinch / draw"),
    FINGER_GUN("Finger gun");

    public final String label;

    Gesture(String label) {
        this.label = label;
    }
}
