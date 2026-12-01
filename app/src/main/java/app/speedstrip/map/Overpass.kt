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
            Layer.YARDS -> head + "way[highway=service][service!~\"^(parking_aisle|driveway)$\"]$b;" + WAYS_OUT
            Layer.BUILDINGS -> head + "way[building]$b;" + WAYS_OUT
            // Five sections, each closed by its count: green ways, green relations, water ways,
            // water relations, river lines. Relations need "skel" to list their member ways.
            Layer.LAND -> head +
                "(way[$GREEN_A]$b;way[$GREEN_B]$b;way[$GREEN_C]$b;);" + WAYS_OUT +
                "(rel[$GREEN_A]$b;rel[$GREEN_B]$b;rel[$GREEN_C]$b;);" + RELS_OUT +
                "(way[natural=water]$b;way[waterway=riverbank]$b;);" + WAYS_OUT +
                "(rel[natural=water]$b;rel[waterway=riverbank]$b;);" + RELS_OUT +
                "way[waterway~\"^(river|canal|stream)$\"]$b;" + WAYS_OUT
        }
    }

    private const val WAYS_OUT = "out ids geom;out count;"
    private const val RELS_OUT = "out skel geom;out count;"
    private const val GREEN_A = "leisure~\"^(park|garden|nature_reserve)$\""
    private const val GREEN_B = "landuse~\"^(forest|cemetery)$\""
    private const val GREEN_C = "natural~\"^(wood|scrub)$\""

    /** Areas smaller than this are not worth a file entry: buildings, and scraps left by cutting. */
    const val MIN_BUILDING_M2 = 30.0
    const val MIN_LAND_M2 = 50.0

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
                Layer.YARDS -> shapes(elements, 1, tile) { s, box ->
                    ShapeTile(tile, nowMs, layer, emptyArray(), segments(s[0], box))
                }
                Layer.BUILDINGS -> shapes(elements, 1, tile) { s, box ->
                    ShapeTile(tile, nowMs, layer, arrayOf(buildings(s[0], box)), IntArray(0))
                }
                Layer.LAND -> shapes(elements, 5, tile) { s, box ->
                    val green = areas(s[0], box) + relationAreas(s[1], box)
                    val water = areas(s[2], box) + relationAreas(s[3], box)
                    ShapeTile(tile, nowMs, layer, arrayOf(green.toTypedArray(), water.toTypedArray()), segments(s[4], box))
                }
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

    /**
     * Splits a reply of plain ways and relations into its [count] sections (each ends with a count
     * element that must match what came before it) and builds the tile out of them.
     */
    private fun shapes(elements: JSONArray, count: Int, tile: Tile, build: (List<List<JSONObject>>, Bbox) -> ShapeTile): Result {
        val sections = ArrayList<List<JSONObject>>()
        var current = ArrayList<JSONObject>()
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            if (e.optString("type") == "count") {
                val declared = e.optJSONObject("tags")?.optString("total")?.toIntOrNull()
                if (declared != current.size) return Result.Rejected("ответ неполный (${current.size} из $declared)")
                sections += current
                current = ArrayList()
            } else {
                current += e
            }
        }
        if (sections.size != count || current.isNotEmpty()) {
            return Result.Rejected("ответ оборван (частей ${sections.size} из $count)")
        }
        return Result.Ok(build(sections, GeoMath.bbox(tile)))
    }

    /** The points of a way or of a relation's member: lat, lon pairs. */
    private fun geometry(e: JSONObject): DoubleArray {
        val g = e.optJSONArray("geometry") ?: return DoubleArray(0)
        val pts = DoubleArray(g.length() * 2)
        var n = 0
        for (k in 0 until g.length()) {
            val p = g.optJSONObject(k) ?: continue // a point outside the asked area comes as null
            pts[n++] = p.getDouble("lat")
            pts[n++] = p.getDouble("lon")
        }
        return pts.copyOf(n)
    }

    private fun ints(pts: DoubleArray): IntArray = IntArray(pts.size) { e7(pts[it]) }

    /** Lines (yards, rivers) as draw segments inside the tile. */
    private fun segments(ways: List<JSONObject>, box: Bbox): IntArray {
        val out = ArrayList<Int>()
        for (w in ways) {
            for (piece in cut(GeoMath.thin(geometry(w), THIN_M), box)) {
                for (i in 0 until piece.size / 2 - 1) for (k in 0 until 4) out += piece[2 * i + k]
            }
        }
        return out.toIntArray()
    }

    /** One outline cut to the tile, running counter-clockwise ([outer]) or clockwise (a hole), or null. */
    private fun landRing(ring: DoubleArray, box: Bbox, outer: Boolean): IntArray? {
        val cut = Polygons.clip(ring, box) ?: return null
        if (Math.abs(Polygons.area(cut)) < MIN_LAND_M2) return null
        // Thinning needs the closing point to keep the ring's last corner.
        val thin = Polygons.open(GeoMath.thin(cut + doubleArrayOf(cut[0], cut[1]), THIN_M))
        return if (thin.size >= 6) ints(Polygons.oriented(thin, ccw = outer)) else null
    }

    private fun areas(ways: List<JSONObject>, box: Bbox): List<IntArray> = ways.mapNotNull { w ->
        val g = geometry(w)
        if (Polygons.isClosed(g)) landRing(Polygons.open(g), box, outer = true) else null
    }

    private fun relationAreas(relations: List<JSONObject>, box: Bbox): List<IntArray> {
        val out = ArrayList<IntArray>()
        for (r in relations) {
            val members = r.optJSONArray("members") ?: continue
            val outer = ArrayList<DoubleArray>()
            val inner = ArrayList<DoubleArray>()
            for (i in 0 until members.length()) {
                val m = members.optJSONObject(i) ?: continue
                if (m.optString("type") != "way") continue
                (if (m.optString("role") == "inner") inner else outer) += geometry(m)
            }
            Polygons.stitch(outer).mapNotNullTo(out) { landRing(it, box, outer = true) }
            Polygons.stitch(inner).mapNotNullTo(out) { landRing(it, box, outer = false) }
        }
        return out
    }

    /** Building outlines: each belongs to the tile that holds its first point, so none is stored twice. */
    private fun buildings(ways: List<JSONObject>, box: Bbox): Array<IntArray> = ways.mapNotNull { w ->
        val g = geometry(w)
        if (!Polygons.isClosed(g) || !box.contains(g[0], g[1])) return@mapNotNull null
        if (Math.abs(Polygons.area(Polygons.open(g))) < MIN_BUILDING_M2) return@mapNotNull null
        val ring = Polygons.open(GeoMath.thin(g, THIN_M))
        if (ring.size >= 6) ints(Polygons.oriented(ring, ccw = true)) else null
    }.toTypedArray()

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
