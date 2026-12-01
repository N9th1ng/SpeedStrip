package app.speedstrip.map

import app.speedstrip.EdgeRect
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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

    const val MAX_TILT = 60
    const val MIN_THICKNESS = 60
    const val MAX_THICKNESS = 200

    /** Below [ZOOM_FROM_KMH] the map shows the chosen range; by [ZOOM_TO_KMH] it shows [ZOOM_MAX] times as much. */
    const val ZOOM_FROM_KMH = 40f
    const val ZOOM_TO_KMH = 110f
    const val ZOOM_MAX = 2.2f

    /** A tilted map looks further ahead, so it zooms out less with speed. */
    const val ZOOM_MAX_TILTED = 1.5f

    /**
     * A tilted map shows this many ranges ahead of the car, more when leaned back beyond
     * [TILT_STEEP_FROM] degrees (else the top of the window would stay empty), but no more than
     * [TILT_AHEAD_MAX_M], ...
     */
    const val TILT_AHEAD = 2.2f
    const val TILT_AHEAD_STEEP = 3.0f
    const val TILT_STEEP_FROM = 50
    const val TILT_AHEAD_MAX_M = 1500f

    /** ...this many behind it, and is this many ranges wide. */
    const val TILT_BEHIND = 1.0f
    const val TILT_WIDTH = 3.0f

    fun rect(displayW: Int, displayH: Int, xPercent: Int, yPercent: Int, sizePercent: Int): EdgeRect {
        val side = (displayH * sizePercent.coerceIn(MIN_SIZE, MAX_SIZE) / 100f).roundToInt()
            .coerceIn(1, minOf(displayW, displayH))
        val cx = displayW * xPercent.coerceIn(0, 100) / 100f
        val cy = displayH * yPercent.coerceIn(0, 100) / 100f
        val left = (cx - side / 2f).roundToInt().coerceIn(0, displayW - side)
        val top = (cy - side / 2f).roundToInt().coerceIn(0, displayH - side)
        return EdgeRect(left, top, side, side)
    }

    /**
     * Metres from the car to the edge of the map at [speedKmh]: further out the faster the car goes,
     * unless [autoZoom] is off.
     */
    fun rangeM(baseM: Int, speedKmh: Float, autoZoom: Boolean = true, tilted: Boolean = false): Float {
        val base = baseM.coerceIn(MIN_RANGE_M, MAX_RANGE_M).toFloat()
        if (!autoZoom) return base
        val t = ((speedKmh - ZOOM_FROM_KMH) / (ZOOM_TO_KMH - ZOOM_FROM_KMH)).coerceIn(0f, 1f)
        return base * (1f + ((if (tilted) ZOOM_MAX_TILTED else ZOOM_MAX) - 1f) * t)
    }

    /** Metres of road ahead of the car a map tilted by [tiltDeg] shows at the range [rangeM]. */
    fun tiltAheadM(rangeM: Float, tiltDeg: Int): Float {
        val steep = ((tiltDeg - TILT_STEEP_FROM) / (MAX_TILT - TILT_STEEP_FROM).toFloat()).coerceIn(0f, 1f)
        return minOf(rangeM * (TILT_AHEAD + (TILT_AHEAD_STEEP - TILT_AHEAD) * steep), TILT_AHEAD_MAX_M)
    }

    /** The largest distance from the car the map can ask data for, plus what the car covers between two selections. */
    fun selectRadiusM(baseM: Int, autoZoom: Boolean = true, tiltDeg: Int = 0): Float {
        val tilted = tiltDeg > 0
        val range = rangeM(baseM, ZOOM_TO_KMH, autoZoom, tilted)
        if (!tilted) return range + 200f
        val ahead = tiltAheadM(range, tiltDeg)
        val half = range * TILT_WIDTH / 2f
        return Math.sqrt((ahead * ahead + half * half).toDouble()).toFloat() + 200f
    }
}

/** How the map is drawn: the settings that do not change between frames. */
data class MapLook(
    val brightness: Float = 1f,
    val rangeM: Int = MapGeometry.DEFAULT_RANGE_M,
    val autoZoom: Boolean = true,
    val northUp: Boolean = false,
    val circle: Boolean = false,
    val roadColor: Int = 0,
    val routeColor: Int = 0,
    /** 1 = the usual line width. */
    val thickness: Float = 1f,
    val tiltDeg: Int = 0,
) {
    /** The tilt applies only to a map turned along the course. */
    val tilted: Boolean get() = tiltDeg > 0 && !northUp
}

