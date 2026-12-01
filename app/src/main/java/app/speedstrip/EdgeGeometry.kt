package app.speedstrip

import app.speedstrip.car.BsdLevel
import kotlin.math.ceil

enum class EdgeSide { LEFT, RIGHT }

/** A window rectangle in display pixels. */
data class EdgeRect(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * Geometry of the blind-spot edge marker. The cluster's visible area narrows towards the bottom, so the
 * marker is skewed: its outer edge moves inwards by "slant" % of the display width from top to bottom.
 * The marker is a "blade": full width around the middle of the display height, tapering to a point
 * towards the top and the bottom, so it stays clear of the clock and the battery readout in the corners.
 * Pure Kotlin (unit-tested).
 */
object EdgeGeometry {
    const val DEFAULT_SLANT = 7
    const val MIN_SLANT = 0
    const val MAX_SLANT = 15
    const val DEFAULT_QUIET_WIDTH = 5
    const val MIN_QUIET_WIDTH = 2
    const val MAX_QUIET_WIDTH = 12
    const val DEFAULT_ALARM_WIDTH = 7
    const val MIN_ALARM_WIDTH = 3
    const val MAX_ALARM_WIDTH = 12
    const val DEFAULT_BRIGHTNESS_DAY = 100
    const val DEFAULT_BRIGHTNESS_NIGHT = 60
    const val MIN_BRIGHTNESS = 20
    const val MAX_BRIGHTNESS = 100

    /** The blade's vertical extent, as fractions of the display height. */
    const val BLADE_TOP = 0.10f
    const val BLADE_BOTTOM = 0.95f

    /** How much of the blade's length each tapering end takes. */
    const val TAPER = 0.30f

    /** The coloured core's share of the blade width; the rest is the dark rim on the inner side. */
    const val CORE_FRACTION = 0.8f

    /** One side's window: the full height, wide enough for the slant plus the widest blade. */
    fun windowRect(side: EdgeSide, displayW: Int, displayH: Int, slantPercent: Int, widestPercent: Int): EdgeRect {
        val px = percentOf(displayW, slantPercent.toFloat()) + percentOf(displayW, widestPercent.toFloat())
        val width = ceil(px - EPSILON).toInt().coerceIn(1, displayW)
        val left = if (side == EdgeSide.LEFT) 0 else displayW - width
        return EdgeRect(left, 0, width, displayH)
    }

    /** Canvas skew factor: horizontal shift per pixel of height, so the bottom moves by the slant. */
    fun skew(displayW: Int, displayH: Int, slantPercent: Int): Float =
        if (displayH <= 0) 0f else percentOf(displayW, slantPercent.toFloat()) / displayH

    /** The blade's widest width for [level]. */
    fun bandWidthPx(level: BsdLevel, displayW: Int, quietWidthPercent: Int, alarmWidthPercent: Int): Float =
        when (level) {
            BsdLevel.NONE -> 0f
            BsdLevel.QUIET -> percentOf(displayW, quietWidthPercent.toFloat())
            BsdLevel.ALARM -> percentOf(displayW, alarmWidthPercent.toFloat())
        }

    /**
     * Blade width at [t] along its length (0 = top tip, 1 = bottom tip), as a fraction of the widest
     * width: eases in from 0 over [TAPER], stays at 1, eases back out to 0.
     */
    fun bladeProfile(t: Float): Float {
        if (t <= 0f || t >= 1f) return 0f
        val fromEnd = minOf(t, 1f - t)
        if (fromEnd >= TAPER) return 1f
        val x = fromEnd / TAPER
        return x * x * (3f - 2f * x)
    }

    private fun percentOf(total: Int, percent: Float): Float = total * percent / 100f

    private const val EPSILON = 1e-3f
}
