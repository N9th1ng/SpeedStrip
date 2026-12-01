package app.speedstrip.map

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * One layer of one tile from an Overpass server (OpenStreetMap data): the text of the request and
 * the reading of the reply. Every request also asks for counts, which prove that nothing was cut
 * off. Pure Kotlin apart from org.json (unit-tested).
 */
object Overpass {
    /** Public servers, tried in this order; the first one answers best from Russia. */
    val SERVERS = listOf(
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
    )

    private const val MAJOR = "motorway|trunk|primary"
    private const val MIDDLE = "secondary|tertiary"
    private const val MINOR = "unclassified|residential|living_street"
    private val MAJOR_SET = MAJOR.split('|').toSet()
    private val MIDDLE_SET = MIDDLE.split('|').toSet()
    private val MINOR_SET = MINOR.split('|').toSet()

    /** Points of an outline closer together than this are merged (roads keep every point). */
    const val THIN_M = 1.5

    fun query(layer: Layer, box: Bbox): String {
        val b = String.format(Locale.US, "(%.6f,%.6f,%.6f,%.6f)", box.south, box.west, box.north, box.east)
        val head = "[out:json][timeout:25];"
        return when (layer) {
            // The server keeps only the five tags the map uses (a third of the full reply) and sends
            // the line as [lon, lat] pairs; the count before it says how many roads must follow.
            Layer.ROADS -> head + "way[highway~\"^($MAJOR|$MIDDLE|$MINOR)(_link)?$\"]$b;out count;" +
                "convert w ::id=id(),::geom=geom(),h=t[\"highway\"],n=t[\"name\"],o=t[\"oneway\"]," +
                "j=t[\"junction\"],r=t[\"ref\"];out geom;"
            else -> throw IllegalArgumentException("no query for $layer")
        }
    }

    sealed interface Result {
        class Ok(val data: TileData) : Result

        /** Not usable and not to be cached: the server was overloaded or cut the answer short. */
        data class Rejected(val why: String) : Result
    }

    fun parse(layer: Layer, json: String, tile: Tile, nowMs: Long): Result {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return Result.Rejected("не JSON: ${json.trim().take(60)}")
        }
        root.optString("remark").takeIf { it.isNotBlank() }?.let { return Result.Rejected("сервер: ${it.take(80)}") }
        val elements = root.optJSONArray("elements") ?: return Result.Rejected("нет списка elements")
        return try {
            when (layer) {
                Layer.ROADS -> roads(elements, tile, nowMs)
                else -> Result.Rejected("слой $layer не читается")
            }
        } catch (e: Exception) {
            Result.Rejected("ответ не разобран: ${e.message.orEmpty().take(60)}")
        }
    }

    private fun roads(elements: JSONArray, tile: Tile, nowMs: Long): Result {
        val box = GeoMath.bbox(tile)
        val names = LinkedHashMap<String, Int>()
        fun nameIndex(s: String): Int = if (s.isBlank()) -1 else names.getOrPut(s.trim()) { names.size }
        val ways = ArrayList<RoadWay>()
        var declared = -1
        var seen = 0
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            when (e.optString("type")) {
                "count" -> declared = e.optJSONObject("tags")?.optString("ways")?.toIntOrNull() ?: -1
                "w" -> {
                    seen++
                    val tags = e.optJSONObject("tags") ?: continue
                    val highway = tags.optString("h")
                    val base = highway.removeSuffix("_link")
                    val cls = when (base) {
                        in MAJOR_SET -> RoadTile.MAJOR
                        in MIDDLE_SET -> RoadTile.MIDDLE
                        in MINOR_SET -> RoadTile.MINOR
                        else -> continue
                    }
                    val geometry = e.optJSONObject("geometry") ?: continue
                    if (geometry.optString("type") != "LineString") continue
                    val coords = geometry.optJSONArray("coordinates") ?: continue
                    var pts = DoubleArray(coords.length() * 2)
                    var n = 0
                    for (k in 0 until coords.length()) {
                        val p = coords.optJSONArray(k) ?: continue
                        pts[n++] = p.getDouble(1) // lat
                        pts[n++] = p.getDouble(0) // lon
                    }
                    pts = pts.copyOf(n)
                    val oneway = tags.optString("o")
                    val roundabout = tags.optString("j") == "roundabout"
                    var flags = 0
                    if (highway.endsWith("_link")) flags = flags or RoadWay.LINK
                    if (roundabout) flags = flags or RoadWay.ROUNDABOUT or RoadWay.ONEWAY
                    when (oneway) {
                        "yes", "true", "1" -> flags = flags or RoadWay.ONEWAY
                        "-1", "reverse" -> {
                            pts = reversed(pts)
                            flags = flags or RoadWay.ONEWAY
                        }
                        "no" -> Unit
                        // A motorway is one-way unless it says otherwise.
                        else -> if (base == "motorway" && flags and RoadWay.LINK == 0) flags = flags or RoadWay.ONEWAY
                    }
                    val name = nameIndex(tags.optString("n"))
                    val ref = nameIndex(tags.optString("r"))
                    for (piece in cut(pts, box)) ways += RoadWay(e.optLong("id"), cls, flags, name, ref, piece)
                }
            }
        }
        if (declared < 0) return Result.Rejected("ответ оборван (нет числа дорог)")
        if (declared != seen) return Result.Rejected("ответ неполный ($seen дорог из $declared)")
        return Result.Ok(RoadTile(tile, nowMs, names.keys.toTypedArray(), ways.toTypedArray()))
    }

    private fun reversed(pts: DoubleArray): DoubleArray {
        val n = pts.size / 2
        return DoubleArray(pts.size) { i -> pts[2 * (n - 1 - i / 2) + i % 2] }
    }

    /**
     * The parts of a line (lat, lon pairs) inside [box], as integer points. Every point of the road
     * is kept: roads meet at shared points, and the pieces of a road cut by the border of two tiles
     * end in the very same point on both sides (the same segment cut by the same line).
     */
    internal fun cut(pts: DoubleArray, box: Bbox): List<IntArray> {
        val out = ArrayList<IntArray>()
        var piece = ArrayList<Int>()
        fun flush() {
            if (piece.size >= 4) out += piece.toIntArray()
            piece = ArrayList()
        }
        for (i in 0 until pts.size / 2 - 1) {
            val c = GeoMath.clip(pts[2 * i], pts[2 * i + 1], pts[2 * i + 2], pts[2 * i + 3], box)
            if (c == null) {
                flush()
                continue
            }
            val a0 = e7(c[0])
            val a1 = e7(c[1])
            val b0 = e7(c[2])
            val b1 = e7(c[3])
            if (a0 == b0 && a1 == b1) continue
            val n = piece.size
            if (n == 0 || piece[n - 2] != a0 || piece[n - 1] != a1) {
                flush()
                piece.add(a0)
                piece.add(a1)
            }
            piece.add(b0)
            piece.add(b1)
        }
        flush()
        return out
    }

    internal fun e7(v: Double): Int = (v * GeoMath.E7).roundToInt()
}
