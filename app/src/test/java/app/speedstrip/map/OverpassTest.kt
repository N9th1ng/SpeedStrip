package app.speedstrip.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reply format is the one maps.mail.ru's Overpass 0.7.62 gave on 2026-12-01. */
class OverpassTest {
    private val tile = GeoMath.tileOf(55.7539, 37.6208)
    private val box = GeoMath.bbox(tile)
    private val lat = (box.south + box.north) / 2
    private val lon = (box.west + box.east) / 2

    private fun way(vararg pts: Pair<Double, Double>): String {
        val geometry = pts.joinToString(",") { "{ \"lat\": ${it.first}, \"lon\": ${it.second} }" }
        return "{ \"type\": \"way\", \"id\": 5169713, " +
            "\"bounds\": { \"minlat\": 55.75, \"minlon\": 37.63, \"maxlat\": 55.76, \"maxlon\": 37.64 }, " +
            "\"geometry\": [ $geometry ] }"
    }

    private fun count(n: Int) = "{ \"type\": \"count\", \"id\": 0, " +
        "\"tags\": { \"nodes\": \"0\", \"ways\": \"$n\", \"relations\": \"0\", \"total\": \"$n\" } }"

    private fun reply(vararg elements: String, extra: String = "") =
        "{ \"version\": 0.6, \"generator\": \"Overpass API 0.7.62.4 2390de5a\", " +
            "\"osm3s\": { \"timestamp_osm_base\": \"2026-12-01T14:55:58Z\" }, $extra " +
            "\"elements\": [ ${elements.joinToString(",")} ] }"

    @Test fun queryAsksForThreeClassesWithCounts() {
        val q = Overpass.query(Bbox(55.74, 37.6, 55.765, 37.645))
        val start = "[out:json][timeout:25];way[highway~\"^(motorway|trunk|primary)(_link)?$\"]" +
            "(55.740000,37.600000,55.765000,37.645000);out ids geom;out count;"
        assertTrue(q, q.startsWith(start))
        assertEquals(3, Regex("out count;").findAll(q).count())
        assertTrue(q, q.contains("residential"))
    }

    @Test fun parsesClassesSeparatedByCounts() {
        val json = reply(
            way(lat to lon, lat + 0.001 to lon), way(lat to lon, lat to lon + 0.001), count(2),
            count(0),
            way(lat to lon, lat - 0.001 to lon, lat - 0.002 to lon), count(1),
        )
        val r = Overpass.parse(json, tile, nowMs = 42L) as Overpass.Result.Ok
        assertEquals(42L, r.tile.fetchedAtMs)
        assertEquals(2 * 4, r.tile.classes[RoadTile.MAJOR].size)
        assertEquals(0, r.tile.classes[RoadTile.MIDDLE].size)
        assertEquals(2 * 4, r.tile.classes[RoadTile.MINOR].size)
        val a = r.tile.classes[RoadTile.MAJOR]
        assertEquals(lat, a[0] / GeoMath.E7, 1e-7)
        assertEquals(lon, a[1] / GeoMath.E7, 1e-7)
        assertEquals(lat + 0.001, a[2] / GeoMath.E7, 1e-7)
    }

    @Test fun cutsRoadsAtTheTileBorder() {
        val json = reply(way(lat to lon, lat to box.east + 0.01, lat to box.east + 0.02), count(1), count(0), count(0))
        val a = (Overpass.parse(json, tile, 0L) as Overpass.Result.Ok).tile.classes[RoadTile.MAJOR]
        assertEquals(4, a.size) // the second segment lies wholly outside
        assertEquals(box.east, a[3] / GeoMath.E7, 1e-7)
    }

    @Test fun emptyTileIsValid() {
        val r = Overpass.parse(reply(count(0), count(0), count(0)), tile, 0L) as Overpass.Result.Ok
        assertEquals(0, r.tile.segments)
    }

    @Test fun rejectsOverloadedOrCutAnswers() {
        fun why(json: String) = (Overpass.parse(json, tile, 0L) as Overpass.Result.Rejected).why
        val remark = "\"remark\": \"runtime error: Query timed out in query at line 1\","
        assertTrue(why(reply(count(0), count(0), count(0), extra = remark)).contains("сервер"))
        assertTrue(why(reply(way(lat to lon, lat to lon + 0.001), count(1), count(0))).contains("оборван"))
        assertTrue(why(reply(way(lat to lon, lat to lon + 0.001), count(2), count(0), count(0))).contains("неполный"))
        assertTrue(why("<html>504 Gateway Time-out</html>").contains("не JSON"))
    }
}
