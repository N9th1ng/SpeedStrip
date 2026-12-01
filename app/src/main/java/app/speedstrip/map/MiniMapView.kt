package app.speedstrip.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import app.speedstrip.LiveState
import kotlin.math.min

/**
 * The mini-map: the roads around the car as plain lines on a transparent background, turned so that
 * the car's course points up, with a fixed arrow in the middle for the car. It fades out towards its
 * edge instead of having a frame.
 *
 * The roads arrive once per GPS fix as metres around an anchor point ([roads]); every frame only
 * moves and turns those points to where [tracker] puts the car. Everything is drawn opaque into one
 * layer whose alpha is the brightness, so crossing lines do not make brighter spots.
 */
class MiniMapView(
    context: Context,
    private val tracker: PoseTracker,
    private val brightness: Float,
    private val rangeBaseM: Int,
) : View(context) {

    var roads: RoadSelect.Roads? = null
        set(value) {
            field = value
            invalidate()
        }

    private val matrix = Matrix()
    private var buf = FloatArray(0)
    private var rangeM = 0f
    private var lastFrameAt = 0L
    private var loggedAccel = false

    private val roadPaints = arrayOf(
        roadPaint(0xFFAEBCD2.toInt()), // minor
        roadPaint(0xFFDCE4F0.toInt()), // middle
        roadPaint(Color.WHITE),        // major
    )
    private val layerPaint = Paint()
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val arrowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFC107.toInt()
    }
    private val arrowEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF1B1B1B.toInt()
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path()

    private val frames = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val now = SystemClock.elapsedRealtime()
            // Smooth while driving, a slow tick otherwise (a new fix or new roads redraw by themselves).
            val every = if ((LiveState.speedKmh ?: 0f) >= 1f) MOVING_FRAME_MS else IDLE_FRAME_MS
            if (isShown && now - lastFrameAt >= every) invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun roadPaint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        this.color = color
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Choreographer.getInstance().postFrameCallback(frames)
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(frames)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val side = min(w, h).toFloat()
        roadPaints[RoadTile.MINOR].strokeWidth = side * 0.009f
        roadPaints[RoadTile.MIDDLE].strokeWidth = side * 0.015f
        roadPaints[RoadTile.MAJOR].strokeWidth = side * 0.024f
        maskPaint.shader = RadialGradient(
            w / 2f, h / 2f, side / 2f,
            intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP,
        )
        val a = side * 0.05f
        arrow.reset()
        arrow.moveTo(0f, -a)
        arrow.lineTo(0.72f * a, 0.9f * a)
        arrow.lineTo(0f, 0.45f * a)
        arrow.lineTo(-0.72f * a, 0.9f * a)
        arrow.close()
        arrowEdge.strokeWidth = side * 0.006f
    }

    override fun onDraw(canvas: Canvas) {
        lastFrameAt = SystemClock.elapsedRealtime()
        val r = roads ?: return
        val speedKmh = LiveState.speedKmh
        val pose = tracker.pose(SystemClock.elapsedRealtimeNanos(), speedKmh?.let { it / 3.6f }) ?: return
        if (!loggedAccel) {
            loggedAccel = true
            android.util.Log.i("SpeedStrip", "mini-map: hardware accelerated = ${canvas.isHardwareAccelerated}")
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val half = min(w, h) / 2f

        val target = MapGeometry.rangeM(rangeBaseM, speedKmh ?: 0f)
        rangeM = if (rangeM == 0f) target else rangeM + (target - rangeM) * ZOOM_EASE
        val scale = half / rangeM

        val east = ((pose.lon - r.anchorLon) * GeoMath.metersPerDegLon(r.anchorLat)).toFloat()
        val north = ((pose.lat - r.anchorLat) * GeoMath.METERS_PER_DEG_LAT).toFloat()
        matrix.setTranslate(-east, -north)
        matrix.postScale(scale, -scale)      // metres to pixels, north up
        matrix.postRotate(-pose.heading)     // the course points up
        matrix.postTranslate(w / 2f, h / 2f)

        layerPaint.alpha = (255 * brightness * (if (pose.stale) STALE_DIM else 1f)).toInt().coerceIn(0, 255)
        val layer = canvas.saveLayer(0f, 0f, w, h, layerPaint)
        for (c in 0 until RoadTile.CLASSES) {
            val src = r.classes[c]
            if (src.isEmpty()) continue
            if (buf.size < src.size) buf = FloatArray(src.size)
            matrix.mapPoints(buf, 0, src, 0, src.size / 2)
            canvas.drawLines(buf, 0, src.size, roadPaints[c])
        }
        canvas.save()
        canvas.translate(w / 2f, h / 2f)
        canvas.drawPath(arrow, arrowFill)
        canvas.drawPath(arrow, arrowEdge)
        canvas.restore()
        canvas.drawRect(0f, 0f, w, h, maskPaint)
        canvas.restoreToCount(layer)
    }

    companion object {
        private const val MOVING_FRAME_MS = 45L
        private const val IDLE_FRAME_MS = 500L
        private const val ZOOM_EASE = 0.06f
        private const val STALE_DIM = 0.45f
    }
}