/** The colours to choose from: an index into [NAMES] for the roads and for the route. */
object MapPalette {
    val ROAD_NAMES = arrayOf("Белый", "Тёплый", "Голубой", "Зелёный", "Розовый", "Янтарный")
    private val ROADS = intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFE2B0.toInt(), 0xFF9FE4FF.toInt(), 0xFFA9F2B5.toInt(), 0xFFFFB8DC.toInt(), 0xFFFFC966.toInt())

    val ROUTE_NAMES = arrayOf("Фиолетовый", "Голубой", "Зелёный", "Жёлтый", "Оранжевый", "Малиновый")
    private val ROUTES = intArrayOf(0xFFC95CFF.toInt(), 0xFF29D3FF.toInt(), 0xFF3DFF8F.toInt(), 0xFFFFE14A.toInt(), 0xFFFF8A3D.toInt(), 0xFFFF4F81.toInt())

    fun route(index: Int): Int = ROUTES[index.coerceIn(0, ROUTES.size - 1)]

    /** The colours of the three road classes (minor, middle, major): the smaller the road, the dimmer. */
    fun roads(index: Int): IntArray {
        val i = index.coerceIn(0, ROADS.size - 1)
        // The first one is the look of version 0.7: white with bluish smaller roads.
        if (i == 0) return intArrayOf(0xFFAEBCD2.toInt(), 0xFFDCE4F0.toInt(), 0xFFFFFFFF.toInt())
        return intArrayOf(dim(ROADS[i], 0.68f), dim(ROADS[i], 0.86f), ROADS[i])
    }

    fun dim(color: Int, k: Float): Int {
        val r = ((color shr 16 and 0xFF) * k).roundToInt()
        val g = ((color shr 8 and 0xFF) * k).roundToInt()
        val b = ((color and 0xFF) * k).roundToInt()
        return (color and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * The tilted view: the ground is a flat rectangle around the car (drawn as for the flat map), seen
 * from a camera in front of the screen after its far edge has been leaned back by the tilt angle.
 * Pure Kotlin (unit-tested).
 */
object Tilt {
    /** Where the car sits in a tilted window: lower than the middle, so more road ahead fits. */
    const val CAR_Y = 0.70f

    /** The camera's distance from the screen, in window sides: the smaller, the stronger the perspective. */
    const val CAMERA = 2.2f

    /**
     * The window pixels of the ground rectangle's corners, as x, y of: far-left, far-right,
     * near-right, near-left. The rectangle is [groundW] wide, reaches [ahead] in front of the car
     * and [behind] behind it (flat pixels at the car's scale); the car is at ([carX], [carY]).
     */
    fun corners(side: Float, carX: Float, carY: Float, groundW: Float, ahead: Float, behind: Float, tiltDeg: Int): FloatArray {
        val a = Math.toRadians(tiltDeg.toDouble())
        val camera = (CAMERA * side).toDouble()
        fun project(x: Float, y: Float, out: FloatArray, at: Int) {
            // y < 0 is ahead: it leans away from the viewer, y > 0 comes nearer.
            val depth = -y * sin(a)
            val s = camera / (camera + depth)
            out[at] = (carX + x * s).toFloat()
            out[at + 1] = (carY + y * cos(a) * s).toFloat()
        }
        val out = FloatArray(8)
        // The near edge must stay in front of the camera.
        val near = minOf(behind, (camera * 0.8 / maxOf(sin(a), 1e-6)).toFloat())
        project(-groundW / 2f, -ahead, out, 0)
        project(groundW / 2f, -ahead, out, 2)
        project(groundW / 2f, near, out, 4)
        project(-groundW / 2f, near, out, 6)
        return out
    }
}

/** Cuts segments (x0, y0, x1, y1 quadruples) to a rectangle. Pure Kotlin (unit-tested). */
object SegClip {
    /** Writes the visible parts of the first [count] floats of [src] into [out]; returns the floats written. */
    fun into(src: FloatArray, count: Int, left: Float, top: Float, right: Float, bottom: Float, out: FloatArray): Int {
        var n = 0
        var i = 0
        while (i + 3 < count) {
            val x0 = src[i]
            val y0 = src[i + 1]
            val x1 = src[i + 2]
            val y1 = src[i + 3]
            i += 4
            if (x0 >= left && x0 <= right && x1 >= left && x1 <= right && y0 >= top && y0 <= bottom && y1 >= top && y1 <= bottom) {
                out[n++] = x0
                out[n++] = y0
                out[n++] = x1
                out[n++] = y1
                continue
            }
            var t0 = 0f
            var t1 = 1f
            val dx = x1 - x0
            val dy = y1 - y0
            var visible = true
            // Liang–Barsky: the part of the segment on the inner side of each edge.
            for (edge in 0..3) {
                val p = when (edge) {
                    0 -> -dx
                    1 -> dx
                    2 -> -dy
                    else -> dy
                }
                val q = when (edge) {
                    0 -> x0 - left
                    1 -> right - x0
                    2 -> y0 - top
                    else -> bottom - y0
                }
                if (p == 0f) {
                    if (q < 0f) visible = false
                } else {
                    val r = q / p
                    if (p < 0f) {
                        if (r > t1) visible = false else if (r > t0) t0 = r
                    } else {
                        if (r < t0) visible = false else if (r < t1) t1 = r
                    }
                }
                if (!visible) break
            }
            if (!visible || t0 > t1) continue
            out[n++] = x0 + t0 * dx
            out[n++] = y0 + t0 * dy
            out[n++] = x0 + t1 * dx
            out[n++] = y0 + t1 * dy
        }
        return n
    }
}

/**
 * What the map draws besides the baked fills, in metres east/north of the anchor point: line
 * segments (x0, y0, x1, y1 each) per road class, the yards, the one-way arrows, the highlighted
 * route with the street to turn onto and the maneuver's marker (x, y), and the street name.
 * Made once per GPS fix; each frame then only moves and turns these points.
 */
class Scene(
    val anchorLat: Double,
    val anchorLon: Double,
    val classes: Array<FloatArray>,
    val yards: FloatArray = EMPTY,
    val chevrons: FloatArray = EMPTY,
    val route: FloatArray = EMPTY,
    val onto: FloatArray = EMPTY,
    val marker: FloatArray? = null,
    val street: String? = null,
) {
    val segments: Int get() = classes.sumOf { it.size / 4 }

    companion object {
        val EMPTY = FloatArray(0)
    }
}

/** Picks what lies near a point out of the loaded tiles and turns it into metres around that point. Pure Kotlin (unit-tested). */
object RoadSelect {
    /** The road segments within [radiusM] (a square) of the anchor, one array per road class. */
    fun near(tiles: List<RoadTile>, anchorLat: Double, anchorLon: Double, radiusM: Float): Array<FloatArray> =
        Array(RoadTile.CLASSES) { c -> segments(tiles.map { it.classes[c] }, anchorLat, anchorLon, radiusM) }

    /** Segments (lat0, lon0, lat1, lon1 in 1e-7 degrees) within [radiusM] of the anchor, as metres x0, y0, x1, y1. */
    fun segments(arrays: List<IntArray>, anchorLat: Double, anchorLon: Double, radiusM: Float): FloatArray {
        val ky = GeoMath.METERS_PER_DEG_LAT / GeoMath.E7
        val kx = GeoMath.metersPerDegLon(anchorLat) / GeoMath.E7
        val lat0 = anchorLat * GeoMath.E7
        val lon0 = anchorLon * GeoMath.E7
        var n = 0
        val buf = FloatArray(arrays.sumOf { it.size })
        for (a in arrays) {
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
        return buf.copyOf(n)
    }

    /** A polyline (lat, lon pairs in 1e-7 degrees) as segments in metres around the anchor. */
    fun polyline(pts: IntArray, anchorLat: Double, anchorLon: Double): FloatArray {
        val n = pts.size / 2
        if (n < 2) return Scene.EMPTY
        val out = FloatArray((n - 1) * 4)
        for (i in 0 until n - 1) {
            out[4 * i] = east(pts[2 * i + 1], anchorLat, anchorLon)
            out[4 * i + 1] = north(pts[2 * i], anchorLat)
            out[4 * i + 2] = east(pts[2 * i + 3], anchorLat, anchorLon)
            out[4 * i + 3] = north(pts[2 * i + 2], anchorLat)
        }
        return out
    }

    /** One point as metres x, y around the anchor. */
    fun point(latE7: Int, lonE7: Int, anchorLat: Double, anchorLon: Double): FloatArray =
        floatArrayOf(east(lonE7, anchorLat, anchorLon), north(latE7, anchorLat))

    /** The outlines that reach within [radiusM] of the anchor, as x, y pairs in metres. */
    fun rings(rings: List<IntArray>, anchorLat: Double, anchorLon: Double, radiusM: Float): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        for (r in rings) {
            val pts = FloatArray(r.size)
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (i in 0 until r.size / 2) {
                val x = east(r[2 * i + 1], anchorLat, anchorLon)
                val y = north(r[2 * i], anchorLat)
                pts[2 * i] = x
                pts[2 * i + 1] = y
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            if (maxX < -radiusM || minX > radiusM || maxY < -radiusM || minY > radiusM) continue
            out += pts
        }
        return out
    }

    private fun east(lonE7: Int, anchorLat: Double, anchorLon: Double): Float =
        ((lonE7 - anchorLon * GeoMath.E7) * GeoMath.metersPerDegLon(anchorLat) / GeoMath.E7).toFloat()

    private fun north(latE7: Int, anchorLat: Double): Float =
        ((latE7 - anchorLat * GeoMath.E7) * GeoMath.METERS_PER_DEG_LAT / GeoMath.E7).toFloat()
}
