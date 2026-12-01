package app.speedstrip.map

import app.speedstrip.map.TestRoads.fix
import app.speedstrip.map.TestRoads.way
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadMatcherTest {
    private fun net(vararg ways: TestRoads.Spec) = RoadNet(listOf(TestRoads.tile(*ways)))

    @Test fun snapsToTheStreetUnderTheCar() {
        val net = net(way(1, 0.0 to 0.0, 0.0 to 300.0, name = "Главная"))
        val m = RoadMatcher().update(net, fix(4.0, 120.0, bearing = 2f), false)!!
        assertEquals("Главная", m.name)
        assertTrue(m.confident)
        assertEquals(0, m.half and 1) // driving north = along the points
        assertEquals(120f, m.alongM, 0.2f)
        assertEquals(0.0, (m.lon - TestRoads.LON) * GeoMath.metersPerDegLon(TestRoads.LAT), 0.1)
        // The same street southwards is the other half-edge, measured from its own start.
        val back = RoadMatcher().update(net, fix(4.0, 120.0, bearing = 181f), false)!!
        assertEquals(1, back.half and 1)
        assertEquals(180f, back.alongM, 0.2f)
    }

    @Test fun nothingWithoutARoadNearby() {
        val net = net(way(1, 0.0 to 0.0, 0.0 to 300.0, name = "Главная"))
        assertNull(RoadMatcher().update(net, fix(60.0, 100.0, bearing = 0f), false))
    }

    @Test fun keepsItsCarriagewayWhenTheGpsDrifts() {
        // Two one-way carriageways 14 m apart: northbound at x = 0, southbound at x = -14; a parallel street at x = 16.
        val net = net(
            way(1, 0.0 to 0.0, 0.0 to 400.0, name = "Проспект", oneWay = true),
            way(2, -14.0 to 400.0, -14.0 to 0.0, name = "Проспект", oneWay = true),
            way(3, 16.0 to 0.0, 16.0 to 400.0, name = "Дублёр"),
        )
        val m = RoadMatcher()
        assertEquals(1L, m.update(net, fix(1.0, 50.0, 0f), false)!!.wayId)
        // Drifting 9 m towards the parallel street: still the avenue, and still sure of it.
        val drift = m.update(net, fix(9.0, 60.0, 0f), false)!!
        assertEquals(1L, drift.wayId)
        assertTrue(drift.confident)
        // Drifting towards the other carriageway: it runs the other way, so it is never taken.
        assertEquals(1L, m.update(net, fix(-10.0, 70.0, 0f), false)!!.wayId)
    }

    @Test fun crossStreetIsNotTakenWhileDrivingStraight() {
        val net = net(
            way(1, 0.0 to 0.0, 0.0 to 200.0, name = "Главная"),
            way(2, -100.0 to 100.0, 100.0 to 100.0, name = "Поперечная"),
        )
        val m = RoadMatcher()
        for (y in listOf(80.0, 95.0, 100.0, 105.0, 120.0)) {
            val r = m.update(net, fix(1.0, y, 0f), false)!!
            assertEquals("at $y", "Главная", r.name)
            assertTrue("at $y", r.confident)
        }
    }

    @Test fun followsASlipRoadOnceTheCarHasTakenIt() {
        // A slip road leaves the main road at (0, 100), 15 degrees to the right.
        val net = net(
            way(1, 0.0 to 0.0, 0.0 to 100.0, 0.0 to 400.0, name = "Шоссе", oneWay = true),
            way(2, 0.0 to 100.0, 77.6 to 389.8, oneWay = true),
        )
        // Going straight on: the main road all the way.
        val straight = RoadMatcher()
        for (y in 60..200 step 10) assertEquals("at $y", 1L, straight.update(net, fix(0.5, y.toDouble(), 0f), false)!!.wayId)
        // Taking the slip road: the match follows within a few fixes and is sure of it again.
        val slip = RoadMatcher()
        slip.update(net, fix(0.0, 90.0, 0f), false)
        var m: RoadMatch? = null
        for (d in 10..150 step 10) {
            m = slip.update(net, fix(d * 0.2588, 100.0 + d * 0.9659, 15f), false)
        }
        assertEquals(2L, m!!.wayId)
        assertTrue(m.confident)
    }

    @Test fun twoRoadsThatFitEquallyAreNotTrusted() {
        // Two differently named streets 6 m apart running the same way, the car between them.
        val net = net(
            way(1, 0.0 to 0.0, 0.0 to 300.0, name = "Первая"),
            way(2, 6.0 to 0.0, 6.0 to 300.0, name = "Вторая"),
        )
        assertFalse(RoadMatcher().update(net, fix(3.2, 100.0, 0f), false)!!.confident)
    }

    @Test fun aServiceRoadWithTheSameNameBesideTheCarIsADoubt() {
        // The main road and its service road 7 m apart, both called the same, the car between them.
        val net = net(
            way(1, 0.0 to 0.0, 0.0 to 150.0, name = "Проспект", oneWay = true),
            way(2, 0.0 to 150.0, 0.0 to 300.0, name = "Проспект", oneWay = true),
            way(3, 7.0 to 0.0, 7.0 to 300.0, name = "Проспект", oneWay = true),
        )
        assertFalse(RoadMatcher().update(net, fix(3.4, 100.0, 0f), false)!!.confident)
        // Right on the main road it is trusted, also where one piece of it ends and the next begins.
        assertTrue(RoadMatcher().update(net, fix(-4.0, 100.0, 0f), false)!!.confident)
        assertTrue(RoadMatcher().update(net, fix(-4.0, 150.5, 0f), false)!!.confident)
    }

    @Test fun withoutACourseTheMatchIsNotTrusted() {
        val net = net(way(1, 0.0 to 0.0, 0.0 to 300.0, name = "Главная"))
        // The car has not moved since the start: which way it faces along the street is unknown.
        val m = RoadMatcher()
        val standing = m.update(net, fix(1.0, 100.0, bearing = null, speedMs = 0f), false)!!
        assertEquals("Главная", standing.name)
        assertFalse(standing.confident)
        assertFalse(m.update(net, fix(1.0, 100.0, bearing = 180f, speedMs = 0.4f), false)!!.confident)
        // Once it drives, the course settles it.
        val driving = m.update(net, fix(1.0, 95.0, bearing = 180f, speedMs = 5f), false)!!
        assertTrue(driving.confident)
        assertEquals(1, driving.half and 1)
    }

    @Test fun standingStillOrReversingKeepsTheMatch() {
        val net = net(
            way(1, 0.0 to 0.0, 0.0 to 200.0, name = "Главная"),
            way(2, -100.0 to 100.0, 100.0 to 100.0, name = "Поперечная"),
        )
        val m = RoadMatcher()
        val first = m.update(net, fix(0.0, 98.0, 0f), false)!!
        // Stopped at the crossroads: the GPS course swings round, the position wanders.
        assertEquals(first, m.update(net, fix(3.0, 101.0, bearing = 95f, speedMs = 0.3f), false))
        assertEquals(first, m.update(net, fix(3.0, 101.0, bearing = 95f, speedMs = 3f), inReverse = true))
        assertEquals(first, m.update(net, fix(3.0, 101.0, bearing = null, speedMs = 5f), false))
    }

    @Test fun streetNameChangesAfterTwoMatches() {
        val label = StreetLabel()
        assertNull(label.update("Главная")) // the first sight of a name waits for a second one
        assertEquals("Главная", label.update("Главная"))
        assertEquals("Главная", label.update("Поперечная")) // one stray match
        assertEquals("Главная", label.update("Главная"))
        assertEquals("Главная", label.update("Поперечная"))
        assertEquals("Поперечная", label.update("Поперечная"))
        assertNull(label.update(null))
    }
}
