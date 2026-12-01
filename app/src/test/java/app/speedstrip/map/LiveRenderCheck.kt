package app.speedstrip.map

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
 * Manual end-to-end check on the PC, skipped in normal test runs: with SPEEDSTRIP_LIVE=1 it asks the real
 * servers for the tiles around a point, parses them and writes minimap-check.html (into SPEEDSTRIP_OUT)
 * drawn with the same maths as MiniMapView.
 */
class LiveRenderCheck {
    @Test fun fetchParseSelectDraw() {
        assumeTrue(System.getenv("SPEEDSTRIP_LIVE") == "1")
        val lat = 55.7539
        val lon = 37.6208
        val heading = 35.0
        val tiles = GeoMath.tilesAround(lat, lon, 1500.0)
        println("tiles wanted: $tiles")
        val loaded = ArrayList<RoadTile>()
        for (tile in tiles) {
            for (server in Overpass.SERVERS) {
                val t0 = System.currentTimeMillis()
                val text = runCatching { post(server, Overpass.query(Layer.ROADS, GeoMath.bbox(tile))) }.getOrElse { "ERR ${it.message}" }
                val r = Overpass.parse(Layer.ROADS, text, tile, System.currentTimeMillis())
                val ms = System.currentTimeMillis() - t0
                if (r is Overpass.Result.Ok) {
                    val roads = r.data as RoadTile
                    val bytes = TileCodec.encode(roads)
                    println("$tile from ${URL(server).host}: ${text.length} chars, ${roads.ways.size} ways, ${roads.segments} segments, ${roads.names.size} names, cache file ${bytes.size} bytes, $ms ms")
                    check((TileCodec.decode(bytes) as RoadTile).segments == roads.segments)
                    loaded += roads
                    break
                }
                println("$tile from ${URL(server).host}: rejected (${(r as Overpass.Result.Rejected).why}), $ms ms")
            }
            Thread.sleep(1000)
        }
        val side = 360
        val svg = StringBuilder("<html><body style='margin:0;background:#222'>")
        for (range in listOf(300f, 660f)) {
            val roads = RoadSelect.near(loaded, lat, lon, MapGeometry.selectRadiusM(300))
            println("selected ${roads.segments} segments for range $range")
            svg.append("<svg width='$side' height='$side' style='margin:8px'>")
            svg.append("<defs><radialGradient id='f$range'><stop offset='0.7' stop-color='white'/><stop offset='1' stop-color='black'/></radialGradient>")
            svg.append("<mask id='m$range'><rect width='$side' height='$side' fill='url(#f$range)'/></mask></defs>")
            svg.append("<rect width='$side' height='$side' fill='#103070'/><g mask='url(#m$range)' stroke-linecap='round'>")
            val scale = side / 2.0 / range
            val rad = Math.toRadians(-heading)
            // The same chain as MiniMapView: metres -> pixels (north up) -> course up -> centre.
            fun px(x: Float, y: Float): String {
                val sx = x * scale
                val sy = -y * scale
                val rx = sx * cos(rad) - sy * sin(rad) + side / 2.0
                val ry = sx * sin(rad) + sy * cos(rad) + side / 2.0
                return String.format(Locale.US, "%.1f %.1f", rx, ry)
            }
            val widths = floatArrayOf(side * 0.009f, side * 0.015f, side * 0.024f)
            val colors = arrayOf("#AEBCD2", "#DCE4F0", "#FFFFFF")
            for (c in 0 until RoadTile.CLASSES) {
                val a = roads.classes[c]
                val d = StringBuilder()
                var i = 0
                while (i + 3 < a.size) {
                    d.append('M').append(px(a[i], a[i + 1])).append('L').append(px(a[i + 2], a[i + 3]))
                    i += 4
                }
                svg.append("<path d='$d' fill='none' stroke='${colors[c]}' stroke-width='${widths[c]}'/>")
            }
            val s = side * 0.05
            val cx = side / 2.0
            svg.append(
                String.format(
                    Locale.US, "<polygon points='%.1f,%.1f %.1f,%.1f %.1f,%.1f %.1f,%.1f' fill='#FFC107' stroke='#1B1B1B' stroke-width='2'/>",
                    cx, cx - s, cx + 0.72 * s, cx + 0.9 * s, cx, cx + 0.45 * s, cx - 0.72 * s, cx + 0.9 * s,
                ),
            )
            svg.append("</g></svg>")
        }
        svg.append("</body></html>")
        val out = File(System.getenv("SPEEDSTRIP_OUT") ?: ".", "minimap-check.html")
        out.writeText(svg.toString())
        println("wrote ${out.absolutePath}")
    }

    private fun post(server: String, query: String): String {
        val conn = URL(server).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 45_000
        conn.setRequestProperty("User-Agent", "SpeedStrip/0.7")
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
        val code = conn.responseCode
        if (code != 200) return "HTTP $code"
        return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
