package app.speedstrip.map

import app.speedstrip.navi.Side
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Manual end-to-end check on the PC, skipped in normal test runs: with SPEEDSTRIP_LIVE=1 it asks the
 * real servers for every layer of the tiles around a point in Moscow (replies are kept in
 * SPEEDSTRIP_OUT/live-cache between runs), snaps a car to a street, builds the highlight for a
 * made-up Navigator hint and writes minimap-check.html: the map drawn with the same maths as
 * MiniMapView (flat, with the fills, tilted, round and north-up) for a person to look at.
 */
class LiveRenderCheck {
    private val out = File(System.getenv("SPEEDSTRIP_OUT") ?: ".")
    private val side = 360f

    @Test fun fetchParseSelectDraw() {
        assumeTrue(System.getenv("SPEEDSTRIP_LIVE") == "1")
        val tiles = GeoMath.tilesAround(55.7575, 37.6360, 1700.0)
        println("tiles wanted: $tiles")
        val roads = tiles.mapNotNull { load(Layer.ROADS, it) as RoadTile? }
        val land = tiles.mapNotNull { load(Layer.LAND, it) as ShapeTile? }
        val buildings = tiles.mapNotNull { load(Layer.BUILDINGS, it) as ShapeTile? }
        val yards = tiles.mapNotNull { load(Layer.YARDS, it) as ShapeTile? }

        // A car 30 m up «улица Маросейка», driving along it.
        val street = "улица Маросейка"
        val (tile, way) = roads.firstNotNullOf { t -> t.ways.firstOrNull { t.nameOf(it) == street }?.let { t to it } }
        println("start: way ${way.id} of $street in ${tile.tile}, one-way ${way.oneWay}")
        val net = RoadNet(roads)
        val h0 = net.from(way.pts[0], way.pts[1]).first { net.way(it).id == way.id }
        val bearing = net.bearing(h0)
        val part = (30f / net.lengthM(h0)).coerceAtMost(0.9f)
        val lat = (way.pts[0] + (net.toLat(h0) - way.pts[0]) * part) / GeoMath.E7
        val lon = (way.pts[1] + (net.toLon(h0) - way.pts[1]) * part) / GeoMath.E7
        val fix = MapFix(lat, lon, bearing, 10f, 0L)
        val match = RoadMatcher().update(net, fix, false)
        println("match: $match")
        val preview = RoutePreview()
        val shape = preview.update(net, match, RouteHint(140f, "Б. Спасоглинищевский пер.", false, Side.RIGHT), 900f)
        println("route: ${shape?.outcome}, ${preview.note}")

        fun scene(radius: Float, withYards: Boolean, withRoute: Boolean) = Scene(
            lat, lon,
            RoadSelect.near(roads, lat, lon, radius),
            yards = if (withYards) RoadSelect.segments(yards.map { it.lines }, lat, lon, minOf(radius, 650f)) else Scene.EMPTY,
            chevrons = RoadSelect.segments(roads.map { it.chevrons }, lat, lon, minOf(radius, 650f)),
            route = if (withRoute && shape != null) RoadSelect.polyline(shape.line, lat, lon) else Scene.EMPTY,
            onto = if (withRoute && shape != null) shape.onto.flatMap { RoadSelect.polyline(it, lat, lon).asList() }.toFloatArray() else Scene.EMPTY,
            marker = if (withRoute) shape?.marker?.let { RoadSelect.point(it[0], it[1], lat, lon) } else null,
            street = match?.name,
        )

        class Fills(val green: List<FloatArray>, val water: List<FloatArray>, val rivers: FloatArray, val buildings: List<FloatArray>)

        fun fills(radius: Float, withBuildings: Boolean) = Fills(
            RoadSelect.rings(land.flatMap { it.rings[ShapeTile.GREEN].asList() }, lat, lon, radius),
            RoadSelect.rings(land.flatMap { it.rings[ShapeTile.WATER].asList() }, lat, lon, radius),
            RoadSelect.segments(land.map { it.lines }, lat, lon, radius),
            if (withBuildings) RoadSelect.rings(buildings.flatMap { it.rings[0].asList() }, lat, lon, radius) else emptyList(),
        )

        val html = StringBuilder("<html><body style='margin:0;background:#050b1a;font-family:Segoe UI;color:#cdd7ea'><div style='display:flex;flex-wrap:wrap'>")
        fun panel(caption: String, look: MapLook, speedKmh: Float, withBuildings: Boolean, withYards: Boolean, withRoute: Boolean, empty: Boolean = false) {
            val radius = MapGeometry.selectRadiusM(look.rangeM, look.autoZoom, if (look.tilted) look.tiltDeg else 0)
            val s = scene(radius, withYards, withRoute)
            val f = if (empty) Fills(emptyList(), emptyList(), Scene.EMPTY, emptyList()) else fills(radius, withBuildings)
            println("$caption: ${s.segments} road segments, ${s.yards.size / 4} yard, ${f.buildings.size} buildings, ${f.green.size} green, ${f.water.size} water")
            html.append("<div style='margin:14px'>")
                .append(draw(s, f.green, f.water, f.rivers, f.buildings, look, bearing, speedKmh))
                .append("<div style='width:${side}px;font-size:15px;padding-top:6px'>$caption</div></div>")
        }
        panel("1. Как в 0.7.1 + название улицы и стрелки односторонних", MapLook(), 30f, false, false, false, empty = true)
        panel("2. Вода и парки, подсветка до манёвра", MapLook(), 30f, false, false, true)
        panel("3. + здания и дворовые проезды", MapLook(), 30f, true, true, true)
        panel("4. Наклон 50°", MapLook(tiltDeg = 50), 30f, true, true, true)
        panel("5. Наклон 30°, без зданий", MapLook(tiltDeg = 30), 30f, false, false, true)
        panel("6. Круг, север вверху, янтарные дороги, голубой маршрут", MapLook(circle = true, northUp = true, roadColor = 5, routeColor = 1), 30f, true, false, true)
        panel("7. 110 км/ч (авто-отдаление), линии 150 %", MapLook(thickness = 1.5f), 110f, false, false, true)
        panel("8. Наклон 60°, круг, 80 км/ч", MapLook(tiltDeg = 60, circle = true), 80f, true, false, true)
        html.append("</div></body></html>")
        File(out, "minimap-check.html").writeText(html.toString())
        println("wrote ${File(out, "minimap-check.html").absolutePath}")
    }

