package app.speedstrip.map

import app.speedstrip.navi.Side
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What Navigator says about the next maneuver, as far as the map needs it. [distanceM] is what is
 * left now (the hint's number minus what the car has driven since it appeared). With [alert] the
 * hint is about a camera, not about the maneuver: its distance and "street" mean something else.
 */
data class RouteHint(val distanceM: Float?, val street: String?, val alert: Boolean, val side: Side)

enum class Outcome {
    /** The turn was found on the map: the line ends in it, the street to take is marked. */
    ANCHOR,

    /** No street named: the line runs the hinted distance along the road and ends in a marker. */
    AHEAD_MARK,

    /** The road ahead, without a marker: where exactly the maneuver is, is not known. */
    AHEAD_ONLY,

    /** The road ahead up to a fork where either branch could be the route. */
    FORK,
}

/** The highlight: polylines of lat, lon pairs in 1e-7 degrees; [line] starts at the car. */
class RouteShape(val line: IntArray, val onto: List<IntArray>, val marker: IntArray?, val outcome: Outcome)

/**
 * The stretch of road up to Navigator's next maneuver. Navigator gives neither the route nor the
 * destination, only "in 350 m onto such a street", so the route is rebuilt on the road graph: from
 * the car's place forward along the road for that distance, looking there for the named street.
 * Wherever the way is not certain the line stops: nothing is better than a wrong turn.
 * Pure Kotlin (unit-tested).
 */
class RoutePreview {
    private var anchor: Long? = null
    private var anchorStreet: String? = null
    private var anchorSide: Side = Side.UNKNOWN

    /** What happened in the last [update], for the settings screen. */
    var note: String = ""
        private set

    fun reset() {
        anchor = null
        anchorStreet = null
        anchorSide = Side.UNKNOWN
    }

    /** [maxM]: how far ahead the map can show anything. */
    fun update(net: RoadNet, match: RoadMatch?, hint: RouteHint?, maxM: Float): RouteShape? {
        if (hint == null) {
            reset()
            note = "подсказки нет"
            return null
        }
        if (match == null || !match.confident) {
            note = if (match == null) "машина не на дороге карты" else "привязка к дороге неуверенная"
            return null
        }
        val street = hint.street?.takeIf { !hint.alert && StreetNames.key(it).isNotEmpty() }
        if (!hint.alert && anchor != null && (street == null || StreetNames.key(street) != StreetNames.key(anchorStreet.orEmpty()))) reset()
        if (hint.alert && anchor == null) {
            note = "камера: место манёвра неизвестно"
            return null
        }
        val d = if (hint.alert) null else hint.distanceM?.coerceAtLeast(0f)
        if (!hint.alert && d == null) {
            reset()
            note = "расстояние не разобрано"
            return null
        }
        val tol = if (d == null) 0f else maxOf(MIN_TOLERANCE_M, d * TOLERANCE_PART)
        val limit = if (d == null) maxM else minOf(d + tol, maxM)
        val walk = walk(net, match.half, net.lengthM(match.half) - match.alongM, limit)
        val start = intArrayOf(Overpass.e7(match.lat), Overpass.e7(match.lon))

        // The turn: a kept one that is still ahead, else the node nearest to the hinted distance
        // where the named street leaves.
        var at = -1
        if (anchor != null) {
            at = walk.halves.indices.firstOrNull { endKey(net, walk.halves[it]) == anchor } ?: -1
            if (at >= 0 && d != null && abs(walk.dist[at] - d) > tol * KEEP_TOLERANCE) at = -1
            if (at < 0) reset()
        }
        if (at < 0 && street != null && d != null) {
            var bestGap = Float.MAX_VALUE
            for (i in walk.halves.indices) {
                val gap = abs(walk.dist[i] - d)
                if (gap > tol || gap >= bestGap) continue
                if (turnsOnto(net, walk.halves[i], street, hint.side).isEmpty()) continue
                at = i
                bestGap = gap
            }
            if (at >= 0) {
                anchor = endKey(net, walk.halves[at])
                anchorStreet = street
                anchorSide = hint.side
            }
        }
        val name = anchorStreet
        if (at >= 0 && name != null && turnsOnto(net, walk.halves[at], name, anchorSide).isNotEmpty()) {
            val h = walk.halves[at]
            val exits = turnsOnto(net, h, name, anchorSide)
            val length = if (exits.size == 1) ONTO_M else ONTO_BOTH_M
            val onto = exits.map { e ->
                val w = walk(net, e, net.lengthM(e), length)
                polyline(net, intArrayOf(net.fromLat(e), net.fromLon(e)), w, length)
            }
            val node = intArrayOf(net.toLat(h), net.toLon(h))
            note = "поворот найден: ${walk.dist[at].roundToInt()} м, «${net.name(exits[0])}»"
            return RouteShape(polyline(net, start, walk, walk.dist[at]), onto, node, Outcome.ANCHOR)
        }
        if (d == null) { // an alert whose kept turn is no longer ahead
            note = "камера: место манёвра неизвестно"
            return null
        }

        if (walk.end == End.FORK && walk.total < d) {
            note = "спорная развилка через ${walk.total.roundToInt()} м" + (street?.let { ", «$it» не найдена" } ?: "")
            return RouteShape(polyline(net, start, walk, walk.total), emptyList(), null, Outcome.FORK)
        }
        val reach = minOf(d, walk.total)
        val line = polyline(net, start, walk, reach)
        val known = street == null && d <= maxM && (walk.total >= d || walk.end == End.ROAD_ENDS && d - walk.total <= tol)
        return if (known) {
            note = "манёвр через ${reach.roundToInt()} м, улица не названа"
            RouteShape(line, emptyList(), intArrayOf(line[line.size - 2], line[line.size - 1]), Outcome.AHEAD_MARK)
        } else {
            note = when {
                street != null -> "«$street» на карте не найдена"
                d > maxM -> "манёвр дальше края карты"
                else -> "дорога кончается раньше манёвра"
            }
            RouteShape(line, emptyList(), null, Outcome.AHEAD_ONLY)
        }
    }

    /**
     * The ways out of the end of [h] onto the street called [street], unless [h] is that street
     * itself. With a known [side] only the ways out to that side count (and those nearly straight
     * on): a junction where the street leaves only to the other side is not the turn Navigator
     * means, e.g. the first carriageway of a divided road when the turn is onto the far one.
     */
    private fun turnsOnto(net: RoadNet, h: Int, street: String, side: Side): List<Int> {
        val own = net.name(h)
        if (own != null && StreetNames.matches(own, street)) return emptyList()
        return net.out(h).filter { e ->
            if (net.name(e)?.let { StreetNames.matches(it, street) } != true) return@filter false
            val t = RoadNet.turn(net.bearing(h), net.bearing(e))
            when (side) {
                Side.RIGHT -> t > -SIDE_MIN_DEG
                Side.LEFT -> t < SIDE_MIN_DEG
                Side.UNKNOWN -> true
            }
        }
    }

    private enum class End { REACHED, ROAD_ENDS, FORK }

    /** The half-edges driven and, for each, the metres from the start to its end. */
    private class Walk(val halves: IntArray, val dist: FloatArray, val end: End) {
        val total: Float get() = dist.last()
    }

    /** Forward from the half-edge [first], of which [firstLeftM] are still ahead, for [limitM] metres. */
    private fun walk(net: RoadNet, first: Int, firstLeftM: Float, limitM: Float): Walk {
        val halves = ArrayList<Int>()
        val dist = ArrayList<Float>()
        val seen = HashSet<Int>()
        var h = first
        var total = firstLeftM
        var end = End.REACHED
        while (true) {
            halves += h
            dist += total
            seen += h
            if (total >= limitM || halves.size >= MAX_STEPS) break
            val next = next(net, h)
            if (next < 0 || next in seen) {
                end = if (next == FORK) End.FORK else End.ROAD_ENDS
                break
            }
            h = next
            total += net.lengthM(h)
        }
        return Walk(halves.toIntArray(), dist.toFloatArray(), end)
    }

    /** The half-edge the road continues on after [h], or [ROAD_ENDS] / [FORK]. */
    private fun next(net: RoadNet, h: Int): Int {
        val options = net.out(h)
        if (options.isEmpty()) return ROAD_ENDS
        val bearing = net.bearing(h)
        val name = net.name(h)
        val id = net.way(h).id
        val same = options.filter { net.way(it).id == id || name != null && net.name(it) == name }
        if (same.size == 1) return same[0]
        val pool = (if (same.isEmpty()) options.toList() else same)
            .sortedBy { abs(RoadNet.turn(bearing, net.bearing(it))) }
        val best = abs(RoadNet.turn(bearing, net.bearing(pool[0])))
        if (best > STRAIGHT_DEG) return if (same.isEmpty()) ROAD_ENDS else FORK
        if (pool.size == 1) return pool[0]
        val second = abs(RoadNet.turn(bearing, net.bearing(pool[1])))
        return if (second - best >= CLEAR_DEG) pool[0] else FORK
    }

    private fun endKey(net: RoadNet, h: Int): Long = RoadNet.key(net.toLat(h), net.toLon(h))

    /** [start], then the ends of the walked half-edges up to [lengthM] from the start (the last one cut there). */
    private fun polyline(net: RoadNet, start: IntArray, walk: Walk, lengthM: Float): IntArray {
        val out = ArrayList<Int>()
        out += start[0]
        out += start[1]
        var before = 0f
        for (i in walk.halves.indices) {
            val h = walk.halves[i]
            val at = walk.dist[i]
            if (at <= lengthM) {
                out += net.toLat(h)
                out += net.toLon(h)
            } else {
                // Part of this half-edge: from the previous point towards its end.
                val part = ((lengthM - before) / (at - before)).coerceIn(0f, 1f)
                val lat0 = out[out.size - 2]
                val lon0 = out[out.size - 1]
                if (part > 0f) {
                    out += (lat0 + (net.toLat(h) - lat0) * part).roundToInt()
                    out += (lon0 + (net.toLon(h) - lon0) * part).roundToInt()
                }
                break
            }
            before = at
        }
        return out.toIntArray()
    }

    companion object {
        private const val ROAD_ENDS = -1
        private const val FORK = -2
        private const val MAX_STEPS = 400

        /** The maneuver is looked for this far around the hinted distance: 40 m or a quarter of it. */
        const val MIN_TOLERANCE_M = 40f
        const val TOLERANCE_PART = 0.25f

        /** A turn already found is kept a little more generously than a new one is accepted. */
        const val KEEP_TOLERANCE = 1.5f

        /** A continuation under another name counts as "the same road" only this straight... */
        const val STRAIGHT_DEG = 45f

        /** ...and this much straighter than the next best one. */
        const val CLEAR_DEG = 25f
        const val SIDE_MIN_DEG = 10f

        /** How far the street to turn onto is marked: one way, or both ways when the side is unknown. */
        const val ONTO_M = 150f
        const val ONTO_BOTH_M = 80f
    }
}
