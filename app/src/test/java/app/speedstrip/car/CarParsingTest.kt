package app.speedstrip.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarParsingTest {

    // Synthetic `dumpsys display` excerpt in the Android 12 format.
    private val android12 = """
        Display Devices: size=3
          DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", 1920 x 1200, modeId 1, density 240, type INTERNAL, state ON, FLAG_DEFAULT_DISPLAY, FLAG_SECURE}
          DisplayDeviceInfo{"fission_bg_XDJAScreenProjection_0": uniqueId="virtual:com.byd.containerservice,1000,fission_bg_XDJAScreenProjection_0,0", 1920 x 720, modeId 2, density 320, type VIRTUAL, state ON, owner com.byd.containerservice (uid 1000), FLAG_PRIVATE, FLAG_PRESENTATION}
          DisplayDeviceInfo{"fission_bg_XDJAScreenProjection_1": uniqueId="virtual:com.byd.containerservice,1000,fission_bg_XDJAScreenProjection_1,0", 1280 x 480, modeId 3, density 320, type VIRTUAL, state ON, owner com.byd.containerservice (uid 1000), FLAG_PRIVATE, FLAG_PRESENTATION}
          DisplayDeviceInfo{"OtherAppSurface": uniqueId="virtual:com.example,10123,OtherAppSurface,0", 800 x 600, type VIRTUAL, state ON, owner com.example (uid 10123), FLAG_PRIVATE}
        Logical Displays: size=4
          Display 0:
            mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0", displayGroupId 0, FLAG_SECURE, FLAG_TRUSTED, real 1920 x 1200, largest app 1920 x 1200}
          Display 2:
            mBaseDisplayInfo=DisplayInfo{"fission_bg_XDJAScreenProjection_0", displayId 2", displayGroupId 0, FLAG_PRIVATE, FLAG_PRESENTATION, real 1920 x 720}
            mOverrideDisplayInfo=DisplayInfo{"fission_bg_XDJAScreenProjection_0", displayId 2", displayGroupId 0, real 1920 x 720}
          Display 3:
            mBaseDisplayInfo=DisplayInfo{"fission_bg_XDJAScreenProjection_1", displayId 3", displayGroupId 0, FLAG_PRIVATE, FLAG_PRESENTATION, real 1280 x 480}
          Display 7:
            mBaseDisplayInfo=DisplayInfo{"OtherAppSurface", displayId 7", displayGroupId 0, FLAG_PRIVATE, real 800 x 600}
    """.trimIndent()

    @Test fun parsesAndroid12() {
        val d = DumpsysDisplays.parse(android12)
        assertEquals(listOf(0, 2, 3, 7), d.map { it.id })
        val p1 = d.first { it.id == 3 }
        assertEquals("fission_bg_XDJAScreenProjection_1", p1.name)
        assertEquals(1280, p1.width)
        assertEquals(480, p1.height)
        assertEquals(1000, p1.ownerUid)
        assertTrue("FLAG_PRIVATE" in p1.flags)
        assertTrue(d.first { it.id == 7 }.ownedByOtherApp)
    }

    @Test fun parsesAndroid10Format() {
        val raw = """
            mBaseDisplayInfo=DisplayInfo{"Built-in Screen, displayId 0", uniqueId "local:0", app 1920 x 1080, real 1920 x 1080}
            mBaseDisplayInfo=DisplayInfo{"fission_bg_xdjaVirtualSurface, displayId 4", uniqueId "virtual:x", real 1920 x 720}
        """.trimIndent()
        val d = DumpsysDisplays.parse(raw)
        assertEquals(listOf(0, 4), d.map { it.id })
        assertEquals("fission_bg_xdjaVirtualSurface", d[1].name)
        assertEquals(720, d[1].height)
    }

    @Test fun parsesAndroid17Format() {
        // As printed by a Samsung phone on Android 17 (no quote after the id).
        val raw = """
            mBaseDisplayInfo=DisplayInfo{"Встроенный экран", displayId 0, displayGroupId 0, FLAG_SECURE, real 1440 x 3120}
            mBaseDisplayInfo=DisplayInfo{"Наложение № 1", displayId 6, displayGroupId 0, FLAG_PRESENTATION, FLAG_TRUSTED, real 1920 x 720}
        """.trimIndent()
        val d = DumpsysDisplays.parse(raw)
        assertEquals(listOf(0, 6), d.map { it.id })
        assertEquals("Наложение № 1", d[1].name)
        assertEquals(1920, d[1].width)
        assertNull(DumpsysDisplays.pickCluster(d)) // not a cluster name: auto must not guess
    }

    @Test fun picksProjectionSurfaceOne() {
        assertEquals(3, DumpsysDisplays.pickCluster(DumpsysDisplays.parse(android12))?.id)
    }

    @Test fun pickOrder() {
        data class D(val id: Int, val name: String)
        fun pick(vararg ds: D) = ClusterPick.pick(ds.toList(), { it.id }, { it.name })?.id
        assertEquals(2, pick(D(0, "Built-in"), D(2, "fission_bg_XDJAScreenProjection_0")))
        assertEquals(5, pick(D(4, "fission_bg_xdjaVirtualSurface"), D(5, "x_XDJAScreenProjection_1")))
        assertEquals(4, pick(D(1, "HDMI"), D(4, "fission_bg_xdjaVirtualSurface")))
        assertEquals(6, pick(D(1, "HDMI"), D(6, "InstrumentCluster")))
        assertNull(pick(D(0, "cluster on main?"), D(1, "Overlay #1")))
    }

    @Test fun decodesSpeed() {
        assertEquals(63.5f, SpeedDecode.decode(63.5f.toRawBits())!!, 0.001f)
        assertEquals(0f, SpeedDecode.decode(0f.toRawBits())!!, 0.001f)
        assertNull(SpeedDecode.decode(0x0000FFFF))
        assertNull(SpeedDecode.decode(0x000FFFFF))
        assertNull(SpeedDecode.decode(-10013))
        assertNull(SpeedDecode.decode((-1.0f).toRawBits()))
        assertNull(SpeedDecode.decode(Float.NaN.toRawBits()))
        assertNull(SpeedDecode.decode(1000f.toRawBits()))
        assertNull(SpeedDecode.decode(0x0000FFFE)) // denormal = disguised integer sentinel
        assertEquals(0f, SpeedDecode.decode((-0.0f).toRawBits())!!, 0.001f)
        assertEquals(0.5f, SpeedDecode.decode(0.5f.toRawBits())!!, 0.001f)
    }

    @Test fun hanClusterSurfaceIsPicked() {
        // Han 2024 (DiLink 5.0, Android 12): one surface, no XDJAScreenProjection_0/_1.
        val raw = """
            DisplayDeviceInfo{"fission_bg_xdjaVirtualSurface": uniqueId="virtual:com.xdja.containerservice,1000,fission_bg_xdjaVirtualSurface,0", 1920 x 720, type VIRTUAL, state ON, owner com.xdja.containerservice (uid 1000), FLAG_PRESENTATION, FLAG_OWN_CONTENT_ONLY}
            mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0", real 1920 x 1200}
            mBaseDisplayInfo=DisplayInfo{"fission_bg_xdjaVirtualSurface", displayId 2", FLAG_PRESENTATION, FLAG_OWN_CONTENT_ONLY, real 1920 x 720}
        """.trimIndent()
        val pick = DumpsysDisplays.pickCluster(DumpsysDisplays.parse(raw))
        assertEquals(2, pick?.id)
        assertEquals(1000, pick?.ownerUid)
    }

    @Test fun nodataReasons() {
        assertEquals("параметр не связан с CAN (65535)", SpeedDecode.reason("0x0000FFFF"))
        assertEquals("status=-1", SpeedDecode.reason("status=-1"))
    }
}
