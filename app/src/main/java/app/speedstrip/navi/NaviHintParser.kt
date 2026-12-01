package app.speedstrip.navi

/**
 * One view of a navigator notification's own layout after inflating it ([NaviViews]).
 * [layout] is which of the notification's layouts it came from: "content", "big" or "headsUp".
 */
data class NaviView(val layout: String, val id: String?, val text: String?, val hasImage: Boolean, val visible: Boolean)

/**
 * What the cluster card shows, read from the views: the image view to draw ([iconLayout], [iconId]),
 * whether that image is a road-alert badge (a camera...) rather than the maneuver arrow, the distance
 * to the maneuver (or to the alert), the street (or Navigator's phrase about the alert) the arrival
 * time and the travel time left.
 */
data class NaviHintText(
    val iconLayout: String?,
    val iconId: String?,
    val alert: Boolean,
    val distance: String?,
    val street: String?,
    val arrival: String?,
    val remainingTime: String? = null,
)

/**
 * Reads Yandex Navigator's guidance notification. Its layout (since about version 31) has:
 * the maneuver arrow in "primaryIconTinted", a road-alert badge in "primaryIcon" (shown instead of the
 * arrow while Navigator warns about a camera), the distance in "titleView" (sometimes
 * "<distance> · <street>"), the street in "descriptionView" the arrival time in
 * "timeOfArrivalView" and the travel time left in "remainingTimeView". The layout is not a contract: every field is optional. Pure Kotlin (unit-tested).
 */
object NaviHintParser {
    const val ARROW = "primaryIconTinted"
    const val BADGE = "primaryIcon"
    const val DISTANCE = "titleView"
    const val STREET = "descriptionView"
    const val ARRIVAL = "timeOfArrivalView"
    const val REMAINING_TIME = "remainingTimeView"

    /** The collapsed layout first: it is what the shade shows; the others fill its gaps. */
    private val LAYOUTS = listOf("content", "big", "headsUp")

    /** Returns null when the views carry no guidance (another notification of the navigator). */
    fun parse(views: List<NaviView>): NaviHintText? {
        val shown = views.filter { it.visible && it.id != null }
            .sortedBy { LAYOUTS.indexOf(it.layout).let { i -> if (i < 0) LAYOUTS.size else i } }

        fun textOf(id: String): String? = shown.firstOrNull { it.id == id && !it.text.isNullOrBlank() }?.text?.trim()

        val arrow = shown.firstOrNull { it.id == ARROW && it.hasImage }
        val badge = shown.firstOrNull { it.id == BADGE && it.hasImage }
        val icon = arrow ?: badge

        val title = textOf(DISTANCE)
        val dot = title?.indexOf('·') ?: -1
        val distance = (if (dot >= 0) title!!.substring(0, dot) else title)?.trim()?.ifEmpty { null }
        val streetInTitle = if (dot >= 0) title!!.substring(dot + 1).trim().ifEmpty { null } else null
        val street = textOf(STREET) ?: streetInTitle

        if (icon == null && distance == null && street == null) return null
        return NaviHintText(
            iconLayout = icon?.layout,
            iconId = icon?.id,
            alert = icon != null && icon === badge,
            distance = distance,
            street = street,
            arrival = textOf(ARRIVAL),
            remainingTime = textOf(REMAINING_TIME),
        )
    }
}
