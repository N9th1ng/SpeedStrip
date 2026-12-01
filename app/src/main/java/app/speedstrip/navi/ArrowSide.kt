package app.speedstrip.navi

import kotlin.math.abs

/** Which way a maneuver arrow points. */
enum class Side { LEFT, RIGHT, UNKNOWN }

/**
 * Reads the side of a turn off the picture of Navigator's maneuver arrow: such an arrow stands on
 * its stem at the bottom and its head leans to the side of the turn, so the top of the picture is
 * shifted that way against the bottom. A straight arrow, a roundabout sign or anything unclear is
 * [Side.UNKNOWN]. Pure Kotlin (unit-tested).
 */
object ArrowSide {
    /** [opaque]: one flag per pixel, row by row. */
    fun of(opaque: BooleanArray, width: Int, height: Int): Side {
        if (width <= 0 || height <= 0 || opaque.size < width * height) return Side.UNKNOWN
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            if (!opaque[y * width + x]) continue
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
        }
        if (right < left || bottom <= top) return Side.UNKNOWN
        val boxW = right - left + 1
        val boxH = bottom - top + 1

        fun centre(fromY: Int, toY: Int): Float? {
            var sum = 0L
            var n = 0
            for (y in fromY..toY) for (x in left..right) {
                if (opaque[y * width + x]) {
                    sum += x
                    n++
                }
            }
            return if (n == 0) null else sum.toFloat() / n
        }

        val head = centre(top, top + (boxH * HEAD_PART).toInt()) ?: return Side.UNKNOWN
        val stem = centre(bottom - (boxH * STEM_PART).toInt(), bottom) ?: return Side.UNKNOWN
        val shift = (head - stem) / boxW
        return when {
            abs(shift) < MIN_SHIFT -> Side.UNKNOWN
            shift > 0f -> Side.RIGHT
            else -> Side.LEFT
        }
    }

    private const val HEAD_PART = 0.35f
    private const val STEM_PART = 0.25f
    private const val MIN_SHIFT = 0.15f
}
