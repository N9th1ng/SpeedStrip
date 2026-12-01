package app.speedstrip.navi

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import android.widget.ImageView
import app.speedstrip.LiveState
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What the cluster card shows now. [icon] is ready to draw: the maneuver arrow already white, a road
 * alert badge (camera...) in its own colors; null when the navigator sent none (older versions).
 * [lastArrow] comes only with an alert: the maneuver arrow seen shortly before the badge replaced it.
 */
data class NaviHint(
    val icon: Bitmap?,
    val alert: Boolean,
    val distance: String?,
    val street: String?,
    val arrival: String?,
    val source: String,
    val remainingTime: String? = null,
    val lastArrow: Bitmap? = null,
    /** Which way the maneuver arrow points, read off its picture (see [ArrowSide]). */
    val side: Side = Side.UNKNOWN,
)

/**
 * Turns Yandex Navigator's guidance notification into [LiveState.naviHint] for the cluster card, and
 * clears it when that notification goes away. Main thread only (the listener's callbacks).
 */
object NaviHints {
    /** Side of the square the icon is drawn into; the card scales it. */
    private const val ICON_PX = 192

    /** How long the last maneuver arrow stays next to an alert badge. */
    private const val LAST_ARROW_MS = 30_000L

    /** The notification the current hint came from ("<package>|<id tag>"). */
    private var currentId: String? = null

    /** The latest maneuver arrow and when it was seen, to keep it next to an alert badge. */
    private var lastArrow: Bitmap? = null
    private var lastArrowAt = 0L

    fun onPosted(sbn: StatusBarNotification, layouts: List<NaviViews.Layout>) {
        val id = idOf(sbn)
        val text = NaviHintParser.parse(NaviViews.flatten(layouts))
        if (text == null) {
            if (id == currentId) clear() // the guidance notification turned into something else
            return
        }
        val view = text.iconId?.let { NaviViews.find(layouts, text.iconLayout, it) as? ImageView }
        val icon = view?.drawable?.let { d ->
            runCatching { render(d, view.resources, white = !text.alert) }
                .onFailure { e -> Log.w("SpeedStrip", "navi icon not drawn: ${e.message}") }
                .getOrNull()
        }
        currentId = id
        val now = SystemClock.elapsedRealtime()
        if (!text.alert && icon != null) {
            lastArrow = icon
            lastArrowAt = now
        }
        // The maneuver may be over by the time a long alert ends, so the kept arrow expires.
        val kept = lastArrow?.takeIf { text.alert && now - lastArrowAt <= LAST_ARROW_MS }
        LiveState.naviHint = NaviHint(
            icon, text.alert, text.distance, text.street, text.arrival, sbn.packageName,
            remainingTime = text.remainingTime, lastArrow = kept,
            side = if (!text.alert && icon != null) sideOf(icon) else Side.UNKNOWN,
        )
        LiveState.changed()
    }

    fun onRemoved(sbn: StatusBarNotification) {
        if (idOf(sbn) == currentId) clear()
    }

    fun clear() {
        currentId = null
        lastArrow = null
        if (LiveState.naviHint != null) {
            LiveState.naviHint = null
            LiveState.changed()
        }
    }

    private fun sideOf(icon: Bitmap): Side = runCatching {
        val w = icon.width
        val h = icon.height
        val px = IntArray(w * h)
        icon.getPixels(px, 0, w, 0, 0, w, h)
        ArrowSide.of(BooleanArray(px.size) { px[it] ushr 24 > 127 }, w, h)
    }.getOrDefault(Side.UNKNOWN)

    private fun idOf(sbn: StatusBarNotification) = sbn.packageName + "|" + NaviCapture.keyOf(sbn)

    /**
     * Draws a copy of [d] into a square bitmap, keeping its proportions; [white] paints every pixel
     * white (the copy leaves the view's own drawable as it was, for the diagnostic).
     */
    private fun render(d: Drawable, res: Resources, white: Boolean): Bitmap {
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val iw = d.intrinsicWidth
        val ih = d.intrinsicHeight
        val scale = if (iw > 0 && ih > 0) min(ICON_PX.toFloat() / iw, ICON_PX.toFloat() / ih) else 0f
        val w = if (scale > 0f) (iw * scale).roundToInt() else ICON_PX
        val h = if (scale > 0f) (ih * scale).roundToInt() else ICON_PX
        val left = (ICON_PX - w) / 2
        val top = (ICON_PX - h) / 2
        val icon = (d.constantState?.newDrawable(res) ?: d).mutate()
        icon.setBounds(left, top, left + w, top + h)
        if (white) icon.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        icon.draw(Canvas(out))
        return out
    }

    /** A right-turn arrow for the settings-screen preview. */
    fun sampleArrow(): Bitmap {
        val s = ICON_PX.toFloat()
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = s * 0.13f
            strokeJoin = Paint.Join.ROUND
        }
        val stem = Path().apply {
            moveTo(s * 0.32f, s * 0.92f)
            lineTo(s * 0.32f, s * 0.55f)
            quadTo(s * 0.32f, s * 0.38f, s * 0.49f, s * 0.38f)
            lineTo(s * 0.62f, s * 0.38f)
        }
        canvas.drawPath(stem, stroke)
        val head = Path().apply {
            moveTo(s * 0.60f, s * 0.18f)
            lineTo(s * 0.88f, s * 0.38f)
            lineTo(s * 0.60f, s * 0.58f)
            close()
        }
        canvas.drawPath(head, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        return out
    }
}
