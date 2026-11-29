package app.speedstrip.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlindSpotTrackerTest {
    @Test fun rawValuesMapToLevels() {
        assertEquals(BsdLevel.NONE, BsdLevel.fromRaw("0"))
        assertEquals(BsdLevel.QUIET, BsdLevel.fromRaw("1"))
        assertEquals(BsdLevel.ALARM, BsdLevel.fromRaw("2"))
        for (odd in listOf("3", "65535", "?status=-1", "", null)) {
            assertEquals("raw $odd", BsdLevel.NONE, BsdLevel.fromRaw(odd))
        }
    }

    @Test fun signalsSetTheirSideAndReportChanges() {
        val t = BlindSpotTracker()
        t.onLine(1_000L)
        assertTrue(t.onSignal("LCA_R", "1"))
        assertFalse(t.onSignal("LCA_R", "1"))
        assertEquals(BsdSides(BsdLevel.NONE, BsdLevel.QUIET), t.current(1_000L))
        assertFalse(t.onSignal("BSD", "2"))
        assertTrue(t.onSignal("LCA_L", "2"))
        assertEquals(BsdSides(BsdLevel.ALARM, BsdLevel.QUIET), t.current(1_000L))
    }

    @Test fun silenceTurnsEverythingOff() {
        val t = BlindSpotTracker()
        t.onLine(1_000L)
        t.onSignal("LCA_L", "2")
        assertEquals(BsdLevel.ALARM, t.current(2_400L).left)
        assertEquals(BsdSides.OFF, t.current(2_501L))
    }

    @Test fun resetClears() {
        val t = BlindSpotTracker()
        t.onLine(1_000L)
        t.onSignal("LCA_R", "2")
        t.reset()
        t.onLine(1_100L)
        assertEquals(BsdSides.OFF, t.current(1_100L))
    }
}
