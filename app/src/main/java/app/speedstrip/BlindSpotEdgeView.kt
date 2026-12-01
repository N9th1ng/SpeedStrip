package app.speedstrip

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import app.speedstrip.car.BsdLevel

/**
 * One side's blind-spot marker on the cluster: a "blade" along the display edge, skewed inwards towards
 * the bottom like the cluster's visible area ([EdgeGeometry]). It is opaque, with a dark rim on its inner
 * side: a translucent amber mixes with the cluster's blue into a dim olive, an opaque one stays amber.
 * Quiet = amber blade, alarm = red blade that blinks. The window holding this view spans the full
 * display height.
 */
class BlindSpotEdgeView(
    context: Context,
    private val side: EdgeSide,
    private val displayW: Int,
    private val displayH: Int,
    private val slantPercent: Int,
    private val quietWidthPercent: Int,
    private val alarmWidthPercent: Int,
    /** 0..1: scales the whole blade, so it does not glare at night. */
    private val brightness: Float,
) : View(context) {
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RIM_COLOR }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Path()
    private val core = Path()
    /** What is drawn; kept while fading out so the blade does not vanish at once. */
    private var drawn = BsdLevel.NONE
    private val blinker = EdgeBlinker()

    /** Blink steps on a plain timer, see [EdgeBlinker]. */
    private val blinkTick = object : Runnable {
        override fun run() {
            alpha = blinker.tick() * brightness
            if (blinker.blinks) postDelayed(this, EdgeBlinker.HALF_PERIOD_MS)
        }
    }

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
        removeCallbacks(blinkTick)
        animate().cancel()
        val target = blinker.set(value) * brightness
        if (value != BsdLevel.NONE) {
            drawn = value
            rebuildBlade()
            invalidate()
        }
        // The short fade is cosmetic: with system animations off it simply jumps to the target.
        animate().alpha(target).setDuration(FADE_MS).start()
        if (blinker.blinks) postDelayed(blinkTick, EdgeBlinker.HALF_PERIOD_MS)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildBlade()
    }

    private fun rebuildBlade() {
        val band = EdgeGeometry.bandWidthPx(drawn, displayW, quietWidthPercent, alarmWidthPercent)
        corePaint.color = if (drawn == BsdLevel.ALARM) ALARM_COLOR else QUIET_COLOR
        bladePath(rim, band)
        bladePath(core, band * EdgeGeometry.CORE_FRACTION)
    }

    /** The blade with its straight side on x = 0 (the display edge before the skew) and [widest] at the middle. */
    private fun bladePath(path: Path, widest: Float) {
        path.rewind()
        if (widest <= 0f || height <= 0) return
        val top = height * EdgeGeometry.BLADE_TOP
        val length = height * (EdgeGeometry.BLADE_BOTTOM - EdgeGeometry.BLADE_TOP)
        path.moveTo(0f, top)
        for (i in 1 until STEPS) {
            val t = i.toFloat() / STEPS
            path.lineTo(widest * EdgeGeometry.bladeProfile(t), top + length * t)
        }
        path.lineTo(0f, top + length)
        path.close()
    }

    override fun onDraw(canvas: Canvas) {
        if (core.isEmpty) return
        canvas.save()
        // The right edge is the left one mirrored: its outer side is at the window's right border.
        if (side == EdgeSide.RIGHT) canvas.scale(-1f, 1f, width / 2f, 0f)
        canvas.skew(EdgeGeometry.skew(displayW, displayH, slantPercent), 0f)
        canvas.drawPath(rim, rimPaint)
        canvas.drawPath(core, corePaint)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blinkTick)
        animate().cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        /** Signal amber, opaque. */
        const val QUIET_COLOR = 0xFFFFB300.toInt()
        /** Red, opaque. */
        const val ALARM_COLOR = 0xFFFF1744.toInt()
        /** Black, about 60 % opaque: separates the blade from the blue background. */
        const val RIM_COLOR = 0x99000000.toInt()
        private const val STEPS = 64
        private const val FADE_MS = 150L
    }
}
