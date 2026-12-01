package app.speedstrip.map

import app.speedstrip.map.TestRoads.fix
import app.speedstrip.map.TestRoads.way
import app.speedstrip.navi.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePreviewTest {
    /**
     * «Главная» runs north from (0, 0) to (0, 600). «Первая» crosses it at 200 m, «Вторая» at 400 m
     * (both run east-west, 300 m each way). At 600 m the road ends in a T with «Третья».
     */
    private val town = RoadNet(
        listOf(
            TestRoads.tile(
                way(1, 0.0 to 0.0, 0.0 to 200.0, 0.0 to 400.0, 0.0 to 600.0, name = "Главная улица"),
                way(2, -300.0 to 200.0, 0.0 to 200.0, 300.0 to 200.0, name = "Первая улица"),
                way(3, -300.0 to 400.0, 0.0 to 400.0, 300.0 to 400.0, name = "Вторая улица"),
                way(4, -300.0 to 600.0, 0.0 to 600.0, 300.0 to 600.0, name = "Третья улица"),
            ),
        ),
    )

    private fun matchAt(net: RoadNet, x: Double, y: Double, bearing: Float = 0f) =
        RoadMatcher().update(net, fix(x, y, bearing), false)!!

    private fun endOf(line: IntArray) = TestRoads.east(line[line.size - 1]) to TestRoads.north(line[line.size - 2])

    private fun assertPoint(expected: Pair<Double, Double>, actual: Pair<Double, Double>) {
        assertEquals(expected.first, actual.first, 0.6)
        assertEquals(expected.second, actual.second, 0.6)
    }

    @Test fun findsTheTurnOntoTheNamedStreet() {
        val p = RoutePreview()
        // 50 m up the main street; Navigator: "in 330 m onto Вторая" (really 350: it rounds).
        val s = p.update(town, matchAt(town, 0.0, 50.0), RouteHint(330f, "ул. Вторая", false, Side.RIGHT), 800f)!!
        assertEquals(Outcome.ANCHOR, s.outcome)
        assertPoint(0.0 to 50.0, TestRoads.east(s.line[1]) to TestRoads.north(s.line[0]))
        assertPoint(0.0 to 400.0, endOf(s.line))
        assertPoint(0.0 to 400.0, TestRoads.east(s.marker!![1]) to TestRoads.north(s.marker!![0]))
        // To the right only, 150 m along the street.
        assertEquals(1, s.onto.size)
        assertPoint(150.0 to 400.0, endOf(s.onto[0]))
        assertTrue(p.note, p.note.contains("Вторая"))
    }

    @Test fun marksBothWaysWhenTheSideIsUnknown() {
        val s = RoutePreview().update(town, matchAt(town, 0.0, 50.0), RouteHint(150f, "Первая улица", false, Side.UNKNOWN), 800f)!!
        assertEquals(Outcome.ANCHOR, s.outcome)
        assertPoint(0.0 to 200.0, endOf(s.line))
        assertEquals(listOf(-80.0, 80.0), s.onto.map { Math.round(endOf(it).first).toDouble() }.sorted())
        val left = RoutePreview().update(town, matchAt(town, 0.0, 50.0), RouteHint(150f, "Первая улица", false, Side.LEFT), 800f)!!
        assertPoint(-150.0 to 200.0, endOf(left.onto.single()))
    }

    @Test fun namedStreetNotFoundDrawsAheadWithoutMarker() {
        val p = RoutePreview()
        val s = p.update(town, matchAt(town, 0.0, 50.0), RouteHint(300f, "Садовая улица", false, Side.LEFT), 800f)!!
        assertEquals(Outcome.AHEAD_ONLY, s.outcome)
        assertNull(s.marker)
        assertTrue(s.onto.isEmpty())
        assertPoint(0.0 to 350.0, endOf(s.line))
        assertTrue(p.note, p.note.contains("не найдена"))
    }

    @Test fun withoutAStreetTheLineEndsInAMarkerAtTheDistance() {
        val s = RoutePreview().update(town, matchAt(town, 0.0, 50.0), RouteHint(120f, null, false, Side.UNKNOWN), 800f)!!
        assertEquals(Outcome.AHEAD_MARK, s.outcome)
        assertPoint(0.0 to 170.0, endOf(s.line))
        assertPoint(0.0 to 170.0, TestRoads.east(s.marker!![1]) to TestRoads.north(s.marker!![0]))
    }

    @Test fun theEndOfTheRoadIsWhereAnUnnamedManeuverIs() {
        // "In 530 m" from 50 m: the road ends at 600 in a T, 20 m further than said.
        val s = RoutePreview().update(town, matchAt(town, 0.0, 50.0), RouteHint(530f, null, false, Side.UNKNOWN), 800f)!!
        assertEquals(Outcome.AHEAD_MARK, s.outcome)
        assertPoint(0.0 to 580.0, endOf(s.line))
    }

    @Test fun stopsAtADoubtfulFork() {
        // The road splits at 200 m into two unnamed branches 12 degrees either side.
        val fork = RoadNet(
            listOf(
                TestRoads.tile(
                    way(1, 0.0 to 0.0, 0.0 to 200.0, name = "Шоссе"),
                    way(2, 0.0 to 200.0, -62.0 to 493.0),
                    way(3, 0.0 to 200.0, 62.0 to 493.0),
                ),
            ),
        )
        val p = RoutePreview()
        val s = p.update(fork, matchAt(fork, 0.0, 50.0), RouteHint(400f, null, false, Side.UNKNOWN), 800f)!!
        assertEquals(Outcome.FORK, s.outcome)
        assertNull(s.marker)
        assertPoint(0.0 to 200.0, endOf(s.line))
        assertTrue(p.note, p.note.contains("развилка"))
    }

    @Test fun followsTheSameNameThroughABendAndANewNameStraightOn() {
        // The street bends 60 degrees right at 200 m keeping its name, and a lane goes straight on;
        // further on its name changes at a crossroads, straight ahead.
        val net = RoadNet(
            listOf(
                TestRoads.tile(
                    way(1, 0.0 to 0.0, 0.0 to 200.0, name = "Кривая улица"),
                    way(2, 0.0 to 200.0, 173.2 to 300.0, name = "Кривая улица"),
                    way(3, 0.0 to 200.0, 0.0 to 400.0, name = "Тихий переулок"),
                    way(4, 173.2 to 300.0, 346.4 to 400.0, name = "Новая улица"),
                    way(5, 173.2 to 300.0, 73.2 to 473.2, name = "Боковая улица"),
                ),
            ),
        )
        val s = RoutePreview().update(net, matchAt(net, 0.0, 100.0), RouteHint(450f, null, false, Side.UNKNOWN), 900f)!!
        assertEquals(Outcome.AHEAD_MARK, s.outcome)
        // 100 m to the bend, 200 m of the bend, 150 m onto the street straight ahead.
        assertPoint(173.2 + 129.9 to 300.0 + 75.0, endOf(s.line))
    }

    @Test fun theSideOfTheArrowPicksTheCarriageway() {
        // A divided avenue crosses 300 m ahead: its near carriageway (y = 300) runs east only,
        // the far one (y = 320) west only.
        val net = RoadNet(
            listOf(
                TestRoads.tile(
                    way(1, 0.0 to 0.0, 0.0 to 300.0, 0.0 to 320.0, 0.0 to 500.0, name = "Главная улица"),
                    way(2, -300.0 to 300.0, 0.0 to 300.0, 300.0 to 300.0, name = "Широкий проспект", oneWay = true),
                    way(3, 300.0 to 320.0, 0.0 to 320.0, -300.0 to 320.0, name = "Широкий проспект", oneWay = true),
                ),
            ),
        )
        // "In 250 m" is nearer to the first carriageway, but the arrow points left: the far one is meant.
        val left = RoutePreview().update(net, matchAt(net, 0.0, 50.0), RouteHint(250f, "Широкий пр-т", false, Side.LEFT), 800f)!!
        assertEquals(Outcome.ANCHOR, left.outcome)
        assertPoint(0.0 to 320.0, endOf(left.line))
        assertPoint(-150.0 to 320.0, endOf(left.onto.single()))
        val right = RoutePreview().update(net, matchAt(net, 0.0, 50.0), RouteHint(270f, "Широкий пр-т", false, Side.RIGHT), 800f)!!
        assertPoint(0.0 to 300.0, endOf(right.line))
        assertPoint(150.0 to 300.0, endOf(right.onto.single()))
        // Without a side the nearer junction is taken.
        val unknown = RoutePreview().update(net, matchAt(net, 0.0, 50.0), RouteHint(250f, "Широкий пр-т", false, Side.UNKNOWN), 800f)!!
        assertPoint(0.0 to 300.0, endOf(unknown.line))
    }

    @Test fun aForkBeyondTheManeuverDoesNotHideIt() {
        val fork = RoadNet(
            listOf(
                TestRoads.tile(
                    way(1, 0.0 to 0.0, 0.0 to 200.0, name = "Шоссе"),
                    way(2, 0.0 to 200.0, -62.0 to 493.0),
                    way(3, 0.0 to 200.0, 62.0 to 493.0),
                ),
            ),
        )
        // "In 120 m" from 50 m: the fork at 200 m is past the maneuver (within its tolerance, though).
        val s = RoutePreview().update(fork, matchAt(fork, 0.0, 50.0), RouteHint(120f, null, false, Side.UNKNOWN), 800f)!!
        assertEquals(Outcome.AHEAD_MARK, s.outcome)
        assertPoint(0.0 to 170.0, endOf(s.line))
    }

    @Test fun beyondTheMapTheLineHasNoMarker() {
        val s = RoutePreview().update(town, matchAt(town, 0.0, 50.0), RouteHint(5000f, null, false, Side.UNKNOWN), 300f)!!
        assertEquals(Outcome.AHEAD_ONLY, s.outcome)
        assertNull(s.marker)
    }

    @Test fun aCameraAlertKeepsTheTurnAndFindsNoNewOne() {
        val p = RoutePreview()
        val camera = RouteHint(120f, "Камера контроля скорости", true, Side.UNKNOWN)
        assertNull(p.update(town, matchAt(town, 0.0, 50.0), camera, 800f))
        assertEquals(Outcome.ANCHOR, p.update(town, matchAt(town, 0.0, 50.0), RouteHint(350f, "Вторая улица", false, Side.LEFT), 800f)!!.outcome)
        val kept = p.update(town, matchAt(town, 0.0, 100.0), camera, 800f)!!
        assertEquals(Outcome.ANCHOR, kept.outcome)
        assertPoint(0.0 to 400.0, endOf(kept.line))
    }

    @Test fun theTurnIsDroppedOnceItIsBehindOrTheHintChanges() {
        val p = RoutePreview()
        val hint = RouteHint(350f, "Вторая улица", false, Side.LEFT)
        assertEquals(Outcome.ANCHOR, p.update(town, matchAt(town, 0.0, 50.0), hint, 800f)!!.outcome)
        // The car turned left onto the street: the old hint no longer puts a turn anywhere.
        val after = p.update(town, matchAt(town, -30.0, 400.0, bearing = 270f), RouteHint(0f, "Вторая улица", false, Side.LEFT), 800f)
        assertTrue(after == null || after.outcome != Outcome.ANCHOR)
        // A new hint for another street replaces the turn.
        assertEquals(Outcome.ANCHOR, p.update(town, matchAt(town, 0.0, 50.0), hint, 800f)!!.outcome)
        val other = p.update(town, matchAt(town, 0.0, 60.0), RouteHint(140f, "Первая улица", false, Side.RIGHT), 800f)!!
        assertPoint(0.0 to 200.0, endOf(other.line))
    }

    @Test fun nothingWithoutAHintOrASureMatch() {
        val p = RoutePreview()
        assertNull(p.update(town, matchAt(town, 0.0, 50.0), null, 800f))
        assertNull(p.update(town, null, RouteHint(300f, null, false, Side.UNKNOWN), 800f))
        val unsure = matchAt(town, 0.0, 50.0).copy(confident = false)
        assertNull(p.update(town, unsure, RouteHint(300f, null, false, Side.UNKNOWN), 800f))
        assertNull(p.update(town, matchAt(town, 0.0, 50.0), RouteHint(null, "Вторая улица", false, Side.LEFT), 800f))
        assertNotNull(p.note)
    }
}
