package app.speedstrip.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarStateTest {
    @Test fun gearValues() {
        val g = GearTracker()
        assertEquals(Gear.UNKNOWN, g.current(0))
        assertTrue(g.onSignal("GEAR", "1", 100))
        assertEquals(Gear.PARK, g.current(100))
        assertFalse(g.onSignal("GEAR", "1", 200))
        for (moving in listOf("2", "3", "4")) {
            g.onSignal("GEAR", moving, 300)
            assertEquals(Gear.MOVING, g.current(300))
        }
        g.onSignal("GEAR", "2", 400)
        assertTrue(g.isReverse(400))
        assertFalse(g.onSignal("LCA_L", "1", 500))
    }

    @Test fun serviceValuesAreUnknown() {
        val g = GearTracker()
        for (bad in listOf("65535", "1048575", "-10011", "?status=-1", "?stopped", "9")) {
            g.onSignal("GEAR", "4", 0)
            g.onSignal("GEAR", bad, 10)
            assertEquals(bad, Gear.UNKNOWN, g.current(10))
        }
    }

    @Test fun gearSurvivesAHelperRestartButNotForever() {
        val g = GearTracker(keepMs = 20_000)
        g.onSignal("GEAR", "4", 1_000)
        g.onLine(5_000) // the helper keeps talking: still fresh
        assertEquals(Gear.MOVING, g.current(24_000))
        assertEquals(Gear.UNKNOWN, g.current(25_001))
        g.onLine(30_000) // a new helper's first lines: alive again with the value it had
        assertEquals(Gear.MOVING, g.current(30_000))
    }

    @Test fun simulatedGear() {
        val g = GearTracker()
        g.set(1, 100)
        assertEquals(Gear.PARK, g.current(100))
        g.set(null, 200)
        assertEquals(Gear.UNKNOWN, g.current(200))
    }

    @Test fun naviFlagsGoStaleQuickly() {
        val n = NaviFlagsTracker(staleAfterMs = 3_000)
        n.onLine(1_000)
        assertTrue(n.onSignal(TyreHide.KEY_NAVI, "4", 1_000, holding = false))
        assertEquals(4, n.value(TyreHide.KEY_NAVI, 2_000))
        assertNull(n.value(TyreHide.KEY_NAVI, 4_001))
        n.onLine(5_000)
        n.onSignal(TyreHide.KEY_NAVI, "?status=-1", 5_000, holding = false)
        assertNull(n.value(TyreHide.KEY_NAVI, 5_000))
        assertFalse(n.onSignal("LCA_L", "1", 5_000, holding = false))
    }

    @Test fun countsDropsOnlyWhileHolding() {
        val n = NaviFlagsTracker()
        n.onSignal(TyreHide.KEY_NAVI, "2", 1_000, holding = true)
        n.onSignal(TyreHide.KEY_NAVI, "4", 7_500, holding = true)
        assertEquals(1, n.drops)
        assertEquals(6_500L, n.lastHeldMs)
        n.onSignal(TyreHide.KEY_NAVI, "2", 8_000, holding = true)
        n.onSignal(TyreHide.KEY_NAVI, "4", 9_000, holding = false) // we closed it ourselves
        assertEquals(1, n.drops)
    }

    @Test fun remembersWhereTheFirmwareKeepsAFlag() {
        val n = NaviFlagsTracker()
        assertNull(n.where(TyreHide.KEY_NAVI))
        n.onDef(TyreHide.KEY_NAVI, 1007, 1138753594, "firmware")
        n.onDef(TyreHide.KEY_SCREEN, 1023, 1276174357, "fallback")
        n.onDef("LCA_L", 1038, 1, "firmware")
        assertEquals(NaviFlagsTracker.Where(1007, 1138753594, fromFirmware = true), n.where(TyreHide.KEY_NAVI))
        assertFalse(n.where(TyreHide.KEY_SCREEN)!!.fromFirmware)
        assertNull(n.where("LCA_L"))
    }
}
