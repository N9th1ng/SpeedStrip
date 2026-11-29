package app.speedstrip.navi

import app.speedstrip.EdgeRect
import org.junit.Assert.assertEquals
import org.junit.Test

class NaviGeometryTest {
    @Test
    fun theCardIsCentredOnTheChosenPoint() {
        assertEquals(EdgeRect(730, 288, 461, 144), NaviGeometry.rect(1920, 720, xPercent = 50, yPercent = 50, sizePercent = 20))
    }

    @Test
    fun theCardStaysInsideTheDisplay() {
        assertEquals(EdgeRect(1459, 0, 461, 144), NaviGeometry.rect(1920, 720, xPercent = 100, yPercent = 0, sizePercent = 20))
        assertEquals(EdgeRect(0, 576, 461, 144), NaviGeometry.rect(1920, 720, xPercent = 0, yPercent = 100, sizePercent = 20))
    }

    @Test
    fun theSizeIsKeptWithinItsLimits() {
        assertEquals(288, NaviGeometry.rect(1920, 720, 50, 50, sizePercent = 100).height)
        assertEquals(72, NaviGeometry.rect(1920, 720, 50, 50, sizePercent = 1).height)
    }
}
