package app.speedstrip.map

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/** A map tile of the usual web grid at [GeoMath.ZOOM]. */
data class Tile(val x: Int, val y: Int)

data class Bbox(val south: Double, val west: Double, val north: Double, val east: Double) {
    fun contains(lat: Double, lon: Double): Boolean = lat in south..north && lon in west..east
}

/**
 * Geometry of the mini-map's road data: roads are fetched and cached per tile of the web grid at zoom
 * 13 (about 2.8 km across at 55° north), and drawn in metres east/north of the car on a flat plane,
 * which is exact enough within the kilometre the map shows. Pure Kotlin (unit-tested).
 */
object GeoMath {
    const val ZOOM = 13
    private const val N = 1 shl ZOOM
    const val METERS_PER_DEG_LAT = 111_319.49

    /** Coordinates are kept as integers of this many units per degree (about 1 cm). */
    const val E7 = 1e7

    fun metersPerDegLon(lat: Double): Double = METERS_PER_DEG_LAT * cos(Math.toRadians(lat))

    fun tileOf(lat: Double, lon: Double): Tile {
        val x = floor((lon + 180.0) / 360.0 * N).toInt().coerceIn(0, N - 1)
        val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        val y = floor((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * N).toInt().coerceIn(0, N - 1)
        return Tile(x, y)
    }

    fun bbox(t: Tile): Bbox = Bbox(south = tileLat(t.y + 1), west = tileLon(t.x), north = tileLat(t.y), east = tileLon(t.x + 1))

    private fun tileLon(x: Int): Double = x.toDouble() / N * 360.0 - 180.0
    private fun tileLat(y: Int): Double = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y / N))))

    /**
     * The tiles that reach within [radiusM] of the point, the one under the point first: these are
     * what the map needs loaded.
     */
    fun tilesAround(lat: Double, lon: Double, radiusM: Double): List<Tile> {
        val dLat = radiusM / METERS_PER_DEG_LAT
        val dLon = radiusM / metersPerDegLon(lat)
        val a = tileOf(lat + dLat, lon - dLon) // north-west corner: smallest x and y
        val b = tileOf(lat - dLat, lon + dLon)
        val centre = tileOf(lat, lon)
        val out = ArrayList<Tile>()
        out += centre
        for (y in a.y..b.y) for (x in a.x..b.x) {
            val t = Tile(x, y)
            if (t != centre) out += t
        }
        return out
    }

    /**
     * The tiles that reach into the circle of [radiusM] around the point, nearest first: an area to
     * download in advance.
     */
    fun tilesWithin(lat: Double, lon: Double, radiusM: Double): List<Tile> {
        val kx = metersPerDegLon(lat)
        fun gap(t: Tile): Double {
            // From the point to the nearest point of the tile's box.
            val b = bbox(t)
            val dLat = (lat.coerceIn(b.south, b.north) - lat) * METERS_PER_DEG_LAT
            val dLon = (lon.coerceIn(b.west, b.east) - lon) * kx
            return Math.hypot(dLat, dLon)
        }
        return tilesAround(lat, lon, radiusM).map { it to gap(it) }.filter { it.second <= radiusM }
            .sortedBy { it.second }.map { it.first }
    }

    /**
     * The part of the segment inside [box] (Liang–Barsky), as lat0, lon0, lat1, lon1, or null when it
     * lies outside. A road that crosses a tile border is cut there, so two tiles never draw it twice.
     */
    fun clip(lat0: Double, lon0: Double, lat1: Double, lon1: Double, box: Bbox): DoubleArray? {
        var t0 = 0.0
        var t1 = 1.0
        val dLat = lat1 - lat0
        val dLon = lon1 - lon0
        fun edge(p: Double, q: Double): Boolean {
            if (p == 0.0) return q >= 0.0
            val r = q / p
            if (p < 0.0) {
                if (r > t1) return false
                if (r > t0) t0 = r
            } else {
                if (r < t0) return false
                if (r < t1) t1 = r
            }
            return true
        }
        if (!edge(-dLon, lon0 - box.west) || !edge(dLon, box.east - lon0) ||
            !edge(-dLat, lat0 - box.south) || !edge(dLat, box.north - lat0)
        ) return null
        if (t0 > t1) return null
        return doubleArrayOf(lat0 + t0 * dLat, lon0 + t0 * dLon, lat0 + t1 * dLat, lon0 + t1 * dLon)
    }

    /**
     * Drops the points of a polyline (lat, lon pairs) that are closer than [minM] to the last kept
     * one; the first and the last point always stay. Curves lose nothing visible at map scale.
     */
    fun thin(points: DoubleArray, minM: Double): DoubleArray {
        val n = points.size / 2
        if (n <= 2) return points
        val kx = metersPerDegLon(points[0])
        val out = ArrayList<Double>(points.size)
        var lastLat = points[0]
        var lastLon = points[1]
        out += lastLat
        out += lastLon
        for (i in 1 until n) {
            val lat = points[2 * i]
            val lon = points[2 * i + 1]
            val dy = (lat - lastLat) * METERS_PER_DEG_LAT
            val dx = (lon - lastLon) * kx
            if (i == n - 1 || dx * dx + dy * dy >= minM * minM) {
                out += lat
                out += lon
                lastLat = lat
                lastLon = lon
            }
        }
        return out.toDoubleArray()
    }

    /** The point [eastM], [northM] metres away from (lat, lon). */
    fun offset(lat: Double, lon: Double, eastM: Double, northM: Double): Pair<Double, Double> =
        Pair(lat + northM / METERS_PER_DEG_LAT, lon + eastM / metersPerDegLon(lat))
}
