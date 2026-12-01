package app.speedstrip.map

import app.speedstrip.EdgeRect
import kotlin.math.roundToInt

/**
 * Where the mini-map sits on the cluster and how much ground it shows. The window is a square,
 * [sizePercent] of the display height, centred on ([xPercent], [yPercent]) % of the display and kept
 * inside it. The defaults aim at the tyre-pressure zone on the left of the Han's cluster.
 * Pure Kotlin (unit-tested).
 */
object MapGeometry {
    const val DEFAULT_X = 16
    const val DEFAULT_Y = 52
    const val DEFAULT_SIZE = 50
    const val MIN_SIZE = 20
    const val MAX_SIZE = 90

    /** Metres from the car to the edge of the map at town speeds. */
    const val DEFAULT_RANGE_M = 300
    const val MIN_RANGE_M = 150
    const val MAX_RANGE_M = 600

    const val DEFAULT_BRIGHTNESS_DAY = 100
    const val DEFAULT_BRIGHTNESS_NIGHT = 60
    const val MIN_BRIGHTNESS = 10
    const val MAX_BRIGHTNESS = 100

    /** Below [ZOOM_FROM_KMH] the map shows the chosen range; by [ZOOM_TO_KMH] it shows [ZOOM_MAX] times as much. */
    const val ZOOM_FROM_KMH = 40f
    const val ZOOM_TO_KMH = 110f
    const val ZOOM_MAX = 2.2f

    fun rect(displayW: Int, displayH: Int, xPercent: Int, yPercent: Int, sizePercent: Int): EdgeRect {
        val side = (displayH * sizePercent.coerceIn(MIN_SIZE, MAX_SIZE) / 100f).roundToInt()
            .coerceIn(1, minOf(displayW, displayH))
        val cx = displayW * xPercent.coerceIn(0, 100) / 100f
        val cy = displayH * yPercent.coerceIn(0, 100) / 100f
        val left = (cx - side / 2f).roundToInt().coerceIn(0, displayW - side)
        val top = (cy - side / 2f).roundToInt().coerceIn(0, displayH - side)
        return EdgeRect(left, top, side, side)
    }

    /** Metres from the car to the edge of the map at [speedKmh]: further out the faster the car goes. */
    fun rangeM(baseM: Int, speedKmh: Float): Float {
        val base = baseM.coerceIn(MIN_RANGE_M, MAX_RANGE_M).toFloat()
        val t = ((speedKmh - ZOOM_FROM_KMH) / (ZOOM_TO_KMH - ZOOM_FROM_KMH)).coerceIn(0f, 1f)
        return base * (1f + (ZOOM_MAX - 1f) * t)
    }

    /** The largest range the map can ask for, plus what the car covers between two selections. */
    fun selectRadiusM(baseM: Int): Float = rangeM(baseM, ZOOM_TO_KMH) + 200f
}

/**
 * Picks the road segments near a point out of the loaded tiles, as metres east/north of that point
 * ([anchorLat], [anchorLon]): x0, y0, x1, y1 per segment, one array per road class. Done once per
 * GPS fix; each frame then only moves and turns these few points. Pure Kotlin (unit-tested).
 */
object RoadSelect {
    class Roads(val anchorLat: Double, val anchorLon: Double, val classes: Array<FloatArray>) {
        val segments: Int get() = classes.sumOf { it.size / 4 }
    }

    fun near(tiles: List<RoadTile>, anchorLat: Double, anchorLon: Double, radiusM: Float): Roads {
        val ky = GeoMath.METERS_PER_DEG_LAT / GeoMath.E7
        val kx = GeoMath.metersPerDegLon(anchorLat) / GeoMath.E7
        val lat0 = anchorLat * GeoMath.E7
        val lon0 = anchorLon * GeoMath.E7
        val out = Array(RoadTile.CLASSES) { c ->
            var n = 0
            val buf = FloatArray(tiles.sumOf { it.classes[c].size })
            for (t in tiles) {
                val a = t.classes[c]
                var i = 0
                while (i + 3 < a.size) {
                    val y0 = ((a[i] - lat0) * ky).toFloat()
                    val x0 = ((a[i + 1] - lon0) * kx).toFloat()
                    val y1 = ((a[i + 2] - lat0) * ky).toFloat()
                    val x1 = ((a[i + 3] - lon0) * kx).toFloat()
                    i += 4
                    // Outside the square on one side with both ends: cannot be seen.
                    if ((x0 < -radiusM && x1 < -radiusM) || (x0 > radiusM && x1 > radiusM) ||
                        (y0 < -radiusM && y1 < -radiusM) || (y0 > radiusM && y1 > radiusM)
                    ) continue
                    buf[n++] = x0
                    buf[n++] = y0
                    buf[n++] = x1
                    buf[n++] = y1
                }
            }
            buf.copyOf(n)
        }
        return Roads(anchorLat, anchorLon, out)
    }
}
