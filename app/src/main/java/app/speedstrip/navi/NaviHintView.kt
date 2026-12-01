package app.speedstrip.navi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * The navigator card on the cluster: a dark rounded plate with the maneuver arrow (or an alert badge),
 * the distance with the arrival time next to it and, below them, the street. During an alert the last
 * maneuver arrow stays at the right end, smaller and paler. Everything scales with the window height; the plate is as
 * wide as its content and centred in the window. Fades in and out.
 */
class NaviHintView(
    context: Context,
    private val showStreet: Boolean,
    private val showArrival: Boolean,
) : View(context) {
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PLATE_COLOR }
    private val distancePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
    }
    private val streetPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = STREET_COLOR }
    private val tripPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = TRIP_COLOR }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val keptPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = KEPT_ALPHA }
    private val iconRect = RectF()

    /** What is drawn; kept while fading out so the card does not vanish at once. */
    private var drawn: NaviHint? = null

    var hint: NaviHint? = null
        set(value) {
            if (field == value) return
            val wasShown = field != null
            field = value
            if (value != null) {
                drawn = value
                invalidate()
            }
            if ((value != null) != wasShown) {
                animate().cancel()
                // With system animations off this simply jumps to the end.
                animate().alpha(if (value != null) 1f else 0f).setDuration(FADE_MS).start()
            }
        }

    init {
        alpha = 0f
    }

    override fun onDraw(canvas: Canvas) {
        val h = drawn ?: return
        val height = height.toFloat()
        val width = width.toFloat()
        val pad = height * PAD
        val icon = h.icon
        val iconSize = if (icon != null) height - 2 * pad else 0f
        val kept = h.lastArrow
        val keptSize = if (kept != null) (height - 2 * pad) * KEPT_SIZE else 0f
        distancePaint.textSize = height * DISTANCE_SIZE
        streetPaint.textSize = height * STREET_SIZE
        tripPaint.textSize = height * STREET_SIZE

        val textMax = max(
            0f,
            width - 2 * pad - (if (icon != null) iconSize + pad else 0f) - (if (kept != null) keptSize + pad else 0f),
        )
        val distance = fit(h.distance, distancePaint, textMax)
        val distanceW = distancePaint.measureText(distance)
        val trip = if (showArrival) trip(h, textMax - distanceW - (if (distanceW > 0f) pad else 0f)) else ""
        val tripW = tripPaint.measureText(trip)
        val rowW = distanceW + (if (distanceW > 0f && tripW > 0f) pad else 0f) + tripW
        val street = if (showStreet) fit(h.street, streetPaint, textMax) else ""
        val textW = min(textMax, max(rowW, streetPaint.measureText(street)))
        val gap = if (icon != null && textW > 0f) pad else 0f
        val keptGap = if (kept != null) pad else 0f
        val plateW = pad + iconSize + gap + textW + keptGap + keptSize + pad
        val left = (width - plateW) / 2f
        canvas.drawRoundRect(left, 0f, left + plateW, height, height * CORNER, height * CORNER, plate)

        var x = left + pad
        if (icon != null) {
            iconRect.set(x, pad, x + iconSize, pad + iconSize)
            canvas.drawBitmap(icon, null, iconRect, iconPaint)
            x += iconSize + gap
        }
        val baseline = if (street.isEmpty()) {
            // The first row alone: centred vertically.
            height / 2f - (distancePaint.descent() + distancePaint.ascent()) / 2f
        } else {
            canvas.drawText(street, x, height - pad - streetPaint.descent(), streetPaint)
            pad - distancePaint.ascent()
        }
        canvas.drawText(distance, x, baseline, distancePaint)
        // The arrival time shares the distance's baseline, at the right end of the text column.
        if (tripW > 0f) canvas.drawText(trip, x + textW - tripW, baseline, tripPaint)
        if (kept != null) {
            val kx = x + textW + keptGap
            val ky = (height - keptSize) / 2f
            iconRect.set(kx, ky, kx + keptSize, ky + keptSize)
            canvas.drawBitmap(kept, null, iconRect, keptPaint)
        }
    }

    /** The arrival time with the travel time left when both fit into [width], else the one that does. */
    private fun trip(h: NaviHint, width: Float): String {
        val arrival = h.arrival?.trim().orEmpty()
        val left = h.remainingTime?.trim().orEmpty()
        val both = if (arrival.isNotEmpty() && left.isNotEmpty()) "$arrival, $left" else ""
        return listOf(both, arrival, left).firstOrNull { it.isNotEmpty() && tripPaint.measureText(it) <= width }.orEmpty()
    }

    private fun fit(text: String?, paint: TextPaint, width: Float): String =
        if (text.isNullOrBlank() || width <= 0f) "" else TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END).toString()

    override fun onDetachedFromWindow() {
        animate().cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        /** Black, about 60 % opaque: readable over the cluster's blue without hiding it. */
        const val PLATE_COLOR = 0x99000000.toInt()
        const val STREET_COLOR = 0xE6FFFFFF.toInt()
        /** White, about 70 % opaque: the arrival time is quieter than the distance next to it. */
        const val TRIP_COLOR = 0xB3FFFFFF.toInt()
        /** The arrow kept next to an alert badge: smaller and paler than the badge. */
        private const val KEPT_SIZE = 0.6f
        private const val KEPT_ALPHA = 150
        private const val PAD = 0.12f
        private const val DISTANCE_SIZE = 0.36f
        private const val STREET_SIZE = 0.2f
        private const val CORNER = 0.18f
        private const val FADE_MS = 200L
    }
}
