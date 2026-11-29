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

    @Test fun fallsBackToDefaults() {
        assertEquals(HelperArgs(200, null, HelperSignals.NONE), HelperArgs.parse(arrayOf()))
        assertEquals(HelperArgs(50, null, HelperSignals.NONE), HelperArgs.parse(arrayOf("1"))) // period clamped
    }
}
