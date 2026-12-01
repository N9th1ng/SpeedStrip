package app.speedstrip.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.roundToInt

/**
 * The fills of the map (parks, water, buildings) drawn once into a picture: north up, [anchorLat],
 * [anchorLon] in its middle, [metresPerPx] metres per pixel. Each frame only turns and moves it.
 */
class LandPicture(val bitmap: Bitmap, val anchorLat: Double, val anchorLon: Double, val metresPerPx: Float) {
    /** Metres from the middle to an edge. */
    val radiusM: Float get() = bitmap.width * metresPerPx / 2f
}

/**
 * Draws the fills. Thousands of outlines would be too much to fill on every frame while the map
 * turns, and they are pale and soft anyway, so they are painted once per few hundred metres of
 * driving, off the main thread, and reused as a picture.
 */
object LandBaker {
    const val GREEN = 0x6B2F8F5B
    const val WATER = 0x993A86D6.toInt()
    const val BUILDING = 0x559FB0CC

    /** The picture is never larger than this many pixels across. */
    const val MAX_PX = 1024

    /** Rivers drawn as lines are this wide on the ground. */
    private const val RIVER_M = 7f

    /**
     * [green], [water], [buildings]: outlines as x, y pairs in metres east/north of the anchor;
     * [rivers]: segments in the same metres. [radiusM]: how far from the anchor the picture reaches;
     * [pxPerM]: the scale wanted (reduced when the picture would be larger than [MAX_PX]).
     */
    fun bake(
        anchorLat: Double, anchorLon: Double, radiusM: Float, pxPerM: Float,
        green: List<FloatArray>, water: List<FloatArray>, rivers: FloatArray, buildings: List<FloatArray>,
    ): LandPicture {
        val scale = minOf(pxPerM, MAX_PX / (2f * radiusM))
        val size = (2f * radiusM * scale).roundToInt().coerceAtLeast(2)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Metres (north up) to pixels (down).
        canvas.translate(size / 2f, size / 2f)
        canvas.scale(scale, -scale)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        fun area(rings: List<FloatArray>, color: Int) {
            if (rings.isEmpty()) return
            // One path per kind: overlapping outlines of one kind do not add up to a darker patch,
            // and holes (which run the other way round) stay holes.
            val path = Path().apply { fillType = Path.FillType.WINDING }
            for (r in rings) {
                if (r.size < 6) continue
                path.moveTo(r[0], r[1])
                var i = 2
                while (i + 1 < r.size) {
                    path.lineTo(r[i], r[i + 1])
                    i += 2
                }
                path.close()
            }
            fill.color = color
            canvas.drawPath(path, fill)
        }
        area(green, GREEN)
        area(water, WATER)
        if (rivers.isNotEmpty()) {
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = maxOf(RIVER_M, 2f / scale)
                color = WATER
            }
            canvas.drawLines(rivers, line)
        }
        area(buildings, BUILDING)
        return LandPicture(bitmap, anchorLat, anchorLon, 1f / scale)
    }
}
