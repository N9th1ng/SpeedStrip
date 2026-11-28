package app.speedstrip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StripConfigTest {
    private val cfg = StripConfig(limitKmh = 60, criticalKmh = 65)

    @Test fun belowLimitIsNormal() {
        assertEquals(Zone.NORMAL, cfg.zoneFor(0f))
        assertEquals(Zone.NORMAL, cfg.zoneFor(59f))
        assertEquals(Zone.NORMAL, cfg.zoneFor(59.4f))
    }

    @Test fun fromLimitUpToCriticalIsWarning() {
        assertEquals(Zone.WARNING, cfg.zoneFor(59.5f)) // shown as 60 on the speedometer
        assertEquals(Zone.WARNING, cfg.zoneFor(60f))
        assertEquals(Zone.WARNING, cfg.zoneFor(64f))
        assertEquals(Zone.WARNING, cfg.zoneFor(64.4f))
    }

    @Test fun criticalAndAboveIsCritical() {
        assertEquals(Zone.CRITICAL, cfg.zoneFor(64.5f))
        assertEquals(Zone.CRITICAL, cfg.zoneFor(65f))
        assertEquals(Zone.CRITICAL, cfg.zoneFor(180f))
    }

    @Test fun equalThresholdsSkipWarning() {
        val c = StripConfig(limitKmh = 70, criticalKmh = 70)
        assertEquals(Zone.NORMAL, c.zoneFor(69f))
        assertEquals(Zone.CRITICAL, c.zoneFor(70f))
    }

    @Test fun oddInputsDoNotCrash() {
        assertEquals(Zone.NORMAL, cfg.zoneFor(Float.NaN))
        assertEquals(Zone.WARNING, cfg.zoneFor(-61f)) // some cars report reverse as negative
    }

    @Test fun colorsFollowZones() {
        val c = StripConfig(normalColor = 1, warningColor = 2, criticalColor = 3)
        assertEquals(1, c.colorForSpeed(10f))
        assertEquals(2, c.colorForSpeed(61f))
        assertEquals(3, c.colorForSpeed(99f))
    }

    @Test fun validation() {
        assertNull(StripConfig.validate(60, 65))
        assertNull(StripConfig.validate(60, 60))
        assertNotNull(StripConfig.validate(65, 60))
        assertNotNull(StripConfig.validate(null, 65))
        assertNotNull(StripConfig.validate(0, 65))
        assertNotNull(StripConfig.validate(60, 301))
    }
}