    /** One layer of one tile: from the saved reply, else from the servers. */
    private fun load(layer: Layer, tile: Tile): TileData? {
        val cache = File(out, "live-cache/${layer.ext}_${tile.x}_${tile.y}.json")
        if (cache.isFile) {
            val r = Overpass.parse(layer, cache.readText(), tile, 0L)
            if (r is Overpass.Result.Ok) return r.data
        }
        for (attempt in 1..3) {
            for (server in Overpass.SERVERS.take(1)) {
                val t0 = System.currentTimeMillis()
                val text = runCatching { post(server, Overpass.query(layer, GeoMath.bbox(tile))) }.getOrElse { "ERR ${it.message}" }
                val r = Overpass.parse(layer, text, tile, System.currentTimeMillis())
                val ms = System.currentTimeMillis() - t0
                Thread.sleep(1500)
                if (r is Overpass.Result.Ok) {
                    cache.parentFile.mkdirs()
                    cache.writeText(text)
                    val bytes = TileCodec.encode(r.data)
                    check(TileCodec.decode(bytes) != null)
                    val what = when (val d = r.data) {
                        is RoadTile -> "${d.ways.size} ways, ${d.segments} segments, ${d.names.size} names"
                        is ShapeTile -> "${d.rings.sumOf { it.size }} outlines, ${d.lines.size / 4} line segments"
                    }
                    println("$layer $tile from ${URL(server).host}: ${text.length} chars, $what, cache file ${bytes.size} bytes, $ms ms")
                    return r.data
                }
                println("$layer $tile from ${URL(server).host}: rejected (${(r as Overpass.Result.Rejected).why}), $ms ms")
                Thread.sleep(8000)
            }
        }
        return null
    }

