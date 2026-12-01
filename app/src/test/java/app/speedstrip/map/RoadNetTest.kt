package app.speedstrip.map

import app.speedstrip.map.TestRoads.way
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadNetTest {
    /** A north-south street (two-way) with a one-way side street leaving east from its middle. */
    private val net = RoadNet(
        listOf(
            TestRoads.tile(
                way(1, 0.0 to 0.0, 0.0 to 100.0, 0.0 to 200.0, name = "Главная"),
                way(2, 0.0 to 100.0, 80.0 to 100.0, name = "Боковая", oneWay = true),
            ),
        ),
    )

    private fun names(halves: IntArray) = halves.map { net.name(it) + (if (it and 1 == 0) "+" else "-") }.sorted()

    @Test fun halfEdgesHaveDirections() {
        assertEquals(3, net.size)
        assertEquals(0f, net.bearing(0), 0.1f)   // first segment northwards
        assertEquals(180f, net.bearing(1), 0.1f) // and back
        assertEquals(100f, net.lengthM(0), 0.1f)
        assertEquals(90f, net.bearing(4), 0.1f)  // the side street eastwards
        assertTrue(net.allowed(4))
        assertFalse(net.allowed(5))              // not against the one-way
    }

    @Test fun junctionOffersTheWaysOutButNotStraightBack() {
        // Arriving at the junction from the south: on along the main street or right into the side street.
        assertEquals(listOf("Боковая+", "Главная+"), names(net.out(0)))
        // Arriving from the north: on south or left into the side street.
        assertEquals(listOf("Боковая+", "Главная-"), names(net.out(3)))
        // The far end of the one-way street is a dead end (no way back against it).
        assertEquals(0, net.out(4).size)
        // The end of the main street: only the way back, which is not offered.
        assertEquals(0, net.out(2).size)
    }

    @Test fun tilesJoinAtTheirSharedPoint() {
        val a = TestRoads.tile(way(1, 0.0 to 0.0, 100.0 to 0.0, name = "А"), tile = Tile(0, 0))
        val b = TestRoads.tile(way(1, 100.0 to 0.0, 200.0 to 0.0, name = "А"), tile = Tile(1, 0))
        val joined = RoadNet(listOf(a, b))
        val out = joined.out(0)
        assertEquals(1, out.size)
        assertEquals(90f, joined.bearing(out[0]), 0.1f)
        assertEquals(b, joined.tileOf(out[0]))
    }

    @Test fun findsSegmentsNearAPoint() {
        val lat = TestRoads.latOf(50.0)
        assertEquals(listOf(0), net.near(lat, TestRoads.lonOf(20.0), 35f).toList())
        assertEquals(0, net.near(lat, TestRoads.lonOf(200.0), 35f).size)
        val p = net.project(0, lat, TestRoads.lonOf(20.0))
        assertEquals(50f, p[0], 0.1f)
        assertEquals(100f, p[1], 0.1f)
        assertEquals(20f, p[2], 0.1f)
        // Beside the junction all three segments are in reach.
        assertEquals(3, net.near(TestRoads.latOf(100.0), TestRoads.lonOf(5.0), 35f).size)
    }

    @Test fun turns() {
        assertEquals(20f, RoadNet.turn(350f, 10f), 0.001f)
        assertEquals(-20f, RoadNet.turn(10f, 350f), 0.001f)
        assertEquals(90f, RoadNet.turn(0f, 90f), 0.001f)
        assertEquals(180f, RoadNet.turn(0f, 180f), 0.001f)
    }
}
