package app.speedstrip.helper

import org.junit.Assert.assertEquals
import org.junit.Test

class HelperArgsTest {
    @Test fun parsesEveryForm() {
        assertEquals(HelperArgs(200, null, HelperSignals.NONE), HelperArgs.parse(arrayOf("200")))
        assertEquals(HelperArgs(200, -1807745016, HelperSignals.NONE), HelperArgs.parse(arrayOf("200", "-1807745016")))
        assertEquals(HelperArgs(200, null, HelperSignals.ALL), HelperArgs.parse(arrayOf("200", "--signals")))
        assertEquals(HelperArgs(200, null, HelperSignals.BSD), HelperArgs.parse(arrayOf("200", "--bsd")))
        assertEquals(HelperArgs(200, 5, HelperSignals.ALL), HelperArgs.parse(arrayOf("200", "5", "--bsd", "--signals")))
    }

    @Test fun gearAndNaviFlagsCombineWithAnyMode() {
        assertEquals(HelperArgs(200, null, HelperSignals.NONE, gear = true), HelperArgs.parse(arrayOf("200", "--gear")))
        assertEquals(
            HelperArgs(200, 7, HelperSignals.BSD, gear = true, naviStatus = true),
            HelperArgs.parse(arrayOf("200", "7", "--bsd", "--gear", "--navist")),
        )
        assertEquals("--bsd --gear --navist", HelperArgs.flags(HelperSignals.BSD, gear = true, naviStatus = true))
        assertEquals("--navist", HelperArgs.flags(HelperSignals.NONE, gear = false, naviStatus = true))
        assertEquals("", HelperArgs.flags(HelperSignals.NONE, gear = false, naviStatus = false))
    }

    @Test fun fallsBackToDefaults() {
        assertEquals(HelperArgs(200, null, HelperSignals.NONE), HelperArgs.parse(arrayOf()))
        assertEquals(HelperArgs(50, null, HelperSignals.NONE), HelperArgs.parse(arrayOf("1"))) // period clamped
    }
}
