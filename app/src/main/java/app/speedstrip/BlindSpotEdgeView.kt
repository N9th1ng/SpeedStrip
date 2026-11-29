package app.speedstrip

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import app.speedstrip.car.BsdLevel

/**
 * One side's blind-spot glow on the cluster: a band along the display edge, skewed inwards towards the
 * bottom like the cluster's visible area ([EdgeGeometry]). Quiet = thin amber line, alarm = wide red
 * band that blinks. The window holding this view spans the full display height.
 */
class BlindSpotEdgeView(
    context: Context,
    private val side: EdgeSide,
    private val displayW: Int,
    private val displayH: Int,
    private val slantPercent: Int,
    private val alarmWidthPercent: Int,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** What is drawn; kept while fading out so the band does not vanish at once. */
    private var drawn = BsdLevel.NONE
    private var blink: ValueAnimator? = null

    var level: BsdLevel = BsdLevel.NONE
        set(value) {
            if (field == value) return
            field = value
            onLevel(value)
        }

    init {
        alpha = 0f
    }

    private fun onLevel(value: BsdLevel) {
        blink?.cancel()
        blink = null
        animate().cancel()
        if (value == BsdLevel.NONE) {
            animate().alpha(0f).setDuration(FADE_MS).start()
            return
        }
        drawn = value
        rebuildShader()
        invalidate()
        animate().alpha(1f).setDuration(FADE_MS).withEndAction {
            if (level == BsdLevel.ALARM) startBlink()
        }.start()
    }

    /** About 2 Hz: down to [BLINK_LOW] and back, [BLINK_HALF_MS] each way. */
    private fun startBlink() {
        blink = ValueAnimator.ofFloat(1f, BLINK_LOW).apply {
            duration = BLINK_HALF_MS
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { alpha = it.animatedValue as Float }
            start()
        }
    }

    private fun rebuildShader() {
        val band = EdgeGeometry.bandWidthPx(drawn, displayW, alarmWidthPercent)
        val color = if (drawn == BsdLevel.ALARM) ALARM_COLOR else QUIET_COLOR
        paint.shader = if (band <= 0f) {
            null
        } else {
            // Solid at the display edge, fading out inwards; same RGB at alpha 0 so the fade stays clean.
            LinearGradient(
                0f, 0f, band, 0f,
                intArrayOf(color, color, color and 0x00FFFFFF),
                floatArrayOf(0f, SOLID_FRACTION, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        val band = EdgeGeometry.bandWidthPx(drawn, displayW, alarmWidthPercent)
        if (band <= 0f || paint.shader == null) return
        canvas.save()
        // The right edge is the left one mirrored: its outer side is at the window's right border.
        if (side == EdgeSide.RIGHT) canvas.scale(-1f, 1f, width / 2f, 0f)
        canvas.skew(EdgeGeometry.skew(displayW, displayH, slantPercent), 0f)
        canvas.drawRect(0f, 0f, band, height.toFloat(), paint)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        blink?.cancel()
        blink = null
        animate().cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        /** Amber, about 55 % opaque. */
        const val QUIET_COLOR = 0x8CFFB020.toInt()
        /** Red, about 90 % opaque. */
        const val ALARM_COLOR = 0xE6FF1744.toInt()
        private const val SOLID_FRACTION = 0.5f
        private const val FADE_MS = 150L
        private const val BLINK_HALF_MS = 250L
        private const val BLINK_LOW = 0.15f
    }
}
