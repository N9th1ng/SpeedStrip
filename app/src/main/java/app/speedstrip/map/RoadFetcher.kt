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
 *
 * The roads come first in every way: an optional layer (water, buildings, yards) that fails is set
 * aside for a while, longer each time, so the layers behind it are still fetched, and its failures
 * never send a server to a long rest that would hold back the roads of the next tile.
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

    /** Optional layers that failed: how often, and when to try each again (the fetcher thread only). */
    private val needFails = HashMap<Need, Int>()
    private val needRetryAt = HashMap<Need, Long>()

    /** The area to download in advance, in the order to fetch it, and how far it has got. */
    private val areaLock = Any()
    @Volatile private var area: List<Need> = emptyList()
    @Volatile private var areaNext = 0
    @Volatile private var areaTookMs = 0L
    @Volatile private var areaFetched = 0
    private var areaTries = 0

    /** Called once when the area has been gone through (the fetcher thread). */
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
        synchronized(areaLock) {
            area = order.flatMap { layer -> tiles.map { Need(layer, it) } }
            areaNext = 0
            areaTookMs = 0L
            areaFetched = 0
            areaTries = 0
        }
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
        val up = SystemClock.elapsedRealtime()
        // The first missing layer that is not set aside after a failure.
        val target = list.firstOrNull { cache.inMemory(it) == null && (needRetryAt[it] ?: 0L) <= up }
        if (target != null) return download(target, keepInMemory = true, MIN_GAP_MS)
        val old = list.firstOrNull { now - (cache.inMemory(it)?.fetchedAtMs ?: now) > MAX_AGE_MS }
        if (old != null && up >= refreshAfter) {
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
        val list: List<Need>
        var next: Int
        synchronized(areaLock) {
            list = area
            next = areaNext
            while (next < list.size && cache.onDisk(list[next])) next++
            if (next != areaNext) areaTries = 0
            areaNext = next
        }
        if (next >= list.size) {
            if (list.isNotEmpty()) {
                val finished = synchronized(areaLock) {
                    if (area === list) {
                        area = emptyList()
                        areaNext = 0
                        true
                    } else false
                }
                if (finished) onAreaDone?.invoke()
            }
            return false
        }
        val need = list[next]
        val t0 = SystemClock.elapsedRealtime()
        if (!download(need, keepInMemory = false, AREA_GAP_MS)) return false
        synchronized(areaLock) {
            if (area !== list) return true // another area was asked for meanwhile
            if (cache.onDisk(need)) {
                areaTookMs += SystemClock.elapsedRealtime() - t0
                areaFetched++
            } else if (++areaTries >= AREA_TRIES) {
                // Not to be had (or not to be saved) now: leave it for the map to fetch when it gets there.
                areaNext = next + 1
                areaTries = 0
            }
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
                    failed(need, server, busy = true)
                    lastError = "$host: HTTP $code"
                    return true
                }
                var tooBig = false
                val text = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BYTES) {
                            tooBig = true
                            break
                        }
                    }
                    out.toString("UTF-8")
                }
                if (tooBig) {
                    // Asking another server would bring the same megabytes: set the layer aside for long.
                    setAside(need, TOO_BIG_REST_MS)
                    lastError = "$host: ответ больше ${MAX_BYTES / (1024 * 1024)} МБ"
                    return true
                }
                when (val r = Overpass.parse(need.layer, text, tile, System.currentTimeMillis())) {
                    is Overpass.Result.Ok -> {
                        cache.put(r.data, keepInMemory)
                        failures[server] = 0
                        needFails.remove(need)
                        needRetryAt.remove(need)
                        downloaded++
                        lastError = null
                        if (keepInMemory) onTile(need)
                    }
                    is Overpass.Result.Rejected -> {
                        failed(need, server, busy = true)
                        lastError = "$host: ${r.why}"
                    }
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: IOException) {
            failed(need, server, busy = false)
            // The cause says why a TLS handshake failed (e.g. an unknown certificate authority).
            val why = (e.cause?.message ?: e.message).orEmpty().take(70)
            lastError = "$host: нет связи (${e.javaClass.simpleName}${if (why.isBlank()) "" else ": $why"})"
        }
        return true
    }

    /**
     * A request for [need] failed at [server]. [busy]: the server answered but would not serve;
     * else a network error. For the roads the server rests, longer each time, as it always did.
     * For an optional layer the server rests only briefly and the layer itself is set aside.
     */
    private fun failed(need: Need, server: Int, busy: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (need.layer == Layer.ROADS) {
            val ms = if (busy) {
                failures[server] = (failures[server] + 1).coerceAtMost(5)
                (BUSY_REST_MS shl (failures[server] - 1)).coerceAtMost(MAX_REST_MS)
            } else {
                NETWORK_REST_MS
            }
            restUntil[server] = now + ms
            return
        }
        restUntil[server] = now + (if (busy) BUSY_REST_MS else NETWORK_REST_MS)
        val n = ((needFails[need] ?: 0) + 1).coerceAtMost(9)
        needFails[need] = n
        // Every server gets a try before the layer is set aside: 30 s, 1 min, 2 min ... half an hour.
        if (n >= Overpass.SERVERS.size) setAside(need, (LAYER_REST_MS shl (n - Overpass.SERVERS.size)).coerceAtMost(MAX_LAYER_REST_MS))
    }

    private fun setAside(need: Need, ms: Long) {
        needRetryAt[need] = SystemClock.elapsedRealtime() + ms
        if (needRetryAt.size > 500) needRetryAt.entries.removeAll { it.value <= SystemClock.elapsedRealtime() }
    }

    companion object {
        private const val TAG = "SpeedStrip"
        const val MAX_AGE_MS = 30L * 24 * 3600 * 1000
        private const val IDLE_WAIT_MS = 3_000L
        private const val MIN_GAP_MS = 1_000L
        private const val AREA_GAP_MS = 2_000L
        private const val AREA_TRIES = 4
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_BYTES = 8 * 1024 * 1024
        private const val BUSY_REST_MS = 20_000L
        private const val MAX_REST_MS = 300_000L
        private const val NETWORK_REST_MS = 12_000L
        private const val REFRESH_RETRY_MS = 3_600_000L
        private const val LAYER_REST_MS = 30_000L
        private const val MAX_LAYER_REST_MS = 1_800_000L
        private const val TOO_BIG_REST_MS = 6 * 3_600_000L
    }
}
