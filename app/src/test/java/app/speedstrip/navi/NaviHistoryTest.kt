package app.speedstrip.navi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NaviHistoryTest {
    private val pkg = "ru.yandex.yandexnavi"
    private val first = NaviRecord(pkg, "7", listOf("title: 300 м", "text: ул. Ленина", "subText: 5 мин"))

    @Test
    fun firstStateIsLoggedInFullAndAnIdenticalRepeatIsNot() {
        val h = NaviHistory()
        val block = h.onPosted(first, "12:00:00")
        assertEquals("12:00:00 Навигатор #7 (новое)\n  title: 300 м\n  text: ул. Ленина\n  subText: 5 мин", block)
        assertNull(h.onPosted(first.copy(fields = first.fields.toList()), "12:00:01"))
        assertEquals(listOf(block), h.recent())
    }

    @Test
    fun aChangeLogsOnlyTheChangedLinesAndMarksVanishedFields() {
        val h = NaviHistory()
        h.onPosted(first, "t0")
        val block = h.onPosted(NaviRecord(pkg, "7", listOf("title: 250 м", "text: ул. Ленина")), "t1")
        assertEquals("t1 Навигатор #7\n  title: 250 м\n  subText: —", block)
    }

    @Test
    fun removalIsLoggedOnceAndTheNextPostStartsInFull() {
        val h = NaviHistory()
        h.onPosted(first, "t0")
        assertEquals("t1 Навигатор #7 убрано", h.onRemoved(pkg, "7", "t1"))
        assertNull(h.onRemoved(pkg, "7", "t2"))
        assertEquals("t3 Навигатор #7 (новое)", h.onPosted(first, "t3")!!.lines().first())
    }

    @Test
    fun currentShowsEachShownNotificationInFull() {
        val h = NaviHistory()
        h.onPosted(first, "t0")
        h.onPosted(NaviRecord(pkg, "7", listOf("title: 250 м", "text: ул. Ленина")), "t1")
        assertEquals("Навигатор #7\n  title: 250 м\n  text: ул. Ленина", h.currentText())
        h.onRemoved(pkg, "7", "t2")
        assertEquals("", h.currentText())
    }

    @Test
    fun recentIsNewestFirstAndBounded() {
        val h = NaviHistory(maxBlocks = 2)
        h.restore(listOf("a", "b"))
        h.onPosted(first, "t0")
        assertEquals(2, h.recent().size)
        assertEquals("t0 Навигатор #7 (новое)", h.recent()[0].lines().first())
        assertEquals("b", h.recent()[1])
    }
}
