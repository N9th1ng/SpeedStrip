package app.speedstrip

import app.speedstrip.car.BsdLevel

/**
 * Brightness of one blind-spot edge over time. The blink is driven by plain timer ticks every
 * [HALF_PERIOD_MS], not by an Android animator: animators jump to their end value and stop repeating
 * when the system turns animations off, which would freeze the alarm at its dim phase.
 * Pure Kotlin (unit-tested).
 */
class EdgeBlinker {
    var level: BsdLevel = BsdLevel.NONE
        private set
    private var bright = true

    /** Only the alarm blinks. */
    val blinks: Boolean get() = level == BsdLevel.ALARM

    /** A new level always starts at full brightness. Returns the alpha to show now. */
    fun set(newLevel: BsdLevel): Float {
        level = newLevel
        bright = true
        return alpha()
    }

    /** One blink step. Returns the alpha to show now. */
    fun tick(): Float {
        if (blinks) bright = !bright
        return alpha()
    }

    fun alpha(): Float = when (level) {
        BsdLevel.NONE -> 0f
        BsdLevel.QUIET -> 1f
        BsdLevel.ALARM -> if (bright) 1f else LOW
    }

    companion object {
        /** About 2 Hz: bright and dim for this long each. */
        const val HALF_PERIOD_MS = 250L
        const val LOW = 0.15f
    }
}
