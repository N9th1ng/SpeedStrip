package app.speedstrip

import kotlin.math.abs
import kotlin.math.roundToInt

enum class Zone { NORMAL, WARNING, CRITICAL }

/**
 * Speed thresholds (km/h) and ARGB colors of the strip.
 * Pure Kotlin (no Android classes) so the logic is unit-tested on the PC.
 */
data class StripConfig(
    val limitKmh: Int = DEFAULT_LIMIT,
    val criticalKmh: Int = DEFAULT_CRITICAL,
    val normalColor: Int = DEFAULT_NORMAL_COLOR,
    val warningColor: Int = DEFAULT_WARNING_COLOR,
    val criticalColor: Int = DEFAULT_CRITICAL_COLOR,
) {
    /**
     * speed < limit -> NORMAL, limit <= speed < critical -> WARNING, speed >= critical -> CRITICAL.
     * The speed is rounded to whole km/h first, i.e. compared like the number on the speedometer.
     */
    fun zoneFor(speedKmh: Float): Zone {
        val shown = if (speedKmh.isNaN()) 0 else abs(speedKmh).roundToInt()
        return when {
            shown >= criticalKmh -> Zone.CRITICAL
            shown >= limitKmh -> Zone.WARNING
            else -> Zone.NORMAL
        }
    }

    fun colorFor(zone: Zone): Int = when (zone) {
        Zone.NORMAL -> normalColor
        Zone.WARNING -> warningColor
        Zone.CRITICAL -> criticalColor
    }

    fun colorForSpeed(speedKmh: Float): Int = colorFor(zoneFor(speedKmh))

    companion object {
        const val DEFAULT_LIMIT = 60
        const val DEFAULT_CRITICAL = 65
        const val MIN_SPEED = 1
        const val MAX_SPEED = 300

        // ARGB: semi-transparent green / yellow / red
        const val DEFAULT_NORMAL_COLOR = 0x6600C853
        const val DEFAULT_WARNING_COLOR = 0x99FFD600.toInt()
        const val DEFAULT_CRITICAL_COLOR = 0xB3FF1744.toInt()

        /** Returns a user-facing error for invalid thresholds, or null when they are fine. */
        fun validate(limitKmh: Int?, criticalKmh: Int?): String? = when {
            limitKmh == null || criticalKmh == null -> "Введите оба порога"
            limitKmh !in MIN_SPEED..MAX_SPEED || criticalKmh !in MIN_SPEED..MAX_SPEED ->
                "Пороги должны быть от $MIN_SPEED до $MAX_SPEED км/ч"
            criticalKmh < limitKmh -> "Критическая скорость не может быть меньше ограничения"
            else -> null
        }
    }
}
