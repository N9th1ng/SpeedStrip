package app.speedstrip.map

import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The roads of one tile from an Overpass server (OpenStreetMap data). The query asks for the three
 * road classes one after another, without tags (a third of the size), each followed by a count:
 * the counts separate the classes in the reply and prove that nothing was cut off.
 * Pure Kotlin apart from org.json (unit-tested).
 */
object Overpass {
    /** Public servers, tried in this order; the first one answers best from Russia. */
    val SERVERS = listOf(
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
    )

    /** `highway` values per class, in the order of the query: major, middle, minor. */
    private val QUERY_CLASSES = listOf(
        RoadTile.MAJOR to "^(motorway|trunk|primary)(_link)?$",
        RoadTile.MIDDLE to "^(secondary|tertiary)(_link)?$",
        RoadTile.MINOR to "^(unclassified|residential|living_street)$",
    )

    /** Points of a road closer together than this are merged. */
    const val THIN_M = 1.5

    fun query(box: Bbox): String {
        val b = String.format(Locale.US, "(%.6f,%.6f,%.6f,%.6f)", box.south, box.west, box.north, box.east)
        val sb = StringBuilder("[out:json][timeout:25];")
        for ((_, regex) in QUERY_CLASSES) sb.append("way[highway~\"").append(regex).append("\"]").append(b)
            .append(";out ids geom;out count;")
        return sb.toString()
    }

    sealed interface Result {
        class Ok(val tile: RoadTile) : Result

        /** Not usable and not to be cached: the server was overloaded or cut the answer short. */
        data class Rejected(val why: String) : Result
    }

    fun parse(json: String, tile: Tile, nowMs: Long): Result {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return Result.Rejected("не JSON: ${json.trim().take(60)}")
        }
        root.optString("remark").takeIf { it.isNotBlank() }?.let { return Result.Rejected("сервер: ${it.take(80)}") }
        val elements = root.optJSONArray("elements") ?: return Result.Rejected("нет списка elements")
        val box = GeoMath.bbox(tile)
        val out = Array(RoadTile.CLASSES) { IntList() }
        var cls = 0
        var ways = 0
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            when (e.optString("type")) {
                "way" -> {
                    if (cls >= QUERY_CLASSES.size) return Result.Rejected("лишние данные в ответе")
                    ways++
                    val geometry = e.optJSONArray("geometry") ?: continue
                    val pts = DoubleArray(geometry.length() * 2)
                    var n = 0
                    for (k in 0 until geometry.length()) {
                        val p = geometry.optJSONObject(k) ?: continue
                        pts[n++] = p.getDouble("lat")
                        pts[n++] = p.getDouble("lon")
                    }
                    addWay(pts.copyOf(n), box, out[QUERY_CLASSES[cls].first])
                }
                "count" -> {
                    val declared = e.optJSONObject("tags")?.optString("ways")?.toIntOrNull()
                    if (declared != ways) return Result.Rejected("ответ неполный ($ways дорог из $declared)")
                    ways = 0
                    cls++
                }
            }
        }
        if (cls != QUERY_CLASSES.size) return Result.Rejected("ответ оборван (классов $cls из ${QUERY_CLASSES.size})")
        return Result.Ok(RoadTile(tile, nowMs, Array(RoadTile.CLASSES) { out[it].toArray() }))
    }

    private fun addWay(points: DoubleArray, box: Bbox, into: IntList) {
        val p = GeoMath.thin(points, THIN_M)
        for (i in 0 until p.size / 2 - 1) {
            val c = GeoMath.clip(p[2 * i], p[2 * i + 1], p[2 * i + 2], p[2 * i + 3], box) ?: continue
            if (c[0] == c[2] && c[1] == c[3]) continue
            for (v in c) into.add((v * GeoMath.E7).roundToInt())
        }
    }

    private class IntList {
        private var a = IntArray(1024)
        private var n = 0
        fun add(v: Int) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = v
        }
        fun toArray(): IntArray = a.copyOf(n)
    }
}
