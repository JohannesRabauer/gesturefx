package dev.gesturefx.fx;

import dev.gesturefx.tracking.Hand;
import java.util.Random;

/** Everything an effect needs for one frame. */
public record EffectContext(double dt, int width, int height, Hand hand, boolean justActivated,
                            double heldSeconds, ParticleSystem particles, Random rnd) {}
