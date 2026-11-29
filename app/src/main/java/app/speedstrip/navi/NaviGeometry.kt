package app.speedstrip.navi

import app.speedstrip.EdgeRect
import kotlin.math.roundToInt

/**
 * Where the navigator card sits on the cluster: [sizePercent] of the display height tall, [WIDTH_RATIO]
 * times as wide, centred on ([xPercent], [yPercent]) % of the display and kept inside it.
 * Pure Kotlin (unit-tested).
 */
object NaviGeometry {
    const val DEFAULT_X = 50
    const val DEFAULT_Y = 78
    const val DEFAULT_SIZE = 18
    const val MIN_SIZE = 10
    const val MAX_SIZE = 40
    const val WIDTH_RATIO = 3.2f

    fun rect(displayW: Int, displayH: Int, xPercent: Int, yPercent: Int, sizePercent: Int): EdgeRect {
        val h = (displayH * sizePercent.coerceIn(MIN_SIZE, MAX_SIZE) / 100f).roundToInt().coerceIn(1, displayH)
        val w = (h * WIDTH_RATIO).roundToInt().coerceIn(1, displayW)
        val cx = displayW * xPercent.coerceIn(0, 100) / 100f
        val cy = displayH * yPercent.coerceIn(0, 100) / 100f
        val left = (cx - w / 2f).roundToInt().coerceIn(0, displayW - w)
        val top = (cy - h / 2f).roundToInt().coerceIn(0, displayH - h)
        return EdgeRect(left, top, w, h)
    }
}
