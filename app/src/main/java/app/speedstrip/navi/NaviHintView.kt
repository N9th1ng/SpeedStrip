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
 * the distance and, below it, the street. Everything scales with the window height; the plate is as
 * wide as its content and centred in the window. Fades in and out.
 */
class NaviHintView(context: Context, private val showStreet: Boolean) : View(context) {
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PLATE_COLOR }
    private val distancePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
    }
    private val streetPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = STREET_COLOR }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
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
        distancePaint.textSize = height * DISTANCE_SIZE
        streetPaint.textSize = height * STREET_SIZE

        val textMax = max(0f, width - 2 * pad - (if (icon != null) iconSize + pad else 0f))
        val distance = fit(h.distance, distancePaint, textMax)
        val street = if (showStreet) fit(h.street, streetPaint, textMax) else ""
        val textW = min(textMax, max(distancePaint.measureText(distance), streetPaint.measureText(street)))
        val gap = if (icon != null && textW > 0f) pad else 0f
        val plateW = pad + iconSize + gap + textW + pad
        val left = (width - plateW) / 2f
        canvas.drawRoundRect(left, 0f, left + plateW, height, height * CORNER, height * CORNER, plate)

        var x = left + pad
        if (icon != null) {
            iconRect.set(x, pad, x + iconSize, pad + iconSize)
            canvas.drawBitmap(icon, null, iconRect, iconPaint)
            x += iconSize + gap
        }
        if (street.isEmpty()) {
            // Distance alone: centred vertically.
            val y = height / 2f - (distancePaint.descent() + distancePaint.ascent()) / 2f
            canvas.drawText(distance, x, y, distancePaint)
        } else {
            canvas.drawText(distance, x, pad - distancePaint.ascent(), distancePaint)
            canvas.drawText(street, x, height - pad - streetPaint.descent(), streetPaint)
        }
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
        private const val PAD = 0.12f
        private const val DISTANCE_SIZE = 0.36f
        private const val STREET_SIZE = 0.2f
        private const val CORNER = 0.18f
        private const val FADE_MS = 200L
    }
}
