package app.speedstrip.map

import kotlin.math.abs

/**
 * Where on the road graph the car is: the half-edge it drives ([half], see [RoadNet]), how far along
 * it ([alongM] from the half-edge's start), that point, and whether the choice is safe enough to
 * build the route highlight on ([confident] is false when another road fits almost as well).
 */
data class RoadMatch(
    val half: Int,
    val alongM: Float,
    val lat: Double,
    val lon: Double,
    val confident: Boolean,
    val name: String?,
    val wayId: Long,
)

/**
 * Picks the road the car is on, once per position fix. A candidate costs its distance from the fix
 * plus the difference between the car's course and the road's direction; staying on the road of the
 * previous fix is cheaper than jumping to one beside it. Standing still or reversing (the GPS course
 * means nothing then) keeps the previous answer. Pure Kotlin (unit-tested).
 */
class RoadMatcher {
    private var last: RoadMatch? = null
    private var lastNet: RoadNet? = null
    private var lastCourse: Float? = null

    fun reset() {
        last = null
        lastNet = null
        lastCourse = null
    }

    fun update(net: RoadNet, fix: MapFix, inReverse: Boolean): RoadMatch? {
        val moving = fix.speedMs >= MOVING_MS && !inReverse && fix.bearing != null
        val prev = last
        if (!moving && prev != null && lastNet === net) return prev
        val course = if (moving) fix.bearing else lastCourse
        if (moving) lastCourse = fix.bearing

        var best = -1
        var bestCost = Float.MAX_VALUE
        var bestAlong = 0f
        // Every candidate, to judge afterwards how sure the choice is: [half, cost, along, length].
        val costs = ArrayList<FloatArray>()
        for (seg in net.near(fix.lat, fix.lon, RADIUS_M)) {
            val p = net.project(seg, fix.lat, fix.lon)
            var half = -1
            var diff = 0f
            for (dir in 0..1) {
                val h = 2 * seg + dir
                if (!net.allowed(h)) continue
                val d = if (course == null) dir * 1f else abs(RoadNet.turn(course, net.bearing(h)))
                if (half < 0 || d < diff) {
                    half = h
                    diff = d
                }
            }
            if (half < 0) continue
            if (course == null) diff = 0f
            if (moving && diff > MAX_TURN_DEG) continue
            var cost = p[2] + COURSE_WEIGHT * diff
            if (prev != null) {
                if (net.way(half).id == prev.wayId) cost -= SAME_WAY_BONUS
                else if (lastNet === net && touches(net, half, prev.half)) cost -= NEXT_WAY_BONUS
            }
            costs += floatArrayOf(half.toFloat(), cost, p[0], p[1])
            if (cost < bestCost) {
                best = half
                bestCost = cost
                bestAlong = if (half and 1 == 0) p[0] else p[1] - p[0]
            }
        }
        if (best < 0) {
            last = null
            lastNet = net
            return null
        }
        val name = net.name(best)
        val id = net.way(best).id
        // The best candidate that is another road. A stretch of the same street does not count
        // when it is the next piece of it (it touches the chosen one) or lies ahead or behind;
        // one that runs beside the car does: a service road often has the name of the main one.
        var other = Float.MAX_VALUE
        for (c in costs) {
            val h = c[0].toInt()
            if (net.way(h).id == id) continue
            val n = net.name(h)
            if (n != null && n == name) {
                val beside = c[2] > ABEAM_M && c[2] < c[3] - ABEAM_M
                if (!beside || touches(net, h, best)) continue
            }
            if (c[1] < other) other = c[1]
        }
        val len = net.lengthM(best)
        val t = if (len <= 0f) 0.0 else (bestAlong / len).toDouble()
        val lat = (net.fromLat(best) + (net.toLat(best) - net.fromLat(best)) * t) / GeoMath.E7
        val lon = (net.fromLon(best) + (net.toLon(best) - net.fromLon(best)) * t) / GeoMath.E7
        // Without a course (the car has not moved yet) the direction along the road is a guess.
        val confident = course != null && bestCost <= MAX_COST && other - bestCost >= MARGIN
        return RoadMatch(best, bestAlong, lat, lon, confident, name, id).also {
            last = it
            lastNet = net
        }
    }

    private fun touches(net: RoadNet, a: Int, b: Int): Boolean {
        fun same(lat0: Int, lon0: Int, lat1: Int, lon1: Int) = lat0 == lat1 && lon0 == lon1
        return same(net.fromLat(a), net.fromLon(a), net.fromLat(b), net.fromLon(b)) ||
            same(net.fromLat(a), net.fromLon(a), net.toLat(b), net.toLon(b)) ||
            same(net.toLat(a), net.toLon(a), net.fromLat(b), net.fromLon(b)) ||
            same(net.toLat(a), net.toLon(a), net.toLat(b), net.toLon(b))
    }

    companion object {
        const val RADIUS_M = 35f
        const val MOVING_MS = 1.5f

        /** Metres of cost per degree between the car's course and the road. */
        const val COURSE_WEIGHT = 0.35f
        const val MAX_TURN_DEG = 70f
        const val SAME_WAY_BONUS = 12f
        const val NEXT_WAY_BONUS = 6f
        const val MAX_COST = 30f
        const val MARGIN = 6f

        /** A candidate lies beside the car when the car is abeam of it at least this far from its ends. */
        const val ABEAM_M = 1f
    }
}

/**
 * The street name under the map: a new name is shown once two fixes in a row agree on it, so one
 * stray match at a crossroads does not flash another street. No match shows nothing at once.
 */
class StreetLabel {
    private var shown: String? = null
    private var pending: String? = null

    fun update(name: String?): String? {
        if (name == null) {
            shown = null
            pending = null
        } else if (name == shown) {
            pending = null
        } else if (name == pending) {
            shown = name
            pending = null
        } else {
            pending = name
        }
        return shown
    }
}
