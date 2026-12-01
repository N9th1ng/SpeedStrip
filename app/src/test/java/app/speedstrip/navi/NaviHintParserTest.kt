package app.speedstrip.navi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NaviHintParserTest {
    private fun text(layout: String, id: String, text: String, visible: Boolean = true) =
        NaviView(layout, id, text, hasImage = false, visible = visible)

    private fun image(layout: String, id: String, visible: Boolean = true) =
        NaviView(layout, id, null, hasImage = true, visible = visible)

    @Test
    fun maneuverDistanceStreetAndArrival() {
        val hint = NaviHintParser.parse(
            listOf(
                image("content", "primaryIconTinted"),
                text("content", "titleView", "350 м"),
                text("content", "descriptionView", "улица Ленина"),
                text("big", "timeOfArrivalView", "18:40"),
                text("big", "remainingTimeView", "25 мин"),
            )
        )
        assertEquals(
            NaviHintText(
                iconLayout = "content", iconId = "primaryIconTinted", alert = false,
                distance = "350 м", street = "улица Ленина", arrival = "18:40", remainingTime = "25 мин",
            ),
            hint,
        )
    }

    @Test
    fun aVisibleAlertBadgeReplacesTheHiddenArrow() {
        val hint = NaviHintParser.parse(
            listOf(
                image("content", "primaryIconTinted", visible = false),
                image("content", "primaryIcon"),
                text("content", "titleView", "200 м"),
                text("content", "descriptionView", "Камера контроля скорости"),
            )
        )!!
        assertTrue(hint.alert)
        assertEquals("primaryIcon", hint.iconId)
        assertEquals("200 м", hint.distance)
        assertEquals("Камера контроля скорости", hint.street)
    }

    @Test
    fun theArrowWinsWhenBothIconsAreVisible() {
        val hint = NaviHintParser.parse(
            listOf(
                image("content", "primaryIcon"),
                image("content", "primaryIconTinted"),
                text("content", "titleView", "90 м"),
            )
        )!!
        assertFalse(hint.alert)
        assertEquals("primaryIconTinted", hint.iconId)
    }

    @Test
    fun aStreetAfterTheDotInTheTitleIsSplitOff() {
        val hint = NaviHintParser.parse(listOf(text("content", "titleView", "1,2 км · Тверская улица")))!!
        assertEquals("1,2 км", hint.distance)
        assertEquals("Тверская улица", hint.street)
        assertNull(hint.iconId)
    }

    @Test
    fun missingFieldsComeFromTheExpandedLayoutAndHiddenTextsAreSkipped() {
        val hint = NaviHintParser.parse(
            listOf(
                text("content", "titleView", "500 м", visible = false),
                image("big", "primaryIconTinted"),
                text("big", "titleView", "450 м"),
                text("big", "descriptionView", "проспект Мира"),
            )
        )!!
        assertEquals("big", hint.iconLayout)
        assertEquals("450 м", hint.distance)
        assertEquals("проспект Мира", hint.street)
    }

    @Test
    fun aNotificationWithoutGuidanceGivesNothing() {
        assertNull(
            NaviHintParser.parse(
                listOf(text("content", "title", "Навигатор работает в фоне"), image("content", "icon"))
            )
        )
        assertNull(NaviHintParser.parse(emptyList()))
    }
}
