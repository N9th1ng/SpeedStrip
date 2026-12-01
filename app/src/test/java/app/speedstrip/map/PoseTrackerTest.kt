package app.speedstrip.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoseTrackerTest {
    private val lat = 55.75
    private val lon = 37.62
    private fun ms(v: Long) = v * 1_000_000L
    private fun north(p: MapPose) = (p.lat - lat) * GeoMath.METERS_PER_DEG_LAT
    private fun east(p: MapPose) = (p.lon - lon) * GeoMath.metersPerDegLon(lat)

    @Test fun nothingBeforeTheFirstFix() {
        assertNull(PoseTracker().pose(ms(1000), null))
    }

    @Test fun movesOnBetweenFixesButNotForLong() {
        val t = PoseTracker()
        t.onFix(MapFix(lat, lon, bearing = 0f, speedMs = 10f, atNanos = ms(1000)), inReverse = false)
        assertEquals(0.0, north(t.pose(ms(1000), null)!!), 0.01)
        assertEquals(5.0, north(t.pose(ms(1500), null)!!), 0.01)
        assertEquals(20.0, north(t.pose(ms(4000), null)!!), 0.01) // coasting stops after 2 s
        assertFalse(t.pose(ms(4000), null)!!.stale)
        assertTrue(t.pose(ms(7000), null)!!.stale)
    }

    @Test fun usesTheCarSpeedWhenGiven() {
        val t = PoseTracker()
        t.onFix(MapFix(lat, lon, 90f, speedMs = 10f, atNanos = ms(0)), false)
        val p = t.pose(ms(1000), carSpeedMs = 20f)!!
        assertEquals(20.0, east(p), 0.01)
        assertEquals(0.0, north(p), 0.01)
    }

    @Test fun aNewFixDoesNotJump() {
        val t = PoseTracker()
        t.onFix(MapFix(lat, lon, 0f, 10f, ms(0)), false)
        val before = t.pose(ms(1000), null)!! // drawn 10 m north
        // The receiver now says the car is only 7 m north.
        val (la, lo) = GeoMath.offset(lat, lon, 0.0, 7.0)
        t.onFix(MapFix(la, lo, 0f, 10f, ms(1000)), false)
        val after = t.pose(ms(1000), null)!!
        assertEquals(north(before), north(after), 0.01)
        // The difference is gone a few seconds later: 7 m plus 2 s of coasting at 10 m/s.
        var p = after
        for (at in 1100L..6000L step 100L) p = t.pose(ms(at), null)!!
        assertEquals(27.0, north(p), 0.1)
    }

    @Test fun headingTurnsTheShortWayAndSettles() {
        val t = PoseTracker()
        t.onFix(MapFix(lat, lon, 350f, 10f, ms(0)), false)
        assertEquals(350f, t.pose(ms(0), null)!!.heading, 0.01f)
        t.onFix(MapFix(lat, lon, 10f, 10f, ms(1000)), false)
        t.pose(ms(1000), null)
        val mid = t.pose(ms(1200), null)!!.heading
        assertTrue("$mid", mid > 350f || mid < 10f) // through north, not through south
        var last = mid
        for (at in 1300L..4000L step 100L) last = t.pose(ms(at), null)!!.heading
        assertEquals(0f, PoseTracker.shortest(last - 10f), 0.5f)
    }

    @Test fun headingIsFrozenWhenSlowOrReversing() {
        val t = PoseTracker()
        t.onFix(MapFix(lat, lon, 90f, 10f, ms(0)), false)
        t.pose(ms(0), null)
        t.onFix(MapFix(lat, lon, 200f, speedMs = 0.5f, atNanos = ms(1000)), false) // standing: GPS course is noise
        assertEquals(90f, t.pose(ms(3000), null)!!.heading, 0.01f)
        t.onFix(MapFix(lat, lon, 270f, speedMs = 3f, atNanos = ms(4000)), inReverse = true) // backing up
        var p = t.pose(ms(4000), null)!!
        for (at in 4100L..5000L step 100L) p = t.pose(ms(at), null)!!
        assertEquals(90f, p.heading, 0.01f)
        assertTrue("${east(p)}", east(p) < -2.0) // moving backwards along the kept heading
    }

    @Test fun angles() {
        assertEquals(350f, PoseTracker.norm(-10f), 0.001f)
        assertEquals(-20f, PoseTracker.shortest(340f), 0.001f)
        assertEquals(20f, PoseTracker.shortest(-340f), 0.001f)
    }
}
