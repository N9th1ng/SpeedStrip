package app.speedstrip

import app.speedstrip.car.BsdLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The blink runs on plain timer ticks, so it keeps working when the system turns animations off. */
class EdgeBlinkerTest {
    @Test fun alarmAlternatesFullAndLowOnEveryTick() {
        val b = EdgeBlinker()
        assertEquals(1f, b.set(BsdLevel.ALARM), 0f)
        assertTrue(b.blinks)
        assertEquals(EdgeBlinker.LOW, b.tick(), 0f)
        assertEquals(1f, b.tick(), 0f)
    }

    @Test fun quietStaysFullAndDoesNotBlink() {
        val b = EdgeBlinker()
        assertEquals(1f, b.set(BsdLevel.QUIET), 0f)
        assertFalse(b.blinks)
        assertEquals(1f, b.tick(), 0f)
    }

    @Test fun noneIsHidden() {
        val b = EdgeBlinker()
        b.set(BsdLevel.ALARM)
        assertEquals(0f, b.set(BsdLevel.NONE), 0f)
        assertEquals(0f, b.tick(), 0f)
    }

    @Test fun aNewLevelStartsAtFullBrightness() {
        val b = EdgeBlinker()
        b.set(BsdLevel.ALARM)
        b.tick() // low phase
        assertEquals(1f, b.set(BsdLevel.QUIET), 0f)
        assertEquals(1f, b.set(BsdLevel.ALARM), 0f)
    }
}