    /** The frame as MiniMapView.onDraw makes it, written as SVG. */
    private fun draw(
        s: Scene, green: List<FloatArray>, water: List<FloatArray>, rivers: FloatArray, buildings: List<FloatArray>,
        look: MapLook, heading: Float, speedKmh: Float,
    ): String {
        val tilted = look.tilted
        val half = side / 2f
        val rangeM = MapGeometry.rangeM(look.rangeM, speedKmh, look.autoZoom, tilted)
        val scale = half / rangeM
        val carX = side / 2f
        val carY = if (tilted) side * Tilt.CAR_Y else side / 2f
        val rad = Math.toRadians((if (look.northUp) 0f else -heading).toDouble())
        // metres -> pixels (north up) -> course up -> the car's place: the chain of MiniMapView.
        fun flat(x: Float, y: Float): FloatArray {
            val sx = x * scale
            val sy = -y * scale
            return floatArrayOf((sx * cos(rad) - sy * sin(rad)).toFloat() + carX, (sx * sin(rad) + sy * cos(rad)).toFloat() + carY)
        }
        var left = 0f
        var top = 0f
        var right = 0f
        var bottom = 0f
        var hom: DoubleArray? = null
        var horizon = 0f
        if (tilted) {
            val ahead = MapGeometry.tiltAheadM(rangeM, look.tiltDeg) * scale
            val behind = MapGeometry.TILT_BEHIND * rangeM * scale
            val groundW = MapGeometry.TILT_WIDTH * rangeM * scale
            left = carX - groundW / 2f
            right = carX + groundW / 2f
            top = carY - ahead
            bottom = carY + behind
            val corners = Tilt.corners(side, carX, carY, groundW, ahead, behind, look.tiltDeg)
            hom = homography(floatArrayOf(left, top, right, top, right, bottom, left, bottom), corners)
            horizon = corners[1]
        }
        fun screen(p: FloatArray): String {
            val m = hom ?: return String.format(Locale.US, "%.1f %.1f", p[0], p[1])
            val w = m[6] * p[0] + m[7] * p[1] + 1.0
            return String.format(Locale.US, "%.1f %.1f", (m[0] * p[0] + m[1] * p[1] + m[2]) / w, (m[3] * p[0] + m[4] * p[1] + m[5]) / w)
        }
        fun hex(color: Int) = String.format("#%06X", color and 0xFFFFFF)
        fun lines(src: FloatArray, color: Int, width: Float): String {
            if (src.isEmpty()) return ""
            var buf = FloatArray(src.size)
            var n = src.size
            for (i in 0 until src.size / 2) {
                val p = flat(src[2 * i], src[2 * i + 1])
                buf[2 * i] = p[0]
                buf[2 * i + 1] = p[1]
            }
            if (tilted) {
                val cut = FloatArray(src.size)
                n = SegClip.into(buf, src.size, left, top, right, bottom, cut)
                buf = cut
            }
            val d = StringBuilder()
            var i = 0
            while (i + 3 < n) {
                // Under a tilt the line is as wide as the ground makes it there; SVG has one width per path, close enough.
                d.append('M').append(screen(floatArrayOf(buf[i], buf[i + 1]))).append('L').append(screen(floatArrayOf(buf[i + 2], buf[i + 3])))
                i += 4
            }
            return "<path d='$d' fill='none' stroke='${hex(color)}' stroke-width='$width' stroke-linecap='round'/>"
        }
        fun area(rings: List<FloatArray>, color: Int): String {
            val d = StringBuilder()
            for (r in rings) {
                var pts = DoubleArray(r.size)
                for (i in 0 until r.size / 2) {
                    val p = flat(r[2 * i], r[2 * i + 1])
                    pts[2 * i] = p[1].toDouble() // Polygons.clip takes (lat, lon) = (y, x)
                    pts[2 * i + 1] = p[0].toDouble()
                }
                if (tilted) pts = Polygons.clip(pts, Bbox(top.toDouble(), left.toDouble(), bottom.toDouble(), right.toDouble())) ?: continue
                for (i in 0 until pts.size / 2) {
                    d.append(if (i == 0) 'M' else 'L').append(screen(floatArrayOf(pts[2 * i + 1].toFloat(), pts[2 * i].toFloat())))
                }
                d.append('Z')
            }
            val alpha = (color ushr 24) / 255f
            return "<path d='$d' fill='${hex(color)}' fill-opacity='$alpha' fill-rule='nonzero'/>"
        }
        val id = "p" + System.nanoTime()
        val k = look.thickness
        val colors = MapPalette.roads(look.roadColor)
        val route = MapPalette.route(look.routeColor)
        val svg = StringBuilder("<svg width='$side' height='$side' style='background:radial-gradient(circle at 50% 40%,#0d2452,#07122b 75%);border-radius:10px'>")
        val stops = if (look.circle) "<stop offset='0.975' stop-color='white'/><stop offset='0.99' stop-color='black'/>"
        else "<stop offset='0.7' stop-color='white'/><stop offset='1' stop-color='black'/>"
        svg.append("<defs><radialGradient id='g$id'>$stops</radialGradient>")
        svg.append("<linearGradient id='h$id' gradientUnits='userSpaceOnUse' x1='0' y1='$horizon' x2='0' y2='${horizon + side * 0.14f}'><stop offset='0' stop-color='black'/><stop offset='1' stop-color='white'/></linearGradient>")
        svg.append("<mask id='m$id'><rect width='$side' height='$side' fill='url(#g$id)'/></mask>")
        svg.append("<mask id='z$id'><rect width='$side' height='$side' fill='${if (tilted) "url(#h$id)" else "white"}'/></mask></defs>")
        svg.append("<g opacity='${look.brightness}'><g mask='url(#m$id)'><g mask='url(#z$id)'>")
        svg.append(area(green, LandBaker.GREEN)).append(area(water, LandBaker.WATER))
        svg.append(lines(rivers, LandBaker.WATER, 7f * scale)).append(area(buildings, LandBaker.BUILDING))
        svg.append(lines(s.yards, MapPalette.dim(colors[0], 0.72f), side * 0.005f * k))
        val widths = floatArrayOf(side * 0.009f * k, side * 0.015f * k, side * 0.024f * k)
        for (c in 0 until RoadTile.CLASSES) svg.append(lines(s.classes[c], colors[c], widths[c]))
        if (rangeM <= 450f) svg.append(lines(s.chevrons, 0xFF3D4A66.toInt(), side * 0.0045f * k))
        svg.append(lines(s.onto, MapPalette.dim(route, 0.8f), widths[2] * 1.15f))
        svg.append(lines(s.route, route, widths[2] * 1.15f))
        s.marker?.let { m ->
            val p = flat(m[0], m[1])
            if (!tilted || p[0] in left..right && p[1] in top..bottom) {
                val (x, y) = screen(p).split(' ')
                svg.append("<circle cx='$x' cy='$y' r='${side * 0.028f}' fill='${hex(route)}' stroke='white' stroke-width='${side * 0.007f}'/>")
            }
        }
        svg.append("</g></g>")
        if (look.circle) svg.append("<circle cx='$half' cy='$half' r='${half - side * 0.008f}' fill='none' stroke='#9FB0CC' stroke-opacity='0.7' stroke-width='${side * 0.008f}'/>")
        val a = side * 0.05f
        svg.append(
            String.format(
                Locale.US, "<path transform='translate(%.1f %.1f) rotate(%.1f)' d='M0 %.1fL%.1f %.1fL0 %.1fL%.1f %.1fZ' fill='#FFC107' stroke='#1B1B1B' stroke-width='2' stroke-linejoin='round'/>",
                carX, carY, if (look.northUp) heading else 0f, -a, 0.72f * a, 0.9f * a, 0.45f * a, -0.72f * a, 0.9f * a,
            ),
        )
        s.street?.let {
            svg.append("<text x='$half' y='${side - side * (if (look.circle) 0.13f else 0.05f)}' text-anchor='middle' font-size='${side * 0.062f}' fill='white' style='text-shadow:0 0 5px #000,0 0 3px #000'>$it</text>")
        }
        svg.append("</g></svg>")
        return svg.toString()
    }

    /** The projective map taking four points to four points (what Matrix.setPolyToPoly computes): x' = (ax + by + c) / (gx + hy + 1)... */
    private fun homography(src: FloatArray, dst: FloatArray): DoubleArray {
        val m = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = src[2 * i].toDouble()
            val y = src[2 * i + 1].toDouble()
            val u = dst[2 * i].toDouble()
            val v = dst[2 * i + 1].toDouble()
            m[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            m[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (c in 0 until 8) {
            val pivot = (c until 8).maxByOrNull { Math.abs(m[it][c]) }!!
            val t = m[c]; m[c] = m[pivot]; m[pivot] = t
            for (r in 0 until 8) {
                if (r == c) continue
                val f = m[r][c] / m[c][c]
                for (k in c until 9) m[r][k] -= f * m[c][k]
            }
        }
        return DoubleArray(8) { m[it][8] / m[it][it] }
    }

    private fun post(server: String, query: String): String {
        val conn = URL(server).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 45_000
        conn.setRequestProperty("User-Agent", "SpeedStrip/0.8")
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
        val code = conn.responseCode
        if (code != 200) return "HTTP $code"
        return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
