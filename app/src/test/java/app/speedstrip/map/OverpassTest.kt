package app.speedstrip.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reply formats are the ones maps.mail.ru's Overpass 0.7.62 gave on 2026-12-01. */
class OverpassTest {
    private val tile = GeoMath.tileOf(55.7539, 37.6208)
    private val box = GeoMath.bbox(tile)
    private val lat = (box.south + box.north) / 2
    private val lon = (box.west + box.east) / 2

    private fun road(
        id: Long, vararg pts: Pair<Double, Double>,
        h: String = "residential", n: String = "", o: String = "", j: String = "", r: String = "",
    ): String {
        val coords = pts.joinToString(",") { "[${it.second}, ${it.first}]" }
        return "{ \"type\": \"w\", \"id\": $id, \"geometry\": { \"type\": \"LineString\", \"coordinates\": [ $coords ] }, " +
            "\"tags\": { \"h\": \"$h\", \"n\": \"$n\", \"o\": \"$o\", \"j\": \"$j\", \"r\": \"$r\" } }"
    }

    private fun count(n: Int) = "{ \"type\": \"count\", \"id\": 0, " +
        "\"tags\": { \"nodes\": \"0\", \"ways\": \"$n\", \"relations\": \"0\", \"total\": \"$n\" } }"

    private fun reply(vararg elements: String, extra: String = "") =
        "{ \"version\": 0.6, \"generator\": \"Overpass API 0.7.62.4 2390de5a\", " +
            "\"osm3s\": { \"timestamp_osm_base\": \"2026-12-01T14:55:58Z\" }, $extra " +
            "\"elements\": [ ${elements.joinToString(",")} ] }"

    private fun roads(json: String, t: Tile = tile) =
        (Overpass.parse(Layer.ROADS, json, t, 42L) as Overpass.Result.Ok).data as RoadTile

    @Test fun roadsQueryCountsThenKeepsFiveTags() {
        val q = Overpass.query(Layer.ROADS, Bbox(55.74, 37.6, 55.765, 37.645))
        val start = "[out:json][timeout:25];way[highway~\"^(motorway|trunk|primary|secondary|tertiary|" +
            "unclassified|residential|living_street)(_link)?$\"](55.740000,37.600000,55.765000,37.645000);out count;convert w "
        assertTrue(q, q.startsWith(start))
        assertTrue(q, q.endsWith("n=t[\"name\"],o=t[\"oneway\"],j=t[\"junction\"],r=t[\"ref\"];out geom;"))
    }

    @Test fun parsesRoadsWithNamesAndDirections() {
        val t = roads(
            reply(
                count(4),
                road(1, lat to lon, lat + 0.001 to lon, h = "primary", n = "улица Покровка", o = "yes"),
                road(2, lat to lon, lat to lon + 0.001, lat to lon + 0.002, h = "secondary_link", o = "-1", r = "М-7"),
                road(3, lat to lon, lat - 0.001 to lon, j = "roundabout", n = "улица Покровка"),
                road(4, lat to lon, lat - 0.001 to lon - 0.001, h = "footway"),
            ),
        )
        assertEquals(42L, t.fetchedAtMs)
        assertEquals(3, t.ways.size) // the footway is not a road of the map
        val (a, b, c) = t.ways
        assertEquals(RoadTile.MAJOR, a.cls)
        assertEquals(RoadWay.ONEWAY, a.flags)
        assertEquals("улица Покровка", t.nameOf(a))
        assertEquals(lat, a.pts[0] / GeoMath.E7, 1e-7)
        assertEquals(lon, a.pts[1] / GeoMath.E7, 1e-7)
        assertEquals(lat + 0.001, a.pts[2] / GeoMath.E7, 1e-7)

        assertEquals(RoadTile.MIDDLE, b.cls)
        assertEquals(RoadWay.ONEWAY or RoadWay.LINK, b.flags)
        assertEquals("М-7", t.nameOf(b))
        assertEquals(-1, b.name)
        assertEquals(3, b.points)
        assertEquals(lon + 0.002, b.pts[1] / GeoMath.E7, 1e-7) // oneway=-1: stored in the direction of travel

        assertEquals(RoadTile.MINOR, c.cls)
        assertEquals(RoadWay.ONEWAY or RoadWay.ROUNDABOUT, c.flags)
        assertEquals(a.name, c.name) // one entry in the name table
        assertEquals(2, t.names.size)
    }

    @Test fun cutsRoadsAtTheTileBorderIntoPieces() {
        // Leaves the tile to the east and comes back: two pieces of the same road.
        val json = reply(
            count(1),
            road(9, lat to lon, lat to box.east + 0.01, lat + 0.001 to box.east + 0.01, lat + 0.001 to lon),
        )
        val t = roads(json)
        assertEquals(2, t.ways.size)
        assertEquals(9L, t.ways[1].id)
        assertEquals(box.east, t.ways[0].pts[3] / GeoMath.E7, 1e-7)
        assertEquals(box.east, t.ways[1].pts[1] / GeoMath.E7, 1e-7)
    }

    @Test fun piecesMeetAcrossTheBorder() {
        val east = Tile(tile.x + 1, tile.y)
        val json = reply(count(1), road(9, lat to lon, lat + 0.00037 to box.east + 0.0123))
        val here = roads(json).ways.single().pts
        val there = roads(json, east).ways.single().pts
        assertArrayEquals(intArrayOf(here[2], here[3]), intArrayOf(there[0], there[1]))
    }

    @Test fun emptyTileIsValid() {
        assertEquals(0, roads(reply(count(0))).segments)
    }

    @Test fun rejectsOverloadedOrCutAnswers() {
        fun why(json: String) = (Overpass.parse(Layer.ROADS, json, tile, 0L) as Overpass.Result.Rejected).why
        val remark = "\"remark\": \"runtime error: Query timed out in query at line 1\","
        assertTrue(why(reply(count(0), extra = remark)).contains("сервер"))
        assertTrue(why(reply(road(1, lat to lon, lat to lon + 0.001))).contains("оборван"))
        assertTrue(why(reply(count(2), road(1, lat to lon, lat to lon + 0.001))).contains("неполный"))
        assertTrue(why("<html>504 Gateway Time-out</html>").contains("не JSON"))
    }
}
