package app.speedstrip

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * Calibration pattern over the whole target display: grid lines every 10 % with labels, a border and
 * the configured strip outline. The background stays transparent, so on the car you can see which part
 * of BYD's surface reaches the glass and whether transparent areas show the gauges or black.
 */
class CalibrationView(context: Context, private val strip: StripRect, private val label: String) : View(context) {
    private val grid = Paint().apply {
        color = Color.WHITE
        strokeWidth = 3f
    }
    private val major = Paint().apply {
        color = Color.YELLOW
        strokeWidth = 5f
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 30f
        setShadowLayer(4f, 0f, 0f, Color.BLACK)
    }
    private val stripFill = Paint().apply { color = 0x66FF1744 }
    private val stripLine = Paint().apply {
        color = 0xFFFF1744.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        for (i in 1..9) {
            val x = w * i / 10
            val y = h * i / 10
            val p = if (i == 5) major else grid
            canvas.drawLine(x, 0f, x, h, p)
            canvas.drawLine(0f, y, w, y, p)
            canvas.drawText("${i * 10}%", x + 6, 34f, text)
            canvas.drawText("${i * 10}%", 6f, y - 6, text)
        }
        // border
        canvas.drawLine(1f, 1f, w - 1, 1f, major)
        canvas.drawLine(1f, h - 1, w - 1, h - 1, major)
        canvas.drawLine(1f, 1f, 1f, h - 1, major)
        canvas.drawLine(w - 1, 1f, w - 1, h - 1, major)
        // strip position
        val l = strip.left.toFloat()
        val t = strip.top.toFloat()
        canvas.drawRect(l, t, l + strip.width, t + strip.height, stripFill)
        canvas.drawRect(l, t, l + strip.width, t + strip.height, stripLine)
        canvas.drawText(label, w / 2 - text.measureText(label) / 2, h / 2 - 12, text)
    }
}
