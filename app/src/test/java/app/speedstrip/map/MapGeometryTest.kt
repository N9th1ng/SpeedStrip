package app.speedstrip.map

import app.speedstrip.EdgeRect
import org.junit.Assert.assertEquals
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
        assertEquals(2, roads.segments)
        val a = roads.classes[RoadTile.MINOR]
        assertEquals(0f, a[0], 0.05f)
        assertEquals(0f, a[1], 0.05f)
        assertEquals(0f, a[2], 0.05f)
        assertEquals(100f, a[3], 0.05f)
        assertEquals(0, roads.classes[RoadTile.MIDDLE].size)
        assertEquals(4, roads.classes[RoadTile.MAJOR].size)
    }
}
