package app.speedstrip.car

/**
 * Blind-spot warning level of one side, from the car's LCA signal (checked on the Han, 29.11):
 * 1 = a car in the blind spot (mirror lamp lit), 2 = a car there and the turn signal toward it
 * (lamp blinks, the car chimes). Anything else, failed reads included, shows nothing.
 */
enum class BsdLevel {
    NONE, QUIET, ALARM;

    companion object {
        fun fromRaw(value: String?): BsdLevel = when (value?.trim()) {
            "1" -> QUIET
            "2" -> ALARM
            else -> NONE
        }
    }
}

data class BsdSides(val left: BsdLevel, val right: BsdLevel) {
    companion object {
        val OFF = BsdSides(BsdLevel.NONE, BsdLevel.NONE)
    }
}

/**
 * The latest blind-spot levels reported by the speed helper. Reads as [BsdSides.OFF] once the helper
 * has been silent for [staleAfterMs], so a warning never stays lit after the data stops.
 * Written by the speed reader thread, read on the main thread.
 */
class BlindSpotTracker(private val staleAfterMs: Long = STALE_MS) {
    @Volatile private var left = BsdLevel.NONE
    @Volatile private var right = BsdLevel.NONE
    @Volatile private var aliveAt = 0L

    /** Any line from the helper: the stream is alive. */
    fun onLine(nowMs: Long) {
        aliveAt = nowMs
    }

    /** A signal value from the helper. Returns true when one side's level changed. */
    fun onSignal(key: String, value: String): Boolean {
        val level = BsdLevel.fromRaw(value)
        return when (key) {
            KEY_LEFT -> (left != level).also { left = level }
            KEY_RIGHT -> (right != level).also { right = level }
            else -> false
        }
    }

    fun current(nowMs: Long): BsdSides =
        if (nowMs - aliveAt > staleAfterMs) BsdSides.OFF else BsdSides(left, right)

    fun reset() {
        left = BsdLevel.NONE
        right = BsdLevel.NONE
        aliveAt = 0L
    }

    companion object {
        const val STALE_MS = 1_500L
        const val KEY_LEFT = "LCA_L"
        const val KEY_RIGHT = "LCA_R"
    }
}
