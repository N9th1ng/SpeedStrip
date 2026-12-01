package app.speedstrip.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolygonsTest {
    private val box = Bbox(south = 10.0, west = 20.0, north = 11.0, east = 21.0)

    private fun square(south: Double, west: Double, north: Double, east: Double) =
        doubleArrayOf(south, west, south, east, north, east, north, west) // counter-clockwise

    @Test fun cutsARingAtTheBox() {
        // A square over the north-east corner of the box: a quarter of it is left.
        val cut = Polygons.clip(square(10.5, 20.5, 11.5, 21.5), box)!!
        assertEquals(4, cut.size / 2)
        assertEquals(10.5, cut.filterIndexed { i, _ -> i % 2 == 0 }.min(), 1e-9)
        assertEquals(11.0, cut.filterIndexed { i, _ -> i % 2 == 0 }.max(), 1e-9)
        assertEquals(20.5, cut.filterIndexed { i, _ -> i % 2 == 1 }.min(), 1e-9)
        assertEquals(21.0, cut.filterIndexed { i, _ -> i % 2 == 1 }.max(), 1e-9)
        assertTrue(Polygons.area(cut) > 0.0) // the direction is kept
    }

    @Test fun insideStaysOutsideGoes() {
        val inside = square(10.2, 20.2, 10.4, 20.4)
        assertArrayEquals(inside, Polygons.clip(inside, box)!!, 1e-12)
        assertNull(Polygons.clip(square(12.0, 20.2, 12.5, 20.4), box))
        // A ring around the whole box becomes the box.
        val around = Polygons.clip(square(9.0, 19.0, 12.0, 22.0), box)!!
        assertEquals(4, around.size / 2)
    }

    @Test fun stitchesPiecesGivenInAnyDirection() {
        val a = doubleArrayOf(0.0, 0.0, 0.0, 1.0)
        val b = doubleArrayOf(1.0, 1.0, 0.0, 1.0) // runs backwards
        val c = doubleArrayOf(1.0, 1.0, 1.0, 0.0, 0.0, 0.0)
        val rings = Polygons.stitch(listOf(a, b, c))
        assertEquals(1, rings.size)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 0.0), rings[0], 1e-12)
    }

    @Test fun keepsClosedPiecesAndDropsOpenChains() {
        val closed = doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 0.0, 0.0)
        val dangling = doubleArrayOf(5.0, 5.0, 5.0, 6.0)
        val other = doubleArrayOf(5.0, 6.0, 6.0, 6.0)
        val rings = Polygons.stitch(listOf(dangling, closed, other))
        assertEquals(1, rings.size)
        assertEquals(3, rings[0].size / 2)
    }

    @Test fun areaAndDirection() {
        val lat = 55.75
        val dLat = 100.0 / GeoMath.METERS_PER_DEG_LAT
        val dLon = 200.0 / GeoMath.metersPerDegLon(lat)
        val ccw = square(lat, 37.0, lat + dLat, 37.0 + dLon)
        assertEquals(20_000.0, Polygons.area(ccw), 20.0)
        val cw = Polygons.oriented(ccw, ccw = false)
        assertEquals(-20_000.0, Polygons.area(cw), 20.0)
        assertTrue(Polygons.oriented(ccw, ccw = true) === ccw)
        assertArrayEquals(ccw, Polygons.open(ccw + doubleArrayOf(ccw[0], ccw[1])), 1e-12)
    }
}
