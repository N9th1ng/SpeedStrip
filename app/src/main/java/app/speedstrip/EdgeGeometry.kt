package app.speedstrip

import app.speedstrip.car.BsdLevel
import kotlin.math.ceil

enum class EdgeSide { LEFT, RIGHT }

/** A window rectangle in display pixels. */
data class EdgeRect(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * Geometry of the blind-spot edge glow. The cluster's visible area narrows towards the bottom, so the
 * band is skewed: its outer edge moves inwards by "slant" % of the display width from top to bottom.
 * Pure Kotlin (unit-tested).
 */
object EdgeGeometry {
    const val DEFAULT_SLANT = 7
    const val MIN_SLANT = 0
    const val MAX_SLANT = 15
    const val DEFAULT_ALARM_WIDTH = 6
    const val MIN_ALARM_WIDTH = 3
    const val MAX_ALARM_WIDTH = 12

    /** Quiet band width (% of the display width): about half solid, half fading out. */
    const val QUIET_WIDTH_PERCENT = 2.4f

    /** One side's window: the full height, wide enough for the slant plus the widest (alarm) band. */
    fun windowRect(side: EdgeSide, displayW: Int, displayH: Int, slantPercent: Int, alarmWidthPercent: Int): EdgeRect {
        val px = percentOf(displayW, slantPercent.toFloat()) + percentOf(displayW, alarmWidthPercent.toFloat())
        val width = ceil(px - EPSILON).toInt().coerceIn(1, displayW)
        val left = if (side == EdgeSide.LEFT) 0 else displayW - width
        return EdgeRect(left, 0, width, displayH)
    }

    /** Canvas skew factor: horizontal shift per pixel of height, so the bottom moves by the slant. */
    fun skew(displayW: Int, displayH: Int, slantPercent: Int): Float =
        if (displayH <= 0) 0f else percentOf(displayW, slantPercent.toFloat()) / displayH

    fun bandWidthPx(level: BsdLevel, displayW: Int, alarmWidthPercent: Int): Float = when (level) {
        BsdLevel.NONE -> 0f
        BsdLevel.QUIET -> percentOf(displayW, QUIET_WIDTH_PERCENT)
        BsdLevel.ALARM -> percentOf(displayW, alarmWidthPercent.toFloat())
    }

    private fun percentOf(total: Int, percent: Float): Float = total * percent / 100f

    private const val EPSILON = 1e-3f
}
