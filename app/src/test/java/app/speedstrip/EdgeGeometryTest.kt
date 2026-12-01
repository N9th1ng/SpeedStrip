package app.speedstrip

import app.speedstrip.car.BsdLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeGeometryTest {
    @Test fun windowCoversSlantPlusWidestBand() {
        // 1920 x 720, slant 7 %, alarm 6 %: 134.4 + 115.2 = 249.6 -> 250 px wide, full height
        assertEquals(EdgeRect(0, 0, 250, 720), EdgeGeometry.windowRect(EdgeSide.LEFT, 1920, 720, 7, 6))
        assertEquals(EdgeRect(1670, 0, 250, 720), EdgeGeometry.windowRect(EdgeSide.RIGHT, 1920, 720, 7, 6))
    }

    @Test fun skewShiftsTheBottomBySlant() {
        assertEquals(0.18667f, EdgeGeometry.skew(1920, 720, 7), 1e-4f)
    }

    @Test fun bandWidthDependsOnLevel() {
        assertEquals(0f, EdgeGeometry.bandWidthPx(BsdLevel.NONE, 1920, 5, 7), 1e-3f)
        assertEquals(96f, EdgeGeometry.bandWidthPx(BsdLevel.QUIET, 1920, 5, 7), 1e-3f)
        assertEquals(134.4f, EdgeGeometry.bandWidthPx(BsdLevel.ALARM, 1920, 5, 7), 1e-3f)
    }

    @Test fun bladeIsPointedAtTheEndsAndFullInTheMiddle() {
        assertEquals(0f, EdgeGeometry.bladeProfile(0f), 1e-6f)
        assertEquals(0f, EdgeGeometry.bladeProfile(1f), 1e-6f)
        assertEquals(1f, EdgeGeometry.bladeProfile(0.5f), 1e-6f)
        assertEquals(1f, EdgeGeometry.bladeProfile(EdgeGeometry.TAPER), 1e-6f)
        assertEquals(0.5f, EdgeGeometry.bladeProfile(EdgeGeometry.TAPER / 2), 1e-4f)
    }

    @Test fun bladeIsSymmetric() {
        assertEquals(EdgeGeometry.bladeProfile(0.1f), EdgeGeometry.bladeProfile(0.9f), 1e-5f)
    }

    @Test fun zeroSlantStillLeavesRoomForTheBand() {
        assertEquals(116, EdgeGeometry.windowRect(EdgeSide.LEFT, 1920, 720, 0, 6).width)
    }
}
