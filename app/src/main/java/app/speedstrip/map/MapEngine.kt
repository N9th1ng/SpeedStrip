package app.speedstrip.map

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.speedstrip.LiveState
import app.speedstrip.Prefs
import app.speedstrip.SourceMode
import app.speedstrip.navi.NaviHint
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The data side of the mini-map: position fixes ([LocationFeed]) drive the pose ([tracker]), the
 * list of tile layers to have loaded ([RoadFetcher], [RoadCache]) and, once per fix on a background
 * thread, everything the window draws: the road segments near the car, the car's place on the road
 * graph ([RoadMatcher]), the highlight up to Navigator's maneuver ([RoutePreview]) and, now and
 * then, the picture of the fills ([LandBaker]). Results reach [onScene] and [onLand] on the main
 * thread. Call [start], [stop], [refresh] and [refreshFeed] on the main thread.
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

    /** The latest results, for a window attached later. */
    @Volatile var scene: Scene? = null
        private set
    @Volatile var land: LandPicture? = null
        private set
    var onScene: ((Scene) -> Unit)? = null
    var onLand: ((LandPicture?) -> Unit)? = null

    /** Pixels per metre of the window at its closest zoom: the scale the fills are baked at. */
    @Volatile var landScale: Float = 0.6f

    /** The map window's look, which decides how far around the car data is needed. */
    @Volatile private var tiltDeg = 0

    @Volatile private var lastFix: MapFix? = null
    @Volatile private var wanted: List<Tile> = emptyList()

    // Navigator's hint as the route needs it, kept up on the main thread with every fix.
    @Volatile private var routeHint: RouteHint? = null
    private var hintKey: String? = null
    private var hintDrivenM = 0f
    private var hintFixAt = 0L

    // Used on the selector thread only.
    private var net: RoadNet? = null
    private val matcher = RoadMatcher()
    private val label = StreetLabel()
    private val preview = RoutePreview()
    private var landStamp: List<Any?> = emptyList()

    /** For the settings screen. */
    @Volatile private var matchNote: String = "—"
    @Volatile private var routeNote: String = "—"

    fun start() {
        selector = Executors.newSingleThreadExecutor { r -> Thread(r, "roads-select").apply { isDaemon = true } }
        fetcher.onAreaDone = {
            main.post {
                areaKey = null
                if (prefs.mapArea.isNotEmpty()) prefs.mapArea = ""
            }
        }
        fetcher.start()
        refreshFeed()
        applyArea()
        current = this
    }

    fun stop() {
        if (current === this) current = null
        feed?.stop()
        feed = null
        fetcher.stop()
        selector?.shutdownNow()
        selector = null
        onScene = null
        onLand = null
    }

    /** (Re)starts the position feed: the source mode may have changed, or the GPS permission arrived. */
    fun refreshFeed() {
        val simulated = prefs.sourceMode == SourceMode.SIMULATION
        val f = feed
        if (f != null && f.simulated == simulated && f.started) return
        f?.stop()
        feed = LocationFeed(appContext, prefs, simulated) { onFix(it) }.also { it.start() }
    }

    /** The settings or the window changed: ask for the layers now wanted and draw again. */
    fun refresh(look: MapLook?) {
        if (look != null) tiltDeg = if (look.tilted) look.tiltDeg else 0
        lastFix?.let { want(it) }
        applyArea()
        reselect()
    }

    private fun selectRadius(): Float = MapGeometry.selectRadiusM(prefs.mapRangeM, prefs.mapAutoZoom, tiltDeg)

    private fun layers(): List<Layer> = listOfNotNull(
        Layer.ROADS,
        Layer.LAND.takeIf { prefs.mapLand },
        Layer.YARDS.takeIf { prefs.mapYards },
        Layer.BUILDINGS.takeIf { prefs.mapBuildings },
    )

    private fun want(fix: MapFix) {
        val need = maxOf(NEED_RADIUS_M, selectRadius() + 300.0)
        val tiles = GeoMath.tilesAround(fix.lat, fix.lon, need)
        wanted = tiles
        // The roads of every tile first: the map is usable with them alone.
        fetcher.want(layers().flatMap { layer -> tiles.map { Need(layer, it) } })
    }

    private fun onFix(fix: MapFix) {
        tracker.onFix(fix, LiveState.gear.isReverse(SystemClock.elapsedRealtime()))
        val first = lastFix == null
        lastFix = fix
        want(fix)
        updateHint(fix)
        reselect()
        if (first) LiveState.changed()
    }

    /**
     * Navigator's hint for the route. Its distance is a rounded number that changes in steps, so
     * the metres driven since the text last changed are taken off it.
     */
    private fun updateHint(fix: MapFix) {
        val now = SystemClock.elapsedRealtime()
        val hint: NaviHint? = if (prefs.naviHints && prefs.mapRoute) {
            LiveState.naviPreview?.takeIf { now < LiveState.naviPreviewUntil } ?: LiveState.naviHint
        } else null
        val fixAt = fix.atNanos / 1_000_000L
        if (hint == null) {
            hintKey = null
            routeHint = null
            hintFixAt = fixAt
            return
        }
        val key = "${hint.distance}|${hint.street}|${hint.alert}"
        if (key != hintKey) {
            hintKey = key
            hintDrivenM = 0f
        } else {
            val dt = ((fixAt - hintFixAt) / 1000f).coerceIn(0f, MAX_HINT_STEP_S)
            hintDrivenM += (LiveState.speedKmh?.let { it / 3.6f } ?: fix.speedMs) * dt
        }
        hintFixAt = fixAt
        val left = NaviDistance.metres(hint.distance)?.let { it - hintDrivenM }
        routeHint = RouteHint(left, hint.street, hint.alert, hint.side)
    }

    /** Builds what the window draws around the last fix, off the main thread. A request made while one runs is dropped: the next fix (a second later) builds again. */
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
                    val picked = select(fix)
                    scene = picked
                    main.post { onScene?.invoke(picked) }
                    bakeLand(fix)
                } catch (e: Exception) {
                    android.util.Log.w("SpeedStrip", "mini-map selection failed", e)
                } finally {
                    selecting.set(false)
                }
            }
        }.onFailure { selecting.set(false) }
    }

    private fun select(fix: MapFix): Scene {
        val radius = selectRadius()
        val tiles = wanted
        val roads = tiles.mapNotNull { cache.roads(it) }
        val lat = fix.lat
        val lon = fix.lon
        val classes = RoadSelect.near(roads, lat, lon, radius)
        val chevrons = if (prefs.mapOneWay) {
            RoadSelect.segments(roads.map { it.chevrons }, lat, lon, minOf(radius, CHEVRON_RADIUS_M))
        } else Scene.EMPTY
        val yards = if (prefs.mapYards) {
            RoadSelect.segments(shapes(tiles, Layer.YARDS).map { it.lines }, lat, lon, minOf(radius, YARD_RADIUS_M))
        } else Scene.EMPTY

        val hint = routeHint
        var street: String? = null
        var route = Scene.EMPTY
        var onto = Scene.EMPTY
        var marker: FloatArray? = null
        // A failure in the new graph code must not take the plain map with it.
        if (prefs.mapStreetName || hint != null) try {
            val graph = net?.takeIf { same(it.tiles, roads) } ?: RoadNet(roads).also { net = it }
            val match = matcher.update(graph, fix, LiveState.gear.isReverse(SystemClock.elapsedRealtime()))
            matchNote = when {
                match == null -> "не на дороге карты"
                match.confident -> match.name ?: "дорога без названия"
                else -> (match.name ?: "дорога без названия") + " (неуверенно)"
            }
            street = if (prefs.mapStreetName) label.update(match?.name) else null
            val shape = preview.update(graph, match, hint, radius)
            routeNote = if (hint == null) "подсказки нет" else {
                val read = listOfNotNull(
                    hint.distanceM?.let { "${it.roundToInt()} м" },
                    hint.street?.let { "«$it»" },
                    if (hint.alert) "камера" else null,
                    "сторона: " + when (hint.side) {
                        app.speedstrip.navi.Side.LEFT -> "влево"
                        app.speedstrip.navi.Side.RIGHT -> "вправо"
                        else -> "не ясна"
                    },
                ).joinToString(", ")
                "$read → ${preview.note}"
            }
            if (shape != null) {
                route = RoadSelect.polyline(shape.line, lat, lon)
                onto = concat(shape.onto.map { RoadSelect.polyline(it, lat, lon) })
                marker = shape.marker?.let { RoadSelect.point(it[0], it[1], lat, lon) }
            }
        } catch (e: Exception) {
            android.util.Log.w("SpeedStrip", "mini-map: road matching failed", e)
            net = null
            matcher.reset()
            preview.reset()
            street = null
            route = Scene.EMPTY
            onto = Scene.EMPTY
            marker = null
            matchNote = "ошибка: ${e.javaClass.simpleName}"
            routeNote = "—"
        } else {
            matchNote = "—"
            routeNote = "выключена"
        }
        return Scene(lat, lon, classes, yards, chevrons, route, onto, marker, street)
    }

    private fun shapes(tiles: List<Tile>, layer: Layer): List<ShapeTile> =
        tiles.mapNotNull { cache.inMemory(layer, it) as? ShapeTile }

    /** Paints the fills again when the car has left the middle of the picture, or the data or the settings changed. */
    private fun bakeLand(fix: MapFix) {
        val wantLand = prefs.mapLand
        val wantBuildings = prefs.mapBuildings
        if (!wantLand && !wantBuildings) {
            if (land != null) {
                land = null
                landStamp = emptyList()
                main.post { onLand?.invoke(null) }
            }
            return
        }
        val tiles = wanted
        val landTiles = if (wantLand) shapes(tiles, Layer.LAND) else emptyList()
        val buildingTiles = if (wantBuildings) shapes(tiles, Layer.BUILDINGS) else emptyList()
        val radius = selectRadius() + LAND_MARGIN_M
        val stamp = listOf<Any?>(landTiles, buildingTiles, radius, landScale)
        val old = land
        if (old != null && same(stamp, landStamp)) {
            val dx = (fix.lon - old.anchorLon) * GeoMath.metersPerDegLon(old.anchorLat)
            val dy = (fix.lat - old.anchorLat) * GeoMath.METERS_PER_DEG_LAT
            if (hypot(dx, dy) < LAND_MOVE_M) return
        }
        val lat = fix.lat
        val lon = fix.lon
        val picture = LandBaker.bake(
            lat, lon, radius, landScale,
            green = RoadSelect.rings(landTiles.flatMap { it.rings[ShapeTile.GREEN].asList() }, lat, lon, radius),
            water = RoadSelect.rings(landTiles.flatMap { it.rings[ShapeTile.WATER].asList() }, lat, lon, radius),
            rivers = RoadSelect.segments(landTiles.map { it.lines }, lat, lon, radius),
            buildings = RoadSelect.rings(buildingTiles.flatMap { it.rings[0].asList() }, lat, lon, radius),
        )
        land = picture
        landStamp = stamp
        main.post { onLand?.invoke(picture) }
    }

    /** The same objects in the same order (tiles are replaced, never changed). */
    private fun same(a: List<Any?>, b: List<Any?>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            val equal = if (x is List<*> && y is List<*>) same(x, y) else if (x is Number) x == y else x === y
            if (!equal) return false
        }
        return true
    }

    private fun concat(parts: List<FloatArray>): FloatArray {
        if (parts.isEmpty()) return Scene.EMPTY
        val out = FloatArray(parts.sumOf { it.size })
        var n = 0
        for (p in parts) {
            p.copyInto(out, n)
            n += p.size
        }
        return out
    }

    private fun fixAgeMs(nowMs: Long): Long? = lastFix?.let { nowMs - it.atNanos / 1_000_000L }

    /** The map has something true to show: a recent fix and the roads of the tile under the car. */
    fun ready(nowMs: Long): Boolean {
        val fix = lastFix ?: return false
        val age = fixAgeMs(nowMs) ?: return false
        return age <= FIX_FRESH_MS && cache.roads(GeoMath.tileOf(fix.lat, fix.lon)) != null
    }

    /** Lines for the settings screen. */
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
        val extra = layers().filter { it != Layer.ROADS }.joinToString("") { layer ->
            ", " + when (layer) {
                Layer.LAND -> "вода и парки"
                Layer.YARDS -> "дворы"
                else -> "здания"
            } + " ${wanted.count { cache.inMemory(layer, it) != null }}"
        }
        val tiles = "участков дорог $loaded из ${wanted.size}$extra" +
            (scene?.let { ", на карте ${it.segments} отрезков" } ?: "") +
            (if (fetcher.downloaded > 0) ", скачано ${fetcher.downloaded}" else "")
        val accel = when (LiveState.mapAccelerated) {
            true -> "да"
            false -> "нет"
            else -> "?"
        }
        return listOfNotNull(position, tiles, fetcher.lastError?.let { "сеть: $it" }).joinToString("; ") +
            "\nУлица: $matchNote\nМаршрут: $routeNote\nАппаратное ускорение окна: $accel" +
            (areaStatus()?.let { "\nЗагрузка области: $it" } ?: "")
    }

    // ---- downloading an area in advance ----

    /** Hands the saved area (if any) to the fetcher; what is on disk already is skipped there. */
    private fun applyArea() {
        val area = parseArea(prefs.mapArea)
        if (area == null) {
            if (fetcher.areaTotal != 0) fetcher.setArea(emptyList(), emptyList())
            areaKey = null
            return
        }
        val key = prefs.mapArea + "|" + layers()
        if (key == areaKey) return
        areaKey = key
        fetcher.setArea(GeoMath.tilesWithin(area.first, area.second, area.third * 1000.0), layers())
    }

    private var areaKey: String? = null

    /** Starts downloading [radiusKm] around the car; returns what stands in the way, or null. */
    fun startArea(radiusKm: Int): String? {
        val fix = lastFix ?: return "координат машины ещё нет"
        prefs.mapArea = String.format(java.util.Locale.US, "%.5f,%.5f,%d", fix.lat, fix.lon, radiusKm)
        applyArea()
        return null
    }

    fun stopArea() {
        prefs.mapArea = ""
        applyArea()
    }

    /** How many tiles and requests [radiusKm] around the car would take, or null without a position. */
    fun areaPlan(radiusKm: Int): Pair<Int, Int>? {
        val fix = lastFix ?: return null
        val tiles = GeoMath.tilesWithin(fix.lat, fix.lon, radiusKm * 1000.0).size
        return tiles to tiles * layers().size
    }

    fun areaStatus(): String? {
        val total = fetcher.areaTotal
        if (total == 0) return null
        val eta = fetcher.areaEtaS?.let { s -> if (s >= 90) ", осталось ≈ ${(s + 30) / 60} мин" else ", осталось меньше 2 мин" } ?: ""
        return "${fetcher.areaDone} из $total частей$eta"
    }

    private fun dropMemory() {
        cache.clear()
        scene = null
        net = null
    }

    companion object {
        private const val NEED_RADIUS_M = 1_500.0
        private const val FIX_FRESH_MS = 5_000L

        /** One-way arrows and yards are too small to see further out than this. */
        private const val CHEVRON_RADIUS_M = 650f
        private const val YARD_RADIUS_M = 650f

        /** The fills reach this far beyond what the map can show, and are repainted after this much driving. */
        private const val LAND_MARGIN_M = 180f
        private const val LAND_MOVE_M = 150.0

        /** A gap between fixes longer than this is not counted as driving towards the maneuver. */
        private const val MAX_HINT_STEP_S = 3f

        /** The running engine, for the settings screen. */
        @Volatile var current: MapEngine? = null
            private set

        private fun dir(context: Context) = File(context.filesDir, "roads")

        private fun versionName(context: Context): String = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"

        /** "lat,lon,radiusKm" as saved in [Prefs.mapArea]. */
        fun parseArea(text: String): Triple<Double, Double, Int>? {
            val p = text.split(',')
            if (p.size != 3) return null
            val lat = p[0].toDoubleOrNull() ?: return null
            val lon = p[1].toDoubleOrNull() ?: return null
            val km = p[2].toIntOrNull()?.takeIf { it in 1..50 } ?: return null
            return Triple(lat, lon, km)
        }

        /** Tiles and megabytes on disk (blocking). */
        fun cacheUse(context: Context): Pair<Int, Long> = RoadCache(dir(context.applicationContext)).diskUse()

        /** Deletes every saved tile (blocking). */
        fun clearCache(context: Context) {
            current?.dropMemory() ?: RoadCache(dir(context.applicationContext)).clear()
        }
    }
}
