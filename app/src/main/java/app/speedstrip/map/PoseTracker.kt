package app.speedstrip.map

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** One position report. [bearing] in degrees clockwise from north, null when the receiver has none. */
data class MapFix(val lat: Double, val lon: Double, val bearing: Float?, val speedMs: Float, val atNanos: Long)

/** Where the car is drawn right now. [stale]: the fix is old (tunnel), the map stands still. */
data class MapPose(val lat: Double, val lon: Double, val heading: Float, val stale: Boolean)

/**
 * Turns one GPS fix a second into a smooth pose for every frame:
 * - between fixes the car is moved on along its course by its speed, for at most [COAST_MS];
 * - a new fix never makes the map jump: the difference to where the car was drawn fades out;
 * - the course follows the fixes along the shorter arc, and is frozen below walking pace and in
 *   reverse, where a GPS course is noise or points backwards;
 * - without fixes for [STALE_MS] the pose is marked stale.
 * Times are `elapsedRealtimeNanos`. Not thread-safe: use from one thread. Pure Kotlin (unit-tested).
 */
class PoseTracker {
    private var fix: MapFix? = null
    private var course = 0f          // direction of travel the position is moved along
    private var haveCourse = false
    private var courseLive = false   // hysteresis: the fixes' bearings are being followed
    private var reverse = false

    private var heading = 0f         // drawn heading
    private var haveHeading = false
    private var errEast = 0.0        // drawn position minus predicted position, metres; fades out
    private var errNorth = 0.0
    private var lastPoseAt = 0L
    private var lastLat = 0.0
    private var lastLon = 0.0
    private var haveLast = false

    fun onFix(f: MapFix, inReverse: Boolean) {
        val kmh = f.speedMs * 3.6f
        courseLive = if (courseLive) kmh >= SLOW_KMH else kmh >= FAST_KMH
        reverse = inReverse
        val b = f.bearing
        if (b != null && !inReverse && (courseLive || !haveCourse)) {
            course = norm(b)
            haveCourse = true
        }
        if (haveLast) {
            // Keep the car where it was last drawn; the difference to the new prediction decays in pose().
            val at = predict(f, maxOf(lastPoseAt, f.atNanos), f.speedMs)
            errEast = (lastLon - at.second) * GeoMath.metersPerDegLon(f.lat)
            errNorth = (lastLat - at.first) * GeoMath.METERS_PER_DEG_LAT
            if (errEast * errEast + errNorth * errNorth > JUMP_M * JUMP_M) {
                errEast = 0.0 // a real jump (first fix after a tunnel): go there at once
                errNorth = 0.0
            }
        }
        fix = f
    }

    /** [carSpeedMs]: the car's own speed when known (fresher than the GPS one). */
    fun pose(nowNanos: Long, carSpeedMs: Float?): MapPose? {
        val f = fix ?: return null
        val ageMs = (nowNanos - f.atNanos) / 1_000_000L
        val dtMs = if (lastPoseAt == 0L) 0L else ((nowNanos - lastPoseAt) / 1_000_000L).coerceIn(0L, 1_000L)
        lastPoseAt = nowNanos

        val decay = exp(-dtMs / ERROR_FADE_MS)
        errEast *= decay
        errNorth *= decay
        val p = predict(f, nowNanos, carSpeedMs ?: f.speedMs)
        val lat = p.first + errNorth / GeoMath.METERS_PER_DEG_LAT
        val lon = p.second + errEast / GeoMath.metersPerDegLon(f.lat)

        if (!haveHeading) {
            heading = course
            haveHeading = haveCourse
        } else {
            val diff = shortest(course - heading)
            heading = norm(heading + diff * (1.0 - exp(-dtMs / HEADING_FADE_MS)).toFloat())
        }
        lastLat = lat
        lastLon = lon
        haveLast = true
        return MapPose(lat, lon, heading, stale = ageMs > STALE_MS)
    }

    private fun predict(f: MapFix, nowNanos: Long, speedMs: Float): Pair<Double, Double> {
        val dt = ((nowNanos - f.atNanos) / 1e9).coerceIn(0.0, COAST_MS / 1000.0)
        val dist = speedMs.coerceIn(0f, MAX_MS) * dt * (if (reverse) -1 else 1)
        val rad = Math.toRadians(course.toDouble())
        return GeoMath.offset(f.lat, f.lon, dist * sin(rad), dist * cos(rad))
    }

    companion object {
        const val COAST_MS = 2_000L
        const val STALE_MS = 5_000L
        const val FAST_KMH = 6f
        const val SLOW_KMH = 4f
        private const val MAX_MS = 70f
        private const val ERROR_FADE_MS = 600.0
        private const val HEADING_FADE_MS = 350.0
        private const val JUMP_M = 60.0

        fun norm(deg: Float): Float = ((deg % 360f) + 360f) % 360f

        /** [deg] as the shorter way round, in -180..180. */
        fun shortest(deg: Float): Float {
            val d = norm(deg)
            return if (d > 180f) d - 360f else d
        }
    }
}
