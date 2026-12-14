package dev.gesturefx.fx;

import dev.gesturefx.gesture.Gesture;

/** A visual effect bound to one gesture. Add a new class + register it in EffectManager to add a gesture. */
public interface Effect {
    Gesture trigger();

    /** Called every frame while the gesture is active. */
    void update(EffectContext ctx);
}
