package app.speedstrip.map

import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The roads of the loaded tiles as a graph: roads meet where they share a point (pieces cut by a
 * tile border meet in the cut point). Each stretch between two neighbouring points is a segment;
 * a half-edge `h = 2 * segment + dir` is a segment driven in one direction: dir 0 along the order of
 * the road's points, dir 1 against it (not allowed on a one-way road). Pure Kotlin (unit-tested).
 */
class RoadNet(val tiles: List<RoadTile>) {
    private val segTile: IntArray
    private val segWay: IntArray
    private val segAt: IntArray // index of the segment's first point in its way
    private val nodes = HashMap<Long, IntArray>() // point -> the allowed half-edges starting there
    private val grid = HashMap<Long, IntArray>()  // cell -> segments passing through it

    /** Metres per 1e-7 degree, flat around the first loaded point: exact enough within a few kilometres. */
    private val ky = GeoMath.METERS_PER_DEG_LAT / GeoMath.E7
    private val kx: Double

    val size: Int get() = segWay.size

    init {
        val n = tiles.sumOf { it.segments }
        segTile = IntArray(n)
        segWay = IntArray(n)
        segAt = IntArray(n)
        var s = 0
        var firstLat = 0
        tiles.forEachIndexed { ti, tile ->
            tile.ways.forEachIndexed { wi, w ->
                if (s == 0) firstLat = w.pts[0]
                for (i in 0 until w.points - 1) {
                    segTile[s] = ti
                    segWay[s] = wi
                    segAt[s] = i
                    s++
                }
            }
        }
        kx = GeoMath.metersPerDegLon(firstLat / GeoMath.E7) / GeoMath.E7

        val starts = HashMap<Long, ArrayList<Int>>()
        val cells = HashMap<Long, ArrayList<Int>>()
        for (seg in 0 until n) {
            for (dir in 0..1) {
                val h = 2 * seg + dir
                if (allowed(h)) starts.getOrPut(key(fromLat(h), fromLon(h))) { ArrayList(4) }.add(h)
            }
            val a = 2 * seg
            val c0 = cellY(fromLat(a))
            val c1 = cellY(toLat(a))
            val d0 = cellX(fromLon(a))
            val d1 = cellX(toLon(a))
            for (cy in minOf(c0, c1)..maxOf(c0, c1)) for (cx in minOf(d0, d1)..maxOf(d0, d1)) {
                cells.getOrPut(key(cy, cx)) { ArrayList(8) }.add(seg)
            }
        }
        for ((k, v) in starts) nodes[k] = v.toIntArray()
        for ((k, v) in cells) grid[k] = v.toIntArray()
    }

    private fun cellY(lat: Int): Int = Math.floorDiv(lat, CELL_LAT)
    private fun cellX(lon: Int): Int = Math.floorDiv(lon, CELL_LON)

    fun way(h: Int): RoadWay = tiles[segTile[h shr 1]].ways[segWay[h shr 1]]
    fun tileOf(h: Int): RoadTile = tiles[segTile[h shr 1]]
    fun name(h: Int): String? = tileOf(h).nameOf(way(h))
    fun allowed(h: Int): Boolean = h and 1 == 0 || !way(h).oneWay

    private fun pt(h: Int, end: Boolean): Int {
        // dir 0 runs from point i to i + 1, dir 1 back.
        val forward = h and 1 == 0
        return segAt[h shr 1] + (if (forward == end) 1 else 0)
    }

    fun fromLat(h: Int): Int = way(h).pts[2 * pt(h, false)]
    fun fromLon(h: Int): Int = way(h).pts[2 * pt(h, false) + 1]
    fun toLat(h: Int): Int = way(h).pts[2 * pt(h, true)]
    fun toLon(h: Int): Int = way(h).pts[2 * pt(h, true) + 1]

    private fun dx(h: Int): Double = (toLon(h) - fromLon(h)) * kx
    private fun dy(h: Int): Double = (toLat(h) - fromLat(h)) * ky

    fun lengthM(h: Int): Float = hypot(dx(h), dy(h)).toFloat()

    /** The direction of travel: 0 = north, clockwise, 0..360. */
    fun bearing(h: Int): Float {
        val b = Math.toDegrees(atan2(dx(h), dy(h))).toFloat()
        return if (b < 0f) b + 360f else b
    }

    /** The allowed half-edges that leave the end of [h], without the way straight back. */
    fun out(h: Int): IntArray {
        val all = nodes[key(toLat(h), toLon(h))] ?: return EMPTY
        val back = h xor 1
        return if (all.contains(back)) IntArray(all.size - 1).also { o ->
            var n = 0
            for (x in all) if (x != back) o[n++] = x
        } else all
    }

    /** The allowed half-edges that start in the point. */
    fun from(lat: Int, lon: Int): IntArray = nodes[key(lat, lon)] ?: EMPTY

    /** The segments within [radiusM] of the point. */
    fun near(lat: Double, lon: Double, radiusM: Float): IntArray {
        val la = lat * GeoMath.E7
        val lo = lon * GeoMath.E7
        val ry = radiusM / ky
        val rx = radiusM / kx
        val out = ArrayList<Int>()
        for (cy in cellY((la - ry).toInt())..cellY((la + ry).toInt())) {
            for (cx in cellX((lo - rx).toInt())..cellX((lo + rx).toInt())) {
                val list = grid[key(cy, cx)] ?: continue
                for (seg in list) if (distanceM(seg, lat, lon) <= radiusM && seg !in out) out += seg
            }
        }
        return out.toIntArray()
    }

    /** Metres from the point to the segment. */
    fun distanceM(seg: Int, lat: Double, lon: Double): Float {
        val p = project(seg, lat, lon)
        return p[2]
    }

    /**
     * The point of the segment nearest to (lat, lon): metres along the segment from its first point
     * (dir 0), its length, and the distance, as [along, length, distance].
     */
    fun project(seg: Int, lat: Double, lon: Double): FloatArray {
        val h = 2 * seg
        val px = (lon * GeoMath.E7 - fromLon(h)) * kx
        val py = (lat * GeoMath.E7 - fromLat(h)) * ky
        val sx = dx(h)
        val sy = dy(h)
        val len2 = sx * sx + sy * sy
        val t = if (len2 <= 0.0) 0.0 else ((px * sx + py * sy) / len2).coerceIn(0.0, 1.0)
        val len = Math.sqrt(len2)
        return floatArrayOf((t * len).toFloat(), len.toFloat(), hypot(px - t * sx, py - t * sy).toFloat())
    }

    companion object {
        private val EMPTY = IntArray(0)

        /** Grid cells of about 100 m (in 1e-7 degrees; longitude cells are right for mid latitudes). */
        private const val CELL_LAT = 9_000
        private const val CELL_LON = 16_000

        fun key(lat: Int, lon: Int): Long = (lat.toLong() shl 32) or (lon.toLong() and 0xffffffffL)

        /** The turn from one direction of travel to another: -180..180, positive = to the right. */
        fun turn(fromBearing: Float, toBearing: Float): Float {
            var d = (toBearing - fromBearing) % 360f
            if (d > 180f) d -= 360f
            if (d <= -180f) d += 360f
            return d
        }
    }
}
