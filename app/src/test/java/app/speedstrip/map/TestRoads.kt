package app.speedstrip.map

/** Builds small road tiles for tests out of points given in metres east/north of ([LAT], [LON]). */
object TestRoads {
    const val LAT = 55.75
    const val LON = 37.62

    fun e7(v: Double): Int = Math.round(v * GeoMath.E7).toInt()
    fun latOf(northM: Double): Double = LAT + northM / GeoMath.METERS_PER_DEG_LAT
    fun lonOf(eastM: Double): Double = LON + eastM / GeoMath.metersPerDegLon(LAT)

    class Spec(val id: Long, val name: String?, val cls: Int, val flags: Int, val xy: List<Pair<Double, Double>>)

    fun way(
        id: Long, vararg xy: Pair<Double, Double>,
        name: String? = null, cls: Int = RoadTile.MINOR, oneWay: Boolean = false, flags: Int = 0,
    ) = Spec(id, name, cls, flags or (if (oneWay) RoadWay.ONEWAY else 0), xy.toList())

    fun tile(vararg specs: Spec, tile: Tile = Tile(0, 0)): RoadTile {
        val names = specs.mapNotNull { it.name }.distinct()
        val ways = specs.map { s ->
            val pts = IntArray(s.xy.size * 2)
            s.xy.forEachIndexed { i, (x, y) ->
                pts[2 * i] = e7(latOf(y))
                pts[2 * i + 1] = e7(lonOf(x))
            }
            RoadWay(s.id, s.cls, s.flags, names.indexOf(s.name), -1, pts)
        }
        return RoadTile(tile, 0L, names.toTypedArray(), ways.toTypedArray())
    }

    fun fix(eastM: Double, northM: Double, bearing: Float?, speedMs: Float = 10f, atMs: Long = 0L) =
        MapFix(latOf(northM), lonOf(eastM), bearing, speedMs, atMs * 1_000_000L)

    /** Metres east and north of the test origin. */
    fun east(lonE7: Int): Double = (lonE7 / GeoMath.E7 - LON) * GeoMath.metersPerDegLon(LAT)
    fun north(latE7: Int): Double = (latE7 / GeoMath.E7 - LAT) * GeoMath.METERS_PER_DEG_LAT
}
