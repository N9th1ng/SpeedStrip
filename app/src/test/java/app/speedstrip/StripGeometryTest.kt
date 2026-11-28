package app.speedstrip

import org.junit.Assert.assertEquals
import org.junit.Test

class StripGeometryTest {
    @Test fun defaultIsFullWidthTopBand() {
        assertEquals(StripRect(0, 0, 1920, 57), StripGeometry.rect(1920, 720, 0, 0, 100, 8))
    }

    @Test fun offsetsAndWidth() {
        // 10 % from the left, 5 % from the top, 50 % wide, 10 % high
        assertEquals(StripRect(192, 36, 960, 72), StripGeometry.rect(1920, 720, 10, 5, 50, 10))
    }

    @Test fun neverLeavesTheDisplay() {
        val r = StripGeometry.rect(1920, 720, 90, 90, 100, 40)
        assertEquals(1728, r.left)
        assertEquals(1920 - 1728, r.width)
        assertEquals(648, r.top)
        assertEquals(720 - 648, r.height)
    }

    @Test fun clampsSillyValues() {
        val r = StripGeometry.rect(1920, 720, -5, 500, 0, 0)
        assertEquals(0, r.left)
        assertEquals(648, r.top)          // offset capped at 90 %
        assertEquals(192, r.width)        // width at least 10 %
        assertEquals(7, r.height)         // height at least 1 % (and never under 4 px)
    }
}
