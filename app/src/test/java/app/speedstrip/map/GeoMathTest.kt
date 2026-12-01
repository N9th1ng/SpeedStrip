package app.speedstrip.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoMathTest {
    // Moscow, Red Square
    private val lat = 55.7539
    private val lon = 37.6208

    @Test fun tileContainsItsPoint() {
        val t = GeoMath.tileOf(lat, lon)
        assertEquals(Tile(4952, 2560), t)
        val b = GeoMath.bbox(t)
        assertTrue(b.contains(lat, lon))
        // about 2.75 km wide and tall at this latitude
        val w = (b.east - b.west) * GeoMath.metersPerDegLon(lat)
        val h = (b.north - b.south) * GeoMath.METERS_PER_DEG_LAT
        assertEquals(2750.0, w, 60.0)
        assertEquals(2750.0, h, 60.0)
    }

    @Test fun neighbouringTilesShareAnEdge() {
        val t = GeoMath.tileOf(lat, lon)
        assertEquals(GeoMath.bbox(t).east, GeoMath.bbox(Tile(t.x + 1, t.y)).west, 1e-12)
        assertEquals(GeoMath.bbox(t).south, GeoMath.bbox(Tile(t.x, t.y + 1)).north, 1e-12)
    }

    @Test fun tilesAroundStartWithTheCentreAndReachTheRadius() {
        val centre = GeoMath.tileOf(lat, lon)
        val b = GeoMath.bbox(centre)
        val midLat = (b.south + b.north) / 2
        val midLon = (b.west + b.east) / 2
        // In the middle of a tile 1 km reaches no neighbour.
        assertEquals(listOf(centre), GeoMath.tilesAround(midLat, midLon, 1000.0))
        // In a corner it reaches three more.
        val corner = GeoMath.tilesAround(b.south + 0.0005, b.west + 0.0005, 1500.0)
        assertEquals(4, corner.size)
        assertEquals(centre, corner[0])
        assertEquals(4, corner.toSet().size)
    }

    @Test fun clipCutsAtTheBorder() {
        val box = Bbox(south = 0.0, west = 0.0, north = 1.0, east = 1.0)
        assertArrayEquals(doubleArrayOf(0.5, 0.5, 0.5, 1.0), GeoMath.clip(0.5, 0.5, 0.5, 2.0, box), 1e-12)
        assertArrayEquals(doubleArrayOf(0.25, 0.0, 0.75, 1.0), GeoMath.clip(0.0, -0.5, 1.0, 1.5, box), 1e-12)
        assertArrayEquals(doubleArrayOf(0.2, 0.2, 0.8, 0.8), GeoMath.clip(0.2, 0.2, 0.8, 0.8, box), 1e-12)
        assertNull(GeoMath.clip(2.0, 2.0, 3.0, 3.0, box))
        assertNull(GeoMath.clip(-1.0, 0.5, -0.1, 0.5, box))
    }

    @Test fun thinKeepsEndsAndDropsClosePoints() {
        val m = 1.0 / GeoMath.METERS_PER_DEG_LAT // one metre north
        val line = doubleArrayOf(lat, lon, lat + 0.5 * m, lon, lat + 1.0 * m, lon, lat + 3.0 * m, lon, lat + 3.2 * m, lon)
        val out = GeoMath.thin(line, 1.5)
        assertEquals(3, out.size / 2)
        assertEquals(lat, out[0], 0.0)
        assertEquals(lat + 3.0 * m, out[2], 1e-12)
        assertEquals(lat + 3.2 * m, out[4], 1e-12) // the last point always stays
    }

    @Test fun offsetMovesByMetres() {
        val (la, lo) = GeoMath.offset(lat, lon, eastM = 100.0, northM = -50.0)
        assertEquals(-50.0, (la - lat) * GeoMath.METERS_PER_DEG_LAT, 1e-6)
        assertEquals(100.0, (lo - lon) * GeoMath.metersPerDegLon(lat), 1e-6)
    }

    @Test fun tilesOfAnAreaNearestFirst() {
        val centre = GeoMath.tileOf(55.7539, 37.6208)
        val area = GeoMath.tilesWithin(55.7539, 37.6208, 20_000.0)
        assertEquals(centre, area.first())
        assertTrue("${area.size} tiles", area.size in 170..230)
        assertEquals(area.size, area.toSet().size)
        // A corner tile of the square around the circle is further than 20 km: not wanted.
        assertTrue(Tile(centre.x - 7, centre.y - 7) !in area)
        assertTrue(Tile(centre.x - 7, centre.y) in area)
        assertEquals(listOf(centre), GeoMath.tilesWithin(55.7539, 37.6208, 10.0))
    }
}
