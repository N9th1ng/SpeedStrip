package app.speedstrip.map

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.speedstrip.LiveState
import app.speedstrip.Prefs
import app.speedstrip.SourceMode
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * The data side of the mini-map: position fixes ([LocationFeed]) drive the pose ([tracker]), the
 * list of road tiles to have loaded ([RoadFetcher], [RoadCache]) and, once per fix, the choice of
 * the road segments near the car, handed to [onRoads] on the main thread.
 * Call [start], [stop] and [refreshFeed] on the main thread.
 */
class MapEngine(context: Context, private val prefs: Prefs) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val cache = RoadCache(dir(appContext))
    private val fetcher = RoadFetcher(cache, "SpeedStrip/${versionName(appContext)}") {
        reselect()
        LiveState.changed()
    }
    private var selector: ExecutorService? = null
    private val selecting = AtomicBoolean(false)
    private var feed: LocationFeed? = null

    val tracker = PoseTracker()

    /** The latest selection, for a window attached later. */
    @Volatile var roads: RoadSelect.Roads? = null
        private set
    var onRoads: ((RoadSelect.Roads) -> Unit)? = null

    @Volatile private var lastFix: MapFix? = null
    @Volatile private var wanted: List<Tile> = emptyList()

    fun start() {
        selector = Executors.newSingleThreadExecutor { r -> Thread(r, "roads-select").apply { isDaemon = true } }
        fetcher.start()
        refreshFeed()
        current = this
    }

    fun stop() {
        if (current === this) current = null
        feed?.stop()
        feed = null
        fetcher.stop()
        selector?.shutdownNow()
        selector = null
        onRoads = null
    }

    /** (Re)starts the position feed: the source mode may have changed, or the GPS permission arrived. */
    fun refreshFeed() {
        val simulated = prefs.sourceMode == SourceMode.SIMULATION
        val f = feed
        if (f != null && f.simulated == simulated && f.started) return
        f?.stop()
        feed = LocationFeed(appContext, prefs, simulated) { onFix(it) }.also { it.start() }
    }

    private fun onFix(fix: MapFix) {
        tracker.onFix(fix, LiveState.gear.isReverse(SystemClock.elapsedRealtime()))
        val first = lastFix == null
        lastFix = fix
        val need = maxOf(NEED_RADIUS_M, MapGeometry.selectRadiusM(prefs.mapRangeM) + 300.0)
        wanted = GeoMath.tilesAround(fix.lat, fix.lon, need)
        fetcher.want(wanted.map { Need(Layer.ROADS, it) })
        reselect()
        if (first) LiveState.changed()
    }

    /** Picks the segments around the last fix, off the main thread. A request made while one runs is dropped: the next fix (a second later) selects again. */
    private fun reselect() {
        if (!selecting.compareAndSet(false, true)) return
        val exec = selector
        if (exec == null) {
            selecting.set(false)
            return
        }
        runCatching {
            exec.execute {
                try {
                    val fix = lastFix ?: return@execute
                    val tiles = wanted.mapNotNull { cache.roads(it) }
                    val picked = RoadSelect.near(tiles, fix.lat, fix.lon, MapGeometry.selectRadiusM(prefs.mapRangeM))
                    roads = picked
                    main.post { onRoads?.invoke(picked) }
                } finally {
                    selecting.set(false)
                }
            }
        }.onFailure { selecting.set(false) }
    }

    private fun fixAgeMs(nowMs: Long): Long? = lastFix?.let { nowMs - it.atNanos / 1_000_000L }

    /** The map has something true to show: a recent fix and the roads of the tile under the car. */
    fun ready(nowMs: Long): Boolean {
        val fix = lastFix ?: return false
        val age = fixAgeMs(nowMs) ?: return false
        return age <= FIX_FRESH_MS && cache.roads(GeoMath.tileOf(fix.lat, fix.lon)) != null
    }

    /** One line for the settings screen. */
    fun status(nowMs: Long): String {
        val f = feed
        val position = when {
            f == null || !f.started -> "нет доступа к GPS"
            lastFix == null -> "жду первые координаты GPS"
            else -> {
                val age = (fixAgeMs(nowMs) ?: 0L) / 1000f
                (if (f.simulated) "симуляция" else "GPS") + ", координатам ${(age * 10).roundToInt() / 10f} с"
            }
        }
        val loaded = wanted.count { cache.roads(it) != null }
        val tiles = "участков дорог $loaded из ${wanted.size}" +
            (roads?.let { ", на карте ${it.segments} отрезков" } ?: "") +
            (if (fetcher.downloaded > 0) ", скачано ${fetcher.downloaded}" else "")
        return listOfNotNull(position, tiles, fetcher.lastError?.let { "сеть: $it" }).joinToString("; ")
    }

    private fun dropMemory() {
        cache.clear()
        roads = null
    }

    companion object {
        private const val NEED_RADIUS_M = 1_500.0
        private const val FIX_FRESH_MS = 5_000L

        /** The running engine, so the settings screen can clear its memory along with the files. */
        @Volatile private var current: MapEngine? = null

        private fun dir(context: Context) = File(context.filesDir, "roads")

        private fun versionName(context: Context): String = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"

        /** Tiles and megabytes on disk (blocking). */
        fun cacheUse(context: Context): Pair<Int, Long> = RoadCache(dir(context.applicationContext)).diskUse()

        /** Deletes every saved road tile (blocking). */
        fun clearCache(context: Context) {
            current?.dropMemory() ?: RoadCache(dir(context.applicationContext)).clear()
        }
    }
}
