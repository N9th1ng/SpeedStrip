package app.speedstrip.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreetNamesTest {
    @Test fun keepsTheDistinctiveWords() {
        assertEquals(setOf("покровка"), StreetNames.key("улица Покровка"))
        assertEquals(setOf("покровка"), StreetNames.key("ул. Покровка"))
        assertEquals(setOf("больш", "спасоглинищевский"), StreetNames.key("Большой Спасоглинищевский переулок"))
        assertEquals(setOf("1", "тверской-ямской"), StreetNames.key("1-й Тверской-Ямской пер."))
        assertEquals(setOf("зеленый"), StreetNames.key("Зелёный пр-т"))
        assertEquals(emptySet<String>(), StreetNames.key("проезд"))
    }

    @Test fun matchesHintsWithAbbreviations() {
        assertTrue(StreetNames.matches("улица Покровка", "ул. Покровка"))
        assertTrue(StreetNames.matches("Большой Спасоглинищевский переулок", "на Б. Спасоглинищевский пер."))
        assertTrue(StreetNames.matches("Большая Никитская улица", "Б. Никитская ул."))
        assertTrue(StreetNames.matches("1-й Тверской-Ямской переулок", "1-й Тверской-Ямской пер."))
        assertTrue(StreetNames.matches("Ленинский проспект", "Ленинский пр-т"))
        assertTrue(StreetNames.matches("МКАД", "съезд на МКАД"))
    }

    @Test fun doesNotMatchOtherStreets() {
        assertFalse(StreetNames.matches("улица Маросейка", "ул. Покровка"))
        assertFalse(StreetNames.matches("Малая Никитская улица", "Б. Никитская ул."))
        assertFalse(StreetNames.matches("2-й Тверской-Ямской переулок", "1-й Тверской-Ямской пер."))
        assertFalse(StreetNames.matches("проезд", "проезд")) // nothing distinctive to compare
    }

    @Test fun readsDistances() {
        assertEquals(350f, NaviDistance.metres("350 м")!!, 0.01f)
        assertEquals(350f, NaviDistance.metres("350 м")!!, 0.01f)
        assertEquals(1200f, NaviDistance.metres("1,2 км")!!, 0.01f)
        assertEquals(1200f, NaviDistance.metres("1.2 km")!!, 0.01f)
        assertEquals(15000f, NaviDistance.metres("15 км")!!, 0.01f)
        assertEquals(50f, NaviDistance.metres("50 m")!!, 0.01f)
        assertNull(NaviDistance.metres("5 мин"))
        assertNull(NaviDistance.metres("Камера"))
        assertNull(NaviDistance.metres(null))
    }
}
