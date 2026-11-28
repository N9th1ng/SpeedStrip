package app.speedstrip

/** Strip rectangle in display pixels. */
data class StripRect(val left: Int, val top: Int, val width: Int, val height: Int)

/** Converts the %-based position settings into pixels (pure Kotlin, unit-tested). */
object StripGeometry {
    const val MAX_OFFSET_PERCENT = 90
    const val MIN_WIDTH_PERCENT = 10

    fun rect(
        displayWidth: Int,
        displayHeight: Int,
        xPercent: Int,
        yPercent: Int,
        widthPercent: Int,
        heightPercent: Int,
    ): StripRect {
        val w = displayWidth.coerceAtLeast(1)
        val h = displayHeight.coerceAtLeast(1)
        val left = w * xPercent.coerceIn(0, MAX_OFFSET_PERCENT) / 100
        val top = h * yPercent.coerceIn(0, MAX_OFFSET_PERCENT) / 100
        val width = (w * widthPercent.coerceIn(MIN_WIDTH_PERCENT, 100) / 100)
            .coerceAtMost(w - left).coerceAtLeast(1)
        val height = (h * heightPercent.coerceIn(1, 100) / 100)
            .coerceAtLeast(4).coerceAtMost(h - top).coerceAtLeast(1)
        return StripRect(left, top, width, height)
    }

    fun rect(displayWidth: Int, displayHeight: Int, prefs: Prefs): StripRect = rect(
        displayWidth, displayHeight,
        prefs.stripXPercent, prefs.stripYPercent, prefs.stripWidthPercent, prefs.heightPercent,
    )
}
