package app.speedstrip.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Water, parks, buildings and yards: replies in the format maps.mail.ru gave on 2026-12-01. */
class OverpassShapesTest {
    private val tile = GeoMath.tileOf(55.7539, 37.6208)
    private val box = GeoMath.bbox(tile)
    private val lat = (box.south + box.north) / 2
    private val lon = (box.west + box.east) / 2

    /** About 111 m of latitude and 63 m of longitude. */
    private val d = 0.001

    private fun points(vararg pts: Pair<Double, Double>) =
        pts.joinToString(",") { "{ \"lat\": ${it.first}, \"lon\": ${it.second} }" }

    private fun way(vararg pts: Pair<Double, Double>) =
        "{ \"type\": \"way\", \"id\": 1, \"bounds\": { \"minlat\": 1.0 }, \"geometry\": [ ${points(*pts)} ] }"

    private fun member(role: String, vararg pts: Pair<Double, Double>) =
        "{ \"type\": \"way\", \"ref\": 7, \"role\": \"$role\", \"geometry\": [ ${points(*pts)} ] }"

    private fun relation(vararg members: String) =
        "{ \"type\": \"relation\", \"id\": 2, \"members\": [ ${members.joinToString(",")} ] }"

    private fun count(n: Int) = "{ \"type\": \"count\", \"id\": 0, \"tags\": { \"total\": \"$n\" } }"

    private fun reply(vararg elements: String) = "{ \"version\": 0.6, \"elements\": [ ${elements.joinToString(",")} ] }"

    private fun square(south: Double, west: Double, side: Double) =
        arrayOf(south to west, south to west + side, south + side to west + side, south + side to west, south to west)

    private fun shape(layer: Layer, json: String, t: Tile = tile) =
        (Overpass.parse(layer, json, t, 7L) as Overpass.Result.Ok).data as ShapeTile

    @Test fun queries() {
        val b = Bbox(55.74, 37.6, 55.765, 37.645)
        val yards = Overpass.query(Layer.YARDS, b)
        assertTrue(yards, yards.contains("way[highway=service][service!~\"^(parking_aisle|driveway)$\"](55.740000,"))
        assertTrue(Overpass.query(Layer.BUILDINGS, b).endsWith("way[building](55.740000,37.600000,55.765000,37.645000);out ids geom;out count;"))
        val land = Overpass.query(Layer.LAND, b)
        assertEquals(5, Regex("out count;").findAll(land).count())
        assertEquals(2, Regex("out skel geom;").findAll(land).count())
        assertTrue(land, land.contains("rel[natural=water]"))
    }

    @Test fun landHasGreenWaterAndRivers() {
        val json = reply(
            way(*square(lat, lon, d)), count(1),                                         // a park
            relation(                                                                    // a wood with a clearing
                member("outer", lat + 2 * d to lon, lat + 2 * d to lon + 4 * d, lat + 4 * d to lon + 4 * d),
                member("outer", lat + 2 * d to lon, lat + 4 * d to lon, lat + 4 * d to lon + 4 * d),
                member("inner", *square(lat + 2.5 * d, lon + d, d / 2)),
            ),
            count(1),
            way(*square(lat - 3 * d, lon, d)), way(lat to lon, lat + d to lon), count(2), // a pond, and a line that is no area
            count(0),
            way(lat to lon - 2 * d, lat to lon + 2 * d), count(1),                        // a stream
        )
        val t = shape(Layer.LAND, json)
        assertEquals(Layer.LAND, t.layer)
        assertEquals(7L, t.fetchedAtMs)
        val green = t.rings[ShapeTile.GREEN]
        assertEquals(3, green.size)
        fun area(ring: IntArray) = Polygons.area(DoubleArray(ring.size) { ring[it] / GeoMath.E7 })
        assertTrue(area(green[0]) > 0.0) // outlines run counter-clockwise
        assertTrue(area(green[1]) > 0.0)
        assertTrue(area(green[2]) < 0.0) // the clearing is a hole
        assertEquals(1, t.rings[ShapeTile.WATER].size)
        assertEquals(4, t.lines.size)    // the stream: one segment
    }

    @Test fun landIsCutAtTheTileBorder() {
        val json = reply(way(*square(lat, box.east - d, 2 * d)), count(1), count(0), count(0), count(0), count(0))
        val ring = shape(Layer.LAND, json).rings[ShapeTile.GREEN].single()
        val maxLon = ring.filterIndexed { i, _ -> i % 2 == 1 }.max() / GeoMath.E7
        assertEquals(box.east, maxLon, 1e-7)
    }

    @Test fun buildingsBelongToTheTileOfTheirFirstPoint() {
        val small = 0.00002 // a 2 m shed: too small to draw
        val json = reply(
            way(*square(lat, lon, d / 4)),
            way(*square(lat, box.east + d, d / 4)),      // starts in the next tile
            way(*square(lat + d, box.east - d / 8, d / 4)), // starts here, reaches into the next tile: kept whole
            way(*square(lat - d, lon, small)),
            way(lat to lon, lat + d to lon, lat + d to lon + d), // not closed
            count(5),
        )
        val here = shape(Layer.BUILDINGS, json).rings[0]
        assertEquals(2, here.size)
        assertTrue(here[1].filterIndexed { i, _ -> i % 2 == 1 }.max() / GeoMath.E7 > box.east)
        val next = shape(Layer.BUILDINGS, json, Tile(tile.x + 1, tile.y)).rings[0]
        assertEquals(1, next.size)
    }

    @Test fun yardsAreSegmentsInsideTheTile() {
        val json = reply(way(lat to lon, lat + d to lon, lat + d to box.east + d), count(1))
        val t = shape(Layer.YARDS, json)
        assertEquals(0, t.rings.size)
        assertEquals(2 * 4, t.lines.size)
        assertEquals(box.east, t.lines[7] / GeoMath.E7, 1e-7)
    }

    @Test fun rejectsCutAnswers() {
        fun why(layer: Layer, json: String) = (Overpass.parse(layer, json, tile, 0L) as Overpass.Result.Rejected).why
        assertTrue(why(Layer.BUILDINGS, reply(way(*square(lat, lon, d)))).contains("оборван"))
        assertTrue(why(Layer.BUILDINGS, reply(way(*square(lat, lon, d)), count(2))).contains("неполный"))
        assertTrue(why(Layer.LAND, reply(count(0), count(0), count(0))).contains("оборван"))
        assertTrue(why(Layer.YARDS, "{ \"elements\": [], \"remark\": \"runtime error: out of memory\" }").contains("сервер"))
    }
}
