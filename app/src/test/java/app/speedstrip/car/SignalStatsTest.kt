package app.speedstrip.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalStatsTest {
    private val noMeaning: (String, Int) -> String? = { _, _ -> null }

    private fun lca() = SignalStats.Def("LCA_L", "LCA слева", 1038, 1098907664, "firmware", core = true)

    private fun withLca() = SignalStats().also { it.onDef(lca()) }

    @Test fun firstValueIsTheStartNotAChange() {
        val s = withLca()
        val c = s.onValue("LCA_L", "0", 1_000L)
        assertNotNull(c) // returned so that it gets stored
        assertNull(c!!.from)
        assertEquals("", s.recentText(10, noMeaning))
        val summary = s.summary(noMeaning)
        assertTrue(summary, summary.contains("сейчас 0"))
        assertFalse(summary, summary.contains("смен"))
    }

    @Test fun sameValueIsIgnoredAndChangesAreCounted() {
        val s = withLca()
        s.onValue("LCA_L", "0", 1L)
        assertNull(s.onValue("LCA_L", "0", 2L))
        s.onValue("LCA_L", "2", 3L)
        s.onValue("LCA_L", "0", 4L)
        val summary = s.summary(noMeaning)
        assertTrue(summary, summary.contains("было: 0 ×2, 2 ×1"))
        assertTrue(summary, summary.contains("смен 2"))
        val recent = s.recentText(10, noMeaning).lines()
        assertEquals(2, recent.size)
        assertTrue(recent[0], recent[0].endsWith("LCA слева: 2 → 0")) // newest first
        assertTrue(recent[1], recent[1].endsWith("LCA слева: 0 → 2"))
    }

    @Test fun failedReadsAndKnownMeaningsAreReadable() {
        val s = SignalStats()
        s.onDef(SignalStats.Def("TURN", "Поворотник", 1004, 950009900, "fallback", core = true))
        s.onValue("TURN", "?status=-1", 1L)
        s.onValue("TURN", "2", 2L)
        val summary = s.summary(BlindSpotSignals::meaning)
        assertTrue(summary, summary.contains("сейчас 2 (левый)"))
        assertTrue(summary, summary.contains("нет ответа (status=-1)"))
        assertTrue(summary, summary.contains("чужой №"))
    }

    @Test fun clearKeepsTheCurrentValues() {
        val s = withLca()
        s.onValue("LCA_L", "0", 1L)
        s.onValue("LCA_L", "2", 2L)
        s.clear()
        val summary = s.summary(noMeaning)
        assertTrue(summary, summary.contains("сейчас 2"))
        assertTrue(summary, summary.contains("было: 2 ×1"))
        assertFalse(summary, summary.contains("смен"))
        assertEquals("", s.recentText(10, noMeaning))
    }

    @Test fun replayRebuildsTheSameState() {
        val lines = mutableListOf<String>()
        val s = SignalStats()
        val def = lca()
        s.onDef(def)
        lines += SignalStats.defLine(def)
        lines += SignalStats.sessionLine(s.onSession(5L).atMs)
        for ((t, v) in listOf(10L to "0", 20L to "2", 30L to "0")) {
            s.onValue("LCA_L", v, t)?.let { lines += SignalStats.valueLine(it) }
        }
        val r = SignalStats()
        lines.forEach { r.replay(it) }
        r.replay("garbage\tline")
        assertEquals(s.summary(noMeaning), r.summary(noMeaning))
        assertEquals(s.recentText(10, noMeaning), r.recentText(10, noMeaning))
    }

    @Test fun snapshotAfterClearReplaysToTheClearedState() {
        val s = withLca()
        s.onValue("LCA_L", "0", 1L)
        s.onValue("LCA_L", "2", 2L)
        s.clear()
        val r = SignalStats()
        s.snapshotLines(3L).forEach { r.replay(it) }
        assertEquals(s.summary(noMeaning), r.summary(noMeaning))
        assertEquals("", r.recentText(10, noMeaning))
    }

    @Test fun extraSignalsAreListedOnlyAfterTheyChange() {
        val s = withLca()
        s.onDef(SignalStats.Def("ADAS_BSD_STATE_HAL", "ADAS_BSD_STATE_HAL", 1038, 1, "firmware", core = false))
        s.onDef(SignalStats.Def("ADAS_DOW_CONFIG", "ADAS_DOW_CONFIG", 1038, 2, "firmware", core = false))
        s.onValue("ADAS_BSD_STATE_HAL", "0", 1L)
        s.onValue("ADAS_DOW_CONFIG", "1", 1L)
        var summary = s.summary(noMeaning)
        assertFalse(summary, summary.contains("ADAS_BSD_STATE_HAL"))
        assertTrue(summary, summary.contains("Ещё 2 доп. сигналов ADAS не менялись"))
        s.onValue("ADAS_BSD_STATE_HAL", "2", 2L)
        summary = s.summary(noMeaning)
        assertTrue(summary, summary.contains("ADAS_BSD_STATE_HAL"))
        assertTrue(summary, summary.contains("Ещё 1 доп. сигналов ADAS не менялись"))
    }

    @Test fun recentListIsBounded() {
        val s = SignalStats(maxRecent = 3).also { it.onDef(lca()) }
        s.onValue("LCA_L", "0", 0L)
        for (i in 1..10) s.onValue("LCA_L", if (i % 2 == 1) "2" else "0", i.toLong())
        assertEquals(3, s.recentText(100, noMeaning).lines().size)
    }

    @Test fun extraNamesAreFiltered() {
        assertTrue(BlindSpotSignals.isExtra("ADAS_BSD_STATE_HAL"))
        assertTrue(BlindSpotSignals.isExtra("ADAS_BLIND_SPOT_DETECTION_GRAY"))
        assertFalse(BlindSpotSignals.isExtra("ADAS_DOW_STATE_SET")) // a setter
        assertFalse(BlindSpotSignals.isExtra("ADAS_BSD_STATE")) // already a main signal
        assertFalse(BlindSpotSignals.isExtra("ADAS_ESP_STATE")) // another family
    }
}
