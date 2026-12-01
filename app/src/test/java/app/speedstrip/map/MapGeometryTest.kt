package app.speedstrip.map

import app.speedstrip.EdgeRect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapGeometryTest {
    @Test fun defaultSitsOnTheLeftOfTheHanCluster() {
        assertEquals(
            EdgeRect(127, 194, 360, 360),
            MapGeometry.rect(1920, 720, MapGeometry.DEFAULT_X, MapGeometry.DEFAULT_Y, MapGeometry.DEFAULT_SIZE),
        )
    }

    @Test fun staysInsideTheDisplayAndWithinLimits() {
        assertEquals(EdgeRect(0, 0, 648, 648), MapGeometry.rect(1920, 720, 0, 0, 100)) // size capped at 90 %
        assertEquals(EdgeRect(1776, 576, 144, 144), MapGeometry.rect(1920, 720, 100, 100, 5)) // at least 20 %
    }

    @Test fun rangeGrowsWithSpeed() {
        assertEquals(300f, MapGeometry.rangeM(300, 0f), 0.01f)
        assertEquals(300f, MapGeometry.rangeM(300, 40f), 0.01f)
        assertEquals(480f, MapGeometry.rangeM(300, 75f), 0.01f)
        assertEquals(660f, MapGeometry.rangeM(300, 110f), 0.01f)
        assertEquals(660f, MapGeometry.rangeM(300, 180f), 0.01f)
        assertEquals(860f, MapGeometry.selectRadiusM(300), 0.01f)
    }

    @Test fun rangeStaysWithAutoZoomOffAndGrowsLessWhenTilted() {
        assertEquals(300f, MapGeometry.rangeM(300, 180f, autoZoom = false), 0.01f)
        assertEquals(500f, MapGeometry.selectRadiusM(300, autoZoom = false), 0.01f)
        assertEquals(450f, MapGeometry.rangeM(300, 180f, tilted = true), 0.01f)
        // Tilted: 990 m ahead and 675 m to each side at the widest range, plus the margin.
        assertEquals(1398.2f, MapGeometry.selectRadiusM(300, tiltDeg = 50), 0.5f)
        assertEquals(1500f, MapGeometry.tiltAheadM(900f, 30), 0.01f)
        // Leaned back steeply the map looks further ahead, so that the top of the window is not empty.
        assertEquals(660f, MapGeometry.tiltAheadM(300f, 50), 0.01f)
        assertEquals(900f, MapGeometry.tiltAheadM(300f, 60), 0.01f)
        assertTrue(MapGeometry.selectRadiusM(300, tiltDeg = 60) > MapGeometry.selectRadiusM(300, tiltDeg = 50))
    }

    @Test fun selectsNearbySegmentsInMetres() {
        val lat = 55.75
        val lon = 37.62
        fun e7(v: Double) = Math.round(v * GeoMath.E7).toInt()
        val north100 = lat + 100.0 / GeoMath.METERS_PER_DEG_LAT
        val east2000 = lon + 2000.0 / GeoMath.metersPerDegLon(lat)
        val east2100 = lon + 2100.0 / GeoMath.metersPerDegLon(lat)
        fun way(cls: Int, vararg pts: Int) = RoadWay(1L, cls, 0, -1, -1, pts)
        val tile = RoadTile(
            Tile(0, 0), 0L, emptyArray(),
            arrayOf(
                way(RoadTile.MINOR, e7(lat), e7(lon), e7(north100), e7(lon)),       // 100 m north of the anchor: kept
                way(RoadTile.MIDDLE, e7(lat), e7(east2000), e7(lat), e7(east2100)), // 2 km east: dropped
                way(RoadTile.MAJOR, e7(lat), e7(lon - 0.1), e7(lat), e7(east2000)), // passes through: kept
            ),
        )
        val roads = RoadSelect.near(listOf(tile), lat, lon, radiusM = 500f)
        val a = roads[RoadTile.MINOR]
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 100f), a, 0.05f)
        assertEquals(0, roads[RoadTile.MIDDLE].size)
        assertEquals(4, roads[RoadTile.MAJOR].size)
        assertEquals(2, Scene(lat, lon, roads).segments)
    }

    @Test fun polylinesPointsAndRingsInMetres() {
        val lat = TestRoads.LAT
        val lon = TestRoads.LON
        fun p(x: Double, y: Double) = intArrayOf(TestRoads.e7(TestRoads.latOf(y)), TestRoads.e7(TestRoads.lonOf(x)))
        val line = p(0.0, 0.0) + p(0.0, 50.0) + p(30.0, 50.0)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 50f, 0f, 50f, 30f, 50f), RoadSelect.polyline(line, lat, lon), 0.05f)
        assertEquals(0, RoadSelect.polyline(p(1.0, 1.0), lat, lon).size)
        assertArrayEquals(floatArrayOf(30f, 50f), RoadSelect.point(line[4], line[5], lat, lon), 0.05f)
        val nearRing = p(10.0, 10.0) + p(20.0, 10.0) + p(20.0, 20.0)
        val farRing = p(900.0, 10.0) + p(920.0, 10.0) + p(920.0, 20.0)
        val rings = RoadSelect.rings(listOf(nearRing, farRing), lat, lon, 500f)
        assertEquals(1, rings.size)
        assertArrayEquals(floatArrayOf(10f, 10f, 20f, 10f, 20f, 20f), rings[0], 0.05f)
    }

    @Test fun flatGroundIsNotChangedByAZeroTilt() {
        val c = Tilt.corners(side = 360f, carX = 180f, carY = 252f, groundW = 540f, ahead = 396f, behind = 180f, tiltDeg = 0)
        assertArrayEquals(floatArrayOf(-90f, -144f, 450f, -144f, 450f, 432f, -90f, 432f), c, 0.01f)
    }

    @Test fun tiltedGroundNarrowsAndComesDownAtTheFarEdge() {
        val side = 360f
        val c = Tilt.corners(side, carX = 180f, carY = 252f, groundW = 540f, ahead = 396f, behind = 180f, tiltDeg = 50)
        val farWidth = c[2] - c[0]
        val nearWidth = c[4] - c[6]
        assertTrue("far $farWidth near $nearWidth", farWidth < 540f && nearWidth > 540f)
        assertEquals(180f, (c[0] + c[2]) / 2f, 0.01f) // still centred on the car
        assertTrue("far edge at ${c[1]}", c[1] > -144f && c[1] < 252f) // nearer to the car than when flat
        assertTrue("near edge at ${c[5]}", c[5] > 252f)
        assertTrue(farWidth >= side) // the far edge still spans the window
    }

    @Test fun clipsSegmentsToARectangle() {
        val src = floatArrayOf(
            10f, 10f, 20f, 20f,   // inside
            -10f, 50f, 50f, 50f,  // crosses the left edge
            200f, 0f, 300f, 50f,  // outside
            50f, -20f, 50f, 120f, // crosses top and bottom
            1f, 2f, 3f, 4f,       // beyond the count: ignored
        )
        val out = FloatArray(src.size)
        val n = SegClip.into(src, 16, 0f, 0f, 100f, 100f, out)
        assertEquals(12, n)
        assertArrayEquals(floatArrayOf(10f, 10f, 20f, 20f, 0f, 50f, 50f, 50f, 50f, 0f, 50f, 100f), out.copyOf(n), 0.001f)
    }

    @Test fun palette() {
        assertArrayEquals(intArrayOf(0xFFAEBCD2.toInt(), 0xFFDCE4F0.toInt(), 0xFFFFFFFF.toInt()), MapPalette.roads(0))
        val amber = MapPalette.roads(5)
        assertEquals(0xFFFFC966.toInt(), amber[2])
        assertEquals(0xFFAD8945.toInt(), amber[0])
        assertEquals(0xFFC95CFF.toInt(), MapPalette.route(0))
        assertEquals(MapPalette.route(5), MapPalette.route(99))
        assertEquals(MapPalette.ROAD_NAMES.size, MapPalette.ROUTE_NAMES.size)
    }
}
