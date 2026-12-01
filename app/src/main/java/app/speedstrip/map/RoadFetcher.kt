package app.speedstrip.map

import android.os.SystemClock
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Brings the wanted tile layers into [cache]: from disk when they are there, else from an Overpass
 * server ([Overpass.SERVERS]). One background thread, one request at a time, at least a second apart.
 * The public servers are often busy (HTTP 429/502/504, or an answer cut short): a server that failed
 * rests for a while, longer each time, and the next one is tried. Layers older than [MAX_AGE_MS] are
 * fetched again once nothing is missing. When nothing is wanted it works through the area asked for
 * in advance ([setArea]), to disk only. Only the tile's corner coordinates go to the server.
 */
class RoadFetcher(
    private val cache: RoadCache,
    private val userAgent: String,
    /** A wanted layer became available (any thread). */
    private val onTile: (Need) -> Unit,
) {
    private val lock = Object()
    @Volatile private var wanted: List<Need> = emptyList()
    @Volatile private var running = false
    private var thread: Thread? = null

    private val restUntil = LongArray(Overpass.SERVERS.size)
    private val failures = IntArray(Overpass.SERVERS.size)
    private var lastRequestAt = 0L
    /** A refresh of an old tile failed: do not retry it before this time. */
    private var refreshAfter = 0L

    /** The area to download in advance, in the order to fetch it, and how far it has got. */
    @Volatile private var area: List<Need> = emptyList()
    @Volatile private var areaNext = 0
    @Volatile private var areaTookMs = 0L
    @Volatile private var areaFetched = 0

    /** Called once when the last layer of the area is on disk (the fetcher thread). */
    var onAreaDone: (() -> Unit)? = null

    val areaTotal: Int get() = area.size
    val areaDone: Int get() = areaNext.coerceAtMost(area.size)

    /** Seconds the rest of the area takes at the pace so far; null before the first download. */
    val areaEtaS: Int?
        get() {
            val n = areaFetched
            return if (n == 0) null else ((areaTotal - areaDone) * (areaTookMs / n) / 1000L).toInt()
        }

    /** Layers of the wanted set not loaded yet. */
    @Volatile var missing = 0
        private set
    @Volatile var downloaded = 0
        private set
    @Volatile var lastError: String? = null
        private set

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "roads").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    /** The layers the map needs now, most important first. */
    fun want(needs: List<Need>) {
        if (needs == wanted) return
        wanted = needs
        synchronized(lock) { lock.notifyAll() }
    }

    /**
     * Downloads [layers] of [tiles] in advance: the roads of every tile first, then the other
     * layers. An empty list stops it. What is on disk already is skipped.
     */
    fun setArea(tiles: List<Tile>, layers: List<Layer>) {
        val order = layers.sortedBy { if (it == Layer.ROADS) -1 else it.id }
        areaNext = 0
        areaTookMs = 0L
        areaFetched = 0
        area = order.flatMap { layer -> tiles.map { Need(layer, it) } }
        synchronized(lock) { lock.notifyAll() }
    }

    private fun loop() {
        runCatching { cache.prune() }
        while (running) {
            try {
                if (!step()) synchronized(lock) { lock.wait(IDLE_WAIT_MS) }
            } catch (e: InterruptedException) {
                return
            } catch (e: Exception) {
                Log.w(TAG, "roads: ${e.message}")
                lastError = "${e.javaClass.simpleName}: ${e.message}"
                try {
                    Thread.sleep(IDLE_WAIT_MS)
                } catch (stop: InterruptedException) {
                    return
                }
            }
        }
    }

    /** Does one piece of work; false when there is nothing to do right now. */
    private fun step(): Boolean {
        val list = wanted
        var notLoaded = 0
        for (need in list) {
            if (cache.inMemory(need) != null) continue
            if (cache.load(need) != null) onTile(need) else notLoaded++
        }
        missing = notLoaded
        val now = System.currentTimeMillis()
        val target = list.firstOrNull { cache.inMemory(it) == null }
        if (target != null) return download(target, keepInMemory = true, MIN_GAP_MS)
        val old = list.firstOrNull { now - (cache.inMemory(it)?.fetchedAtMs ?: now) > MAX_AGE_MS }
        if (old != null && SystemClock.elapsedRealtime() >= refreshAfter) {
            if (!download(old, keepInMemory = true, MIN_GAP_MS)) return false
            if (now - (cache.inMemory(old)?.fetchedAtMs ?: now) > MAX_AGE_MS) {
                refreshAfter = SystemClock.elapsedRealtime() + REFRESH_RETRY_MS // still the old one
            }
            return true
        }
        return areaStep()
    }

    /** One step of the area download; false when there is none or every server rests. */
    private fun areaStep(): Boolean {
        val list = area
        var next = areaNext
        while (next < list.size && cache.onDisk(list[next])) next++
        areaNext = next
        if (next >= list.size) {
            if (list.isNotEmpty()) {
                area = emptyList()
                areaNext = 0
                onAreaDone?.invoke()
            }
            return false
        }
        val t0 = SystemClock.elapsedRealtime()
        if (!download(list[next], keepInMemory = false, AREA_GAP_MS)) return false
        if (cache.onDisk(list[next])) {
            areaTookMs += SystemClock.elapsedRealtime() - t0
            areaFetched++
        }
        return true
    }

    /** One request for [need]. False when every server is resting (the caller waits). */
    private fun download(need: Need, keepInMemory: Boolean, minGapMs: Long): Boolean {
        val tile = need.tile
        val now = SystemClock.elapsedRealtime()
        val server = Overpass.SERVERS.indices.firstOrNull { restUntil[it] <= now } ?: return false
        val gap = minGapMs - (now - lastRequestAt)
        if (gap > 0) Thread.sleep(gap)
        lastRequestAt = SystemClock.elapsedRealtime()
        val host = URL(Overpass.SERVERS[server]).host
        try {
            val conn = URL(Overpass.SERVERS[server]).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.setRequestProperty("User-Agent", userAgent)
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                val body = "data=" + URLEncoder.encode(Overpass.query(need.layer, GeoMath.bbox(tile)), "UTF-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code != 200) {
                    rest(server, busy = true)
                    lastError = "$host: HTTP $code"
                    return true
                }
                val text = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BYTES) throw IOException("ответ больше ${MAX_BYTES / (1024 * 1024)} МБ")
                    }
                    out.toString("UTF-8")
                }
                when (val r = Overpass.parse(need.layer, text, tile, System.currentTimeMillis())) {
                    is Overpass.Result.Ok -> {
                        cache.put(r.data, keepInMemory)
                        failures[server] = 0
                        downloaded++
                        lastError = null
                        if (keepInMemory) onTile(need)
                    }
                    is Overpass.Result.Rejected -> {
                        rest(server, busy = true)
                        lastError = "$host: ${r.why}"
                    }
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: IOException) {
            rest(server, busy = false)
            // The cause says why a TLS handshake failed (e.g. an unknown certificate authority).
            val why = (e.cause?.message ?: e.message).orEmpty().take(70)
            lastError = "$host: нет связи (${e.javaClass.simpleName}${if (why.isBlank()) "" else ": $why"})"
        }
        return true
    }

    /** [busy]: the server answered but would not serve (rest longer each time); else a network error. */
    private fun rest(server: Int, busy: Boolean) {
        val ms = if (busy) {
            failures[server] = (failures[server] + 1).coerceAtMost(5)
            (BUSY_REST_MS shl (failures[server] - 1)).coerceAtMost(MAX_REST_MS)
        } else {
            NETWORK_REST_MS
        }
        restUntil[server] = SystemClock.elapsedRealtime() + ms
    }

    companion object {
        private const val TAG = "SpeedStrip"
        const val MAX_AGE_MS = 30L * 24 * 3600 * 1000
        private const val IDLE_WAIT_MS = 3_000L
        private const val MIN_GAP_MS = 1_000L
        private const val AREA_GAP_MS = 2_000L
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_BYTES = 8 * 1024 * 1024
        private const val BUSY_REST_MS = 20_000L
        private const val MAX_REST_MS = 300_000L
        private const val NETWORK_REST_MS = 12_000L
        private const val REFRESH_RETRY_MS = 3_600_000L
    }
}
