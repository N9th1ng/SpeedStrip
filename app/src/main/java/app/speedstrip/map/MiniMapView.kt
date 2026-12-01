package app.speedstrip.map

import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.View
import app.speedstrip.LiveState
import kotlin.math.min

/**
 * The mini-map: the roads around the car as plain lines on a transparent background, turned so that
 * the car's course points up, with a fixed arrow for the car. Under the roads it can show pale
 * fills (parks, water, buildings: a picture baked by [LandBaker]), over them the stretch of road up
 * to Navigator's next maneuver, below them the name of the street.
 *
 * The lines arrive once per GPS fix as metres around an anchor point ([scene]); every frame only
 * moves and turns those points to where [tracker] puts the car. Everything is drawn opaque into one
 * layer whose alpha is the brightness, so crossing lines do not make brighter spots.
 *
 * With a tilt ([MapLook.tilted]) the lines are first laid out flat around the car, cut to the
 * rectangle of ground that is shown, and drawn under a projective matrix that leans that rectangle
 * back; the mask, the car's arrow and the street name stay upright.
 */
class MiniMapView(
    context: Context,
    private val tracker: PoseTracker,
    private val look: MapLook,
) : View(context) {

    var scene: Scene? = null
        set(value) {
            field = value
            invalidate()
        }

    var land: LandPicture? = null
        set(value) {
            if (field === value) return
            field = value
            landShader = value?.let { BitmapShader(it.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            invalidate()
        }

    private val matrix = Matrix()
    private val landMatrix = Matrix()
    private val tiltMatrix = Matrix()
    private var buf = FloatArray(0)
    private var cut = FloatArray(0)
    private val point = FloatArray(2)
    private val ground = FloatArray(8)
    private var rangeM = 0f
    private var lastFrameAt = 0L
    private var landShader: BitmapShader? = null

    private val roadColors = MapPalette.roads(look.roadColor)
    private val roadPaints = Array(RoadTile.CLASSES) { linePaint(roadColors[it]) }
    private val yardPaint = linePaint(MapPalette.dim(roadColors[RoadTile.MINOR], 0.72f))
    private val chevronPaint = linePaint(0xFF3D4A66.toInt())
    private val routePaint = linePaint(MapPalette.route(look.routeColor))
    private val ontoPaint = linePaint(MapPalette.dim(MapPalette.route(look.routeColor), 0.8f))
    private val markerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = MapPalette.route(look.routeColor)
    }
    private val markerEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val landPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val landTiltPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val layerPaint = Paint()
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val horizonPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private var horizonTop = Float.NaN
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xB39FB0CC.toInt()
    }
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
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }

    private val frames = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val now = SystemClock.elapsedRealtime()
            // Smooth while driving, a slow tick otherwise (a new fix or new roads redraw by themselves).
            val every = if ((LiveState.speedKmh ?: 0f) >= 1f) MOVING_FRAME_MS else IDLE_FRAME_MS
            if (isShown && now - lastFrameAt >= every) invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun linePaint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
        val k = look.thickness
        roadPaints[RoadTile.MINOR].strokeWidth = side * 0.009f * k
        roadPaints[RoadTile.MIDDLE].strokeWidth = side * 0.015f * k
        roadPaints[RoadTile.MAJOR].strokeWidth = side * 0.024f * k
        yardPaint.strokeWidth = side * 0.005f * k
        chevronPaint.strokeWidth = side * 0.0045f * k
        routePaint.strokeWidth = side * 0.024f * k * ROUTE_WIDTH
        ontoPaint.strokeWidth = side * 0.024f * k * ROUTE_WIDTH
        markerEdge.strokeWidth = side * 0.007f
        rimPaint.strokeWidth = side * 0.008f
        // A round map ends in a sharp edge, the usual one fades out from 70 % of its radius.
        val stops = if (look.circle) floatArrayOf(0f, 0.975f, 0.99f) else floatArrayOf(0f, 0.7f, 1f)
        maskPaint.shader = RadialGradient(
            w / 2f, h / 2f, side / 2f,
            intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT), stops, Shader.TileMode.CLAMP,
        )
        horizonTop = Float.NaN
        val a = side * 0.05f
        arrow.reset()
        arrow.moveTo(0f, -a)
        arrow.lineTo(0.72f * a, 0.9f * a)
        arrow.lineTo(0f, 0.45f * a)
        arrow.lineTo(-0.72f * a, 0.9f * a)
        arrow.close()
        arrowEdge.strokeWidth = side * 0.006f
        namePaint.textSize = side * 0.062f
        namePaint.setShadowLayer(side * 0.014f, 0f, 0f, Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        lastFrameAt = SystemClock.elapsedRealtime()
        val s = scene ?: return
        val speedKmh = LiveState.speedKmh
        val pose = tracker.pose(SystemClock.elapsedRealtimeNanos(), speedKmh?.let { it / 3.6f }) ?: return
        LiveState.mapAccelerated = canvas.isHardwareAccelerated
        val w = width.toFloat()
        val h = height.toFloat()
        val side = min(w, h)
        val half = side / 2f
        val tilted = look.tilted

        val target = MapGeometry.rangeM(look.rangeM, speedKmh ?: 0f, look.autoZoom, tilted)
        rangeM = if (rangeM == 0f) target else rangeM + (target - rangeM) * ZOOM_EASE
        val scale = half / rangeM
        val carX = w / 2f
        val carY = if (tilted) h * Tilt.CAR_Y else h / 2f
        val turn = if (look.northUp) 0f else -pose.heading

        val east = ((pose.lon - s.anchorLon) * GeoMath.metersPerDegLon(s.anchorLat)).toFloat()
        val north = ((pose.lat - s.anchorLat) * GeoMath.METERS_PER_DEG_LAT).toFloat()
        matrix.setTranslate(-east, -north)
        matrix.postScale(scale, -scale) // metres to pixels, north up
        matrix.postRotate(turn)         // the course points up
        matrix.postTranslate(carX, carY)

        // The rectangle of flat ground a tilted map shows, and where its corners land in the window.
        var left = 0f
        var top = 0f
        var right = 0f
        var bottom = 0f
        if (tilted) {
            val ahead = MapGeometry.tiltAheadM(rangeM, look.tiltDeg) * scale
            val behind = MapGeometry.TILT_BEHIND * rangeM * scale
            val groundW = MapGeometry.TILT_WIDTH * rangeM * scale
            left = carX - groundW / 2f
            right = carX + groundW / 2f
            top = carY - ahead
            bottom = carY + behind
            ground[0] = left; ground[1] = top
            ground[2] = right; ground[3] = top
            ground[4] = right; ground[5] = bottom
            ground[6] = left; ground[7] = bottom
            val corners = Tilt.corners(side, carX, carY, groundW, ahead, behind, look.tiltDeg)
            tiltMatrix.setPolyToPoly(ground, 0, corners, 0, 4)
            if (corners[1] != horizonTop) {
                // The far edge of the ground fades out instead of ending in a straight line.
                horizonTop = corners[1]
                horizonPaint.shader = LinearGradient(
                    0f, horizonTop, 0f, horizonTop + side * HORIZON_FADE,
                    Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP,
                )
            }
        }

        layerPaint.alpha = (255 * look.brightness * (if (pose.stale) STALE_DIM else 1f)).toInt().coerceIn(0, 255)
        val layer = canvas.saveLayer(0f, 0f, w, h, layerPaint)
        if (tilted) {
            canvas.save()
            canvas.concat(tiltMatrix)
        }

        land?.let { p ->
            val kx = GeoMath.metersPerDegLon(p.anchorLat)
            val pe = ((pose.lon - p.anchorLon) * kx).toFloat()
            val pn = ((pose.lat - p.anchorLat) * GeoMath.METERS_PER_DEG_LAT).toFloat()
            landMatrix.setScale(p.metresPerPx, -p.metresPerPx) // picture pixels to metres, north up
            landMatrix.postTranslate(-p.radiusM - pe, p.radiusM - pn)
            landMatrix.postScale(scale, -scale)
            landMatrix.postRotate(turn)
            landMatrix.postTranslate(carX, carY)
            if (tilted) {
                // Only the ground rectangle is drawn: beyond it the projection has no meaning.
                val shader = landShader
                if (shader != null) {
                    shader.setLocalMatrix(landMatrix)
                    landTiltPaint.shader = shader
                    canvas.drawRect(left, top, right, bottom, landTiltPaint)
                }
            } else {
                canvas.drawBitmap(p.bitmap, landMatrix, landPaint)
            }
        }

        fun lines(src: FloatArray, paint: Paint) {
            if (src.isEmpty()) return
            if (buf.size < src.size) buf = FloatArray(src.size)
            matrix.mapPoints(buf, 0, src, 0, src.size / 2)
            if (tilted) {
                if (cut.size < src.size) cut = FloatArray(src.size)
                val n = SegClip.into(buf, src.size, left, top, right, bottom, cut)
                if (n > 0) canvas.drawLines(cut, 0, n, paint)
            } else {
                canvas.drawLines(buf, 0, src.size, paint)
            }
        }
        lines(s.yards, yardPaint)
        for (c in 0 until RoadTile.CLASSES) lines(s.classes[c], roadPaints[c])
        if (rangeM <= CHEVRON_MAX_RANGE_M) lines(s.chevrons, chevronPaint)
        lines(s.onto, ontoPaint)
        lines(s.route, routePaint)
        s.marker?.let { m ->
            matrix.mapPoints(point, 0, m, 0, 1)
            if (!tilted || point[0] in left..right && point[1] in top..bottom) {
                val r = side * 0.028f * look.thickness.coerceIn(0.8f, 1.4f)
                canvas.drawCircle(point[0], point[1], r, markerFill)
                canvas.drawCircle(point[0], point[1], r, markerEdge)
            }
        }

        if (tilted) {
            canvas.restore()
            canvas.drawRect(0f, 0f, w, h, horizonPaint)
        }
        canvas.drawRect(0f, 0f, w, h, maskPaint)
        if (look.circle) canvas.drawCircle(w / 2f, h / 2f, half - rimPaint.strokeWidth, rimPaint)
        canvas.save()
        canvas.translate(carX, carY)
        if (look.northUp) canvas.rotate(pose.heading)
        canvas.drawPath(arrow, arrowFill)
        canvas.drawPath(arrow, arrowEdge)
        canvas.restore()
        s.street?.let { name ->
            val text = TextUtils.ellipsize(name, namePaint, w * 0.86f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(text, w / 2f, h - side * (if (look.circle) NAME_UP_ROUND else NAME_UP), namePaint)
        }
        canvas.restoreToCount(layer)
    }

    companion object {
        private const val MOVING_FRAME_MS = 45L
        private const val IDLE_FRAME_MS = 500L
        private const val ZOOM_EASE = 0.06f
        private const val STALE_DIM = 0.45f

        /** The highlighted route is a little wider than the widest road under it. */
        private const val ROUTE_WIDTH = 1.15f

        /** One-way arrows are noise once the map is zoomed out this far. */
        private const val CHEVRON_MAX_RANGE_M = 450f

        /** The street name's baseline above the bottom edge, in window sides: higher in a round map, clear of the rim. */
        private const val NAME_UP = 0.05f
        private const val NAME_UP_ROUND = 0.13f

        /** The far edge of a tilted map fades out over this part of the window side. */
        private const val HORIZON_FADE = 0.14f
    }
}
