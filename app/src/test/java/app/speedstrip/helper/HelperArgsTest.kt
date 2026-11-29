package app.speedstrip.helper

import org.junit.Assert.assertEquals
import org.junit.Test

class HelperArgsTest {
    @Test fun parsesEveryForm() {
        assertEquals(HelperArgs(200, null, false), HelperArgs.parse(arrayOf("200")))
        assertEquals(HelperArgs(200, -1807745016, false), HelperArgs.parse(arrayOf("200", "-1807745016")))
        assertEquals(HelperArgs(200, null, true), HelperArgs.parse(arrayOf("200", "--signals")))
        assertEquals(HelperArgs(200, 5, true), HelperArgs.parse(arrayOf("200", "5", "--signals")))
    }

    @Test fun fallsBackToDefaults() {
        assertEquals(HelperArgs(200, null, false), HelperArgs.parse(arrayOf()))
        assertEquals(HelperArgs(50, null, false), HelperArgs.parse(arrayOf("1"))) // period clamped
    }
}
