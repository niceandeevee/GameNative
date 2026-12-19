package com.winlator.widget;

/**
 * Turns scroll axis values into whole wheel steps. Mice report whole steps (1.0 per notch); a captured
 * touchpad reports small fractional values per event, which on their own never reach a whole step.
 * The remainder is carried to the next event and dropped when the direction changes.
 */
final class WheelScrollAccumulator {
    private float remainder;

    /** Adds {@code value} and returns the whole steps it completes (signed; 0 when none). */
    int add(float value) {
        if (Float.isNaN(value) || value == 0.0f) return 0;
        if ((value > 0.0f) != (remainder > 0.0f) && remainder != 0.0f) remainder = 0.0f;
        remainder += value;
        int steps = (int) remainder;
        remainder -= steps;
        return steps;
    }

    void reset() {
        remainder = 0.0f;
    }
}
