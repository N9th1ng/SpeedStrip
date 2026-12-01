package app.speedstrip

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import app.speedstrip.car.CarAdb
import app.speedstrip.car.CarControl
import app.speedstrip.car.ClusterPick
import app.speedstrip.car.BsdSides
import app.speedstrip.car.DumpsysDisplays
import app.speedstrip.car.Gear
import app.speedstrip.car.TyreHolder
import app.speedstrip.helper.HelperSignals
import app.speedstrip.map.MapEngine
import app.speedstrip.map.MapWindow
import app.speedstrip.navi.NaviWindow
import app.speedstrip.speed.AutoSpeedSource
import app.speedstrip.speed.CarSpeedSource
import app.speedstrip.speed.GpsSpeedSource
import app.speedstrip.speed.SimulatedSpeedSource
import app.speedstrip.speed.SpeedSource
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Foreground service that keeps the strip alive: reads the speed, picks the color and shows it on
 * the cluster either as an overlay window or as [ClusterStripActivity] started over the car's ADB.
 *
 * DiLink lifecycle (from BYDMate's field experience):
 * - switching the car off is "quickboot": the app is force-stopped within ~1 s, so nothing in
 *   onDestroy is guaranteed; switching it on re-sends BOOT_COMPLETED with from_quickboot=true;
 * - a BOOT_COMPLETED without that extra is a real (cold) boot, which some firmware does on a parked
 *   car every few hours: then the service waits dormant until the screen comes on.
 */
class OverlayService : Service() {
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private lateinit var worker: ScheduledExecutorService

    private var config = StripConfig()
    private var source: SpeedSource? = null
    private var overlay: OverlayWindow? = null
    private var edges: EdgeWindows? = null
    private var navi: NaviWindow? = null
    private var mapEngine: MapEngine? = null
    private var mapWindow: MapWindow? = null
    private lateinit var tyres: TyreHolder
    /** When the car last moved faster than walking pace (for the map while the gear is unknown). */
    private var lastMovedAt = 0L
    /** When the map last had a fresh position and roads to draw. */
    private var mapDrawnAt = 0L
    private val liveListener: () -> Unit = {
        applyBsd()
        applyNavi()
        applyMap()
    }
    private val mapCheck = Runnable { applyMap() }
    private val bsdCheck = Runnable { applyBsd() }
    private val naviCheck = Runnable { applyNavi() }
    private var lastSpeed: Float? = null
    private var lastSpeedAt = 0L
    private var destroyed = false
    private var live = false
    /** Started by a cold boot: go dormant again on screen-off unless the car has moved. */
    private var coldGuardArmed = false
    private var lastOutputLabel = ""

    @Volatile private var permissionsChecked = false
    @Volatile private var lastLaunchAt = 0L
    @Volatile private var lastDisplaysAt = 0L
    @Volatile private var launchFailures = 0
    @Volatile private var stripMissingTicks = 0

    private sealed interface Target {
        data class Overlay(val display: Display) : Target
        data class Activity(val displayId: Int) : Target
        data class None(val reason: String) : Target
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        main.post { onPrefChanged(key) }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = updateOutput()
        override fun onDisplayRemoved(displayId: Int) {
            if (overlay?.displayId == displayId) {
                overlay = null // the system removed its windows
                LiveState.overlayDisplay = null
            }
            updateOutput()
        }
        override fun onDisplayChanged(displayId: Int) {
            if (overlay?.displayId == displayId) updateOutput()
        }
    }

    // SCREEN_ON/OFF only reach receivers registered at runtime.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> onScreenOn()
                Intent.ACTION_SCREEN_OFF -> onScreenOff()
            }
        }
    }

    private val staleCheck = object : Runnable {
        override fun run() {
            if (lastSpeed != null && SystemClock.elapsedRealtime() - lastSpeedAt > STALE_MS) {
                lastSpeed = null
                LiveState.speedKmh = null
                applyColor(animate = true)
            }
            main.postDelayed(this, 1_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        worker = Executors.newSingleThreadScheduledExecutor()
        goForeground() // first thing: a foreground service must call this within seconds
        tyres = TyreHolder(this).also { it.start() } // also undoes what an earlier run left set in the car
        LiveState.serviceRunning = true
        config = prefs.stripConfig()
        prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
        LiveState.addListener(liveListener)
        displayManager().registerDisplayListener(displayListener, main)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenReceiver, filter)
        main.post(staleCheck)
        worker.scheduleWithFixedDelay({ safeTick() }, TICK_SECONDS, TICK_SECONDS, TimeUnit.SECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!prefs.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        val kind = intent?.getStringExtra(EXTRA_KIND) ?: KIND_USER // null intent = sticky restart
        if (intent?.action == ACTION_REFRESH) {
            permissionsChecked = false
            lastDisplaysAt = 0L
            if (live) startSource()
        }
        val interactive = getSystemService(PowerManager::class.java).isInteractive
        when {
            kind == KIND_COLD && !interactive -> {
                coldGuardArmed = true
                goDormant("холодная загрузка при выключенном экране — жду включения экрана")
            }
            kind == KIND_COLD -> {
                coldGuardArmed = true
                goLive("холодная загрузка")
            }
            else -> {
                coldGuardArmed = false
                goLive(if (kind == KIND_WAKE) "машина включена" else "запуск")
            }
        }
        return START_STICKY
    }

    /** Day or night mode changed: the blind-spot blades switch their brightness. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!destroyed) updateOutput()
    }

    override fun onDestroy() {
        destroyed = true
        main.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenReceiver) }
        prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
        LiveState.removeListener(liveListener)
        displayManager().unregisterDisplayListener(displayListener)
        source?.stop()
        source = null
        removeOverlay()
        removeEdges()
        removeNavi()
        removeMap()
        tyres.shutdown()
        worker.shutdownNow()
        if (LiveState.projectionOnHere) {
            // Best effort (the process may still be alive, e.g. the strip was switched off in settings).
            val ctx = applicationContext
            Thread { runCatching { CarControl.projectionOff(ctx, "полоса выключена") } }.start()
        }
        LiveState.resetService() // also tells the cluster activity to close
        EventLog.add(this, "служба остановлена")
        super.onDestroy()
    }

    // ---- live / dormant ----

    private fun goLive(reason: String) {
        if (destroyed) return
        if (!live) {
            live = true
            LiveState.dormant = false
            EventLog.add(this, "полоса работает: $reason")
            startSource()
            goForeground()
        }
        // Re-check everything on every start or wake: the service may have survived from an earlier boot.
        updateOutput()
        requestTick()
    }

    private fun goDormant(reason: String) {
        if (destroyed) return
        live = false
        LiveState.dormant = true
        source?.stop()
        source = null
        lastSpeed = null
        LiveState.speedKmh = null
        removeOverlay()
        removeEdges()
        removeNavi()
        removeMap()
        setWantedActivity(null)
        LiveState.outputLabel = "ожидание: экран выключен"
        EventLog.add(this, reason)
        applyColor(animate = false)
        goForeground()
    }

    private fun onScreenOn() {
        CarAdb.allowAutoRetry()
        if (!live) goLive("экран включён") else {
            updateOutput()
            requestTick()
        }
    }

    private fun onScreenOff() {
        if (coldGuardArmed && live) goDormant("экран выключен после холодной загрузки, машина не ехала")
    }

    // ---- speed ----

    private fun startSource() {
        source?.stop()
        // The diagnostic reads every blind-spot signal; the cluster edges need only the two LCA levels.
        val signals = when {
            prefs.blindSpotDiag -> HelperSignals.ALL
            prefs.bsdEdges -> HelperSignals.BSD
            else -> HelperSignals.NONE
        }
        // The mini-map follows the gear and holds the car's navigation status: both come from the helper.
        val carState = prefs.miniMap || prefs.tyreDiag
        fun car() = CarSpeedSource(this, prefs.forcedFid, signals, logSignals = prefs.blindSpotDiag, carState = carState)
        val src: SpeedSource = when (prefs.sourceMode) {
            SourceMode.SIMULATION -> SimulatedSpeedSource(prefs)
            SourceMode.GPS -> GpsSpeedSource(this)
            SourceMode.BYD -> car()
            SourceMode.AUTO ->
                if (prefs.useCarAdb) {
                    AutoSpeedSource(car(), GpsSpeedSource(this))
                } else {
                    GpsSpeedSource(this)
                }
        }
        source = src
        val started = src.start { v -> main.post { onSpeed(v) } }
        LiveState.sourceLabel = src.label
        if (!started) {
            setProblem(
                if (src is GpsSpeedSource) "GPS недоступен: разрешите доступ к местоположению"
                else "источник скорости «${src.label}» недоступен"
            )
        }
        lastSpeed = null
        applyColor(animate = false)
        mapEngine?.refreshFeed() // simulation and the real GPS feed the map differently
        goForeground() // the foreground-service type depends on GPS use
    }

    private fun onSpeed(kmh: Float) {
        if (destroyed || !live) return
        lastSpeed = kmh
        lastSpeedAt = SystemClock.elapsedRealtime()
        LiveState.speedKmh = kmh
        LiveState.sourceLabel = source?.label ?: "—"
        if (kmh >= MOVING_KMH) lastMovedAt = lastSpeedAt
        if (coldGuardArmed && kmh >= 10f) {
            coldGuardArmed = false
            EventLog.add(this, "машина поехала: полоса больше не засыпает при выключении экрана")
        }
        applyColor(animate = true)
    }

    private fun applyColor(animate: Boolean) {
        val color = lastSpeed?.let { config.colorForSpeed(it) } ?: Color.TRANSPARENT
        LiveState.stripColor = color
        overlay?.strip?.setStripColor(color, animate)
        LiveState.changed()
    }

    // ---- output ----

    private fun plan(): Target {
        val chosen = prefs.displayName // null = automatic
        val shell = LiveState.shellDisplays
        val adb = prefs.useCarAdb
        fun notFound() = if (adb) "приборка не найдена (ADB: ${CarAdb.status})" else "приборка не найдена"
        fun missing(name: String) = "дисплей «$name» сейчас не найден"
        /** Current id of a display by name, from what the app or the shell user can see. */
        fun idOf(name: String): Int? =
            DisplayTargets.byName(this, name)?.displayId ?: shell.firstOrNull { it.name == name }?.id

        return when (prefs.outputMode) {
            OutputMode.OVERLAY -> {
                val d = if (chosen == null) {
                    DisplayTargets.autoCluster(this)
                        ?: DumpsysDisplays.pickCluster(shell)?.let { DisplayTargets.byId(this, it.id) }
                } else {
                    DisplayTargets.byName(this, chosen) ?: idOf(chosen)?.let { DisplayTargets.byId(this, it) }
                }
                d?.let { Target.Overlay(it) }
                    ?: Target.None(if (chosen == null) "приложение не видит приборку" else "${missing(chosen)} для приложения")
            }
            OutputMode.ACTIVITY -> {
                val id = if (chosen == null) DumpsysDisplays.pickCluster(shell)?.id else idOf(chosen)
                when {
                    !adb -> Target.None("для вывода окном нужен ADB машины")
                    id == null -> Target.None(if (chosen == null) notFound() else missing(chosen))
                    else -> Target.Activity(id)
                }
            }
            OutputMode.AUTO -> {
                // Once the activity runs on a private display the app can see that display too;
                // stay on the activity instead of flipping to an overlay there.
                val current = LiveState.clusterActivityWanted
                if (current != null &&
                    (chosen == null || idOf(chosen) == current) &&
                    (shell.any { it.id == current } || DisplayTargets.byId(this, current) != null)
                ) {
                    return Target.Activity(current)
                }
                if (chosen != null) {
                    DisplayTargets.byName(this, chosen)?.let { return Target.Overlay(it) }
                    val id = shell.firstOrNull { it.name == chosen }?.id
                    id?.let { DisplayTargets.byId(this, it) }?.let { return Target.Overlay(it) }
                    return if (adb && id != null) Target.Activity(id) else Target.None(missing(chosen))
                }
                ClusterPick.pick(DisplayTargets.all(this), { it.displayId }, { it.name })
                    ?.let { return Target.Overlay(it) }
                DumpsysDisplays.pickCluster(shell)?.let { s ->
                    // BYDMate's fallback: getDisplay(id) may work where the display list hides it.
                    DisplayTargets.byId(this, s.id)?.let { return Target.Overlay(it) }
                    if (adb) return Target.Activity(s.id)
                }
                DisplayTargets.autoCluster(this)?.let { return Target.Overlay(it) }
                Target.None(notFound())
            }
        }
    }

    private fun updateOutput() {
        if (destroyed) return
        if (!prefs.enabled || !live) {
            removeOverlay()
            removeEdges()
            removeNavi()
            removeMap()
            setWantedActivity(null)
            return
        }
        when (val target = plan()) {
            is Target.Overlay -> {
                setWantedActivity(null)
                val display = target.display
                val spec = OverlayWindow.specFor(display, prefs)
                val current = overlay
                if (current == null || current.displayId != display.displayId || current.spec != spec) {
                    removeOverlay()
                    if (!Settings.canDrawOverlays(this)) {
                        setProblem("нет разрешения «поверх других окон»")
                    } else {
                        try {
                            overlay = OverlayWindow.attach(this, display, spec)
                            LiveState.overlayDisplay = display.displayId
                            setProblem(null)
                        } catch (e: Exception) {
                            Log.w(TAG, "overlay attach failed", e)
                            setProblem("не удалось показать полосу на дисплее #${display.displayId}: ${e.message}")
                        }
                    }
                }
                setOutputLabel("оверлей на ${DisplayTargets.describe(display)}")
                updateEdges(display)
                updateNavi(display)
                updateMap(display)
            }
            is Target.Activity -> {
                removeOverlay()
                removeEdges()
                removeNavi()
                removeMap()
                setWantedActivity(target.displayId)
                setOutputLabel("окно через ADB на дисплее #${target.displayId}")
                requestTick()
            }
            is Target.None -> {
                removeOverlay()
                removeEdges()
                removeNavi()
                removeMap()
                setWantedActivity(null)
                setOutputLabel("нет")
                setProblem(target.reason)
            }
        }
        applyColor(animate = false)
    }

    private fun setOutputLabel(label: String) {
        LiveState.outputLabel = label
        if (label != lastOutputLabel) {
            lastOutputLabel = label
            EventLog.add(this, "вывод: $label")
        }
    }

    private fun removeOverlay() {
        overlay?.remove()
        overlay = null
        LiveState.overlayDisplay = null
    }

    // ---- blind-spot edges ----

    /** Keeps the two edge windows on [display] (the strip's display), or removes them when switched off. */
    private fun updateEdges(display: Display) {
        if (!prefs.bsdEdges || !Settings.canDrawOverlays(this)) {
            removeEdges()
            return
        }
        val spec = EdgeWindows.specFor(display, prefs, NightMode.isNight(resources.configuration))
        val current = edges
        if (current != null && current.displayId == display.displayId && current.spec == spec) return
        removeEdges()
        try {
            edges = EdgeWindows.attach(this, display, spec)
        } catch (e: Exception) {
            Log.w(TAG, "edge windows attach failed", e)
            EventLog.add(this, "слепые зоны: не удалось вывести края на #${display.displayId}: ${e.message}")
        }
        applyBsd()
    }

    private fun removeEdges() {
        main.removeCallbacks(bsdCheck)
        edges?.remove()
        edges = null
    }

    /**
     * Shows the settings-screen preview while it lasts, else the car's levels (off once the helper is
     * silent). While anything is lit it looks again every [BSD_CHECK_MS], so a warning cannot stay on
     * after the data stops or the preview ends.
     */
    private fun applyBsd() {
        main.removeCallbacks(bsdCheck)
        val e = edges ?: return
        val now = SystemClock.elapsedRealtime()
        val preview = LiveState.bsdPreview?.takeIf { now < LiveState.bsdPreviewUntil }
        val sides = preview ?: LiveState.blindSpot.current(now)
        e.show(sides)
        if (sides != BsdSides.OFF) main.postDelayed(bsdCheck, BSD_CHECK_MS)
    }

    // ---- navigator card ----

    /** Keeps the navigator card window on [display] (the strip's display), or removes it when switched off. */
    private fun updateNavi(display: Display) {
        if (!prefs.naviHints || !Settings.canDrawOverlays(this)) {
            removeNavi()
            return
        }
        val spec = NaviWindow.specFor(display, prefs)
        val current = navi
        if (current != null && current.displayId == display.displayId && current.spec == spec) return
        removeNavi()
        try {
            navi = NaviWindow.attach(this, display, spec)
        } catch (e: Exception) {
            Log.w(TAG, "navi window attach failed", e)
            EventLog.add(this, "навигатор: не удалось вывести карточку на #${display.displayId}: ${e.message}")
        }
        applyNavi()
    }

    private fun removeNavi() {
        main.removeCallbacks(naviCheck)
        navi?.remove()
        navi = null
    }

    /** Shows the settings-screen sample while it lasts, else Yandex Navigator's current hint (none = hidden). */
    private fun applyNavi() {
        main.removeCallbacks(naviCheck)
        val n = navi ?: return
        val now = SystemClock.elapsedRealtime()
        val preview = LiveState.naviPreview?.takeIf { now < LiveState.naviPreviewUntil }
        n.show(preview ?: LiveState.naviHint)
        if (preview != null) main.postDelayed(naviCheck, LiveState.naviPreviewUntil - now)
    }

    // ---- mini-map and the tyre panel ----

    /** Keeps the mini-map window on [display] (the strip's display), or removes it when switched off. */
    private fun updateMap(display: Display) {
        if (!prefs.miniMap || !Settings.canDrawOverlays(this)) {
            removeMap()
            return
        }
        val engine = mapEngine ?: MapEngine(this, prefs).also { e ->
            mapEngine = e
            e.onScene = { scene -> mapWindow?.setScene(scene) }
            e.onLand = { land -> mapWindow?.setLand(land) }
            e.start()
        }
        val spec = MapWindow.specFor(display, prefs, NightMode.isNight(resources.configuration))
        val current = mapWindow
        if (current == null || current.displayId != display.displayId || current.spec != spec) {
            current?.remove()
            mapWindow = null
            try {
                mapWindow = MapWindow.attach(this, display, spec, engine.tracker).also {
                    it.setScene(engine.scene)
                    it.setLand(engine.land)
                }
            } catch (e: Exception) {
                Log.w(TAG, "map window attach failed", e)
                EventLog.add(this, "мини-карта: не удалось вывести на #${display.displayId}: ${e.message}")
            }
        }
        // The fills are painted at the window's closest zoom; the look decides how far data is needed.
        engine.landScale = spec.rect.width / 2f / spec.look.rangeM
        engine.refresh(spec.look)
        applyMap()
    }

    private fun removeMap() {
        mapWindow?.remove()
        mapWindow = null
        mapEngine?.stop()
        mapEngine = null
        mapDrawnAt = 0L
        applyMap()
    }

    /**
     * Shows the map while the car is not parked, and asks for the tyre panel to be hidden only while
     * the map really has something to draw there (a fresh position and the roads under the car) and
     * the gear is known: the zone must never be left empty, nor the map drawn over the tyres for long.
     * Looks again every [MAP_CHECK_MS], so nothing depends on another event arriving.
     */
    private fun applyMap() {
        main.removeCallbacks(mapCheck)
        if (destroyed) {
            tyres.setWanted(false)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val window = mapWindow
        val engine = mapEngine
        val hold = now < LiveState.tyreHoldUntil // asked for on the settings screen
        var hide = false
        if (window != null && engine != null) {
            val gear = LiveState.gear.current(now)
            val preview = now < LiveState.mapPreviewUntil
            val inGear = preview || gear == Gear.MOVING
            val moving = inGear ||
                (gear == Gear.UNKNOWN && lastMovedAt != 0L && now - lastMovedAt < MOVED_KEEP_MS)
            val ready = engine.ready(now)
            if (moving && ready) mapDrawnAt = now
            // Nothing is drawn without roads: a lone arrow over the tyre panel helps nobody.
            val drawn = moving && mapDrawnAt != 0L && now - mapDrawnAt <= DRAWN_GRACE_MS
            window.setShown(drawn)
            hide = prefs.mapHideTyres && inGear && drawn && window.displayId != Display.DEFAULT_DISPLAY
            LiveState.mapStatus = when {
                !moving && gear == Gear.PARK -> "скрыта: передача P"
                !moving -> "скрыта: передача неизвестна, машина не едет"
                !ready -> "ждёт данные"
                else -> "показана"
            } + "; " + engine.status(now)
        } else {
            LiveState.mapStatus = if (prefs.miniMap) "нет окна на приборке (нужен способ вывода «Оверлей»)" else "выключена"
        }
        tyres.setWanted(hide || hold)
        if (window != null || hold) main.postDelayed(mapCheck, MAP_CHECK_MS)
    }

    private fun setWantedActivity(displayId: Int?) {
        if (LiveState.clusterActivityWanted != displayId) {
            LiveState.clusterActivityWanted = displayId
            LiveState.changed()
        }
    }

    private fun setProblem(text: String?) {
        if (text != null && text != LiveState.problem) EventLog.add(this, "⚠ $text")
        LiveState.problem = text
        LiveState.changed()
    }

    // ---- periodic work over the car's ADB (worker thread) ----

    private fun requestTick() {
        if (!destroyed) runCatching { worker.execute { safeTick() } }
    }

    private fun safeTick() {
        try {
            tick()
        } catch (e: Exception) {
            Log.w(TAG, "tick: ${e.message}")
        }
    }

    private fun tick() {
        if (destroyed || !live || !prefs.useCarAdb) return
        if (!CarAdb.isConnected && !CarAdb.mayAutoConnect()) return // waiting for a tap or screen-on
        val now = SystemClock.elapsedRealtime()
        CarAdb.connection(this) // may wait for the user to tap "Allow" on the head unit
        if (!permissionsChecked) {
            val hadLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            CarControl.grantMissing(this)
            permissionsChecked = true
            LiveState.carInfo = runCatching { CarControl.systemInfo(this) }.getOrDefault("")
            lastDisplaysAt = 0L
            val locationJustGranted = !hadLocation && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            main.post {
                if (locationJustGranted && live) startSource() // GPS needs the new permission
                updateOutput() // PROJECT_MEDIA may have made the cluster visible
            }
        }
        // A marker left by an earlier run: the car was switched off in projection mode.
        if (prefs.projectionMarker && !LiveState.projectionOnHere) {
            CarControl.projectionOff(this, "восстановление после выключения машины в режиме проекции")
        }

        val wanted = LiveState.clusterActivityWanted
        val activityMissing = wanted != null && LiveState.clusterActivityDisplay != wanted
        if (lastDisplaysAt == 0L || activityMissing || now - lastDisplaysAt > DISPLAYS_REFRESH_MS) {
            LiveState.shellDisplays = CarControl.displays(this)
            lastDisplaysAt = now
            main.post { updateOutput() }
        }
        if (!activityMissing) {
            if (wanted != null && launchFailures > 0) setProblem(null) // the window is up now
            launchFailures = 0
        }
        // Back off after failed launches: a redirected launch flashes on the main screen.
        val backoff = (RELAUNCH_MS shl launchFailures.coerceAtMost(4)).coerceAtMost(MAX_RELAUNCH_MS)
        if (activityMissing && now - lastLaunchAt > backoff) {
            if (launchFailures >= 2) {
                val landed = LiveState.stripLandedOn?.let { " (система открывает его на дисплее #$it)" } ?: ""
                setProblem("окно не открывается на дисплее #$wanted$landed; повтор через ${backoff / 1000} с")
            }
            lastLaunchAt = now
            launchFailures++
            LiveState.stripLandedOn = null
            val out = CarControl.launchStripActivity(this, wanted!!)
            Log.i(TAG, "strip activity -> display $wanted (attempt $launchFailures): ${out.take(200)}")
            if (out.contains("Error", ignoreCase = true) || out.contains("Exception")) {
                setProblem("не удалось открыть окно на дисплее #$wanted: ${out.take(160)}")
            }
        }

        // Projection must never stay on with nothing of ours drawn on the cluster (black area).
        if (LiveState.stripOnCluster()) stripMissingTicks = 0 else stripMissingTicks++
        if (LiveState.projectionOnHere && stripMissingTicks >= 2) {
            CarControl.projectionOff(this, "полоса пропала с приборки")
        }
        if (prefs.autoProjection && !LiveState.projectionOnHere && LiveState.stripOnCluster()) {
            CarControl.projectionOn(this)
        }
        LiveState.changed()
    }

    // ---- preferences ----

    private fun onPrefChanged(key: String?) {
        if (destroyed) return
        when (key) {
            Prefs.KEY_ENABLED -> if (!prefs.enabled) stopSelf()
            Prefs.KEY_LIMIT, Prefs.KEY_CRITICAL,
            Prefs.KEY_COLOR_NORMAL, Prefs.KEY_COLOR_WARNING, Prefs.KEY_COLOR_CRITICAL -> {
                config = prefs.stripConfig()
                applyColor(animate = false)
            }
            Prefs.KEY_HEIGHT, Prefs.KEY_DISPLAY, Prefs.KEY_OUTPUT,
            Prefs.KEY_STRIP_X, Prefs.KEY_STRIP_Y, Prefs.KEY_STRIP_WIDTH, Prefs.KEY_CALIBRATION -> updateOutput()
            Prefs.KEY_SOURCE, Prefs.KEY_FORCED_FID, Prefs.KEY_BLIND_SPOT_DIAG -> if (live) startSource()
            Prefs.KEY_BSD_EDGES -> {
                if (live) startSource() // the helper reads the LCA levels only while the edges are on
                updateOutput()
            }
            Prefs.KEY_MINIMAP, Prefs.KEY_TYRE_DIAG -> {
                if (live) startSource() // the helper reads the gear and the navigation status only for the map
                updateOutput()
            }
            Prefs.KEY_MAP_X, Prefs.KEY_MAP_Y, Prefs.KEY_MAP_SIZE, Prefs.KEY_MAP_RANGE,
            Prefs.KEY_MAP_BRIGHTNESS_DAY, Prefs.KEY_MAP_BRIGHTNESS_NIGHT,
            Prefs.KEY_MAP_ROUTE, Prefs.KEY_MAP_STREET_NAME, Prefs.KEY_MAP_ONEWAY,
            Prefs.KEY_MAP_LAND, Prefs.KEY_MAP_BUILDINGS, Prefs.KEY_MAP_YARDS,
            Prefs.KEY_MAP_TILT, Prefs.KEY_MAP_CIRCLE, Prefs.KEY_MAP_NORTH_UP,
            Prefs.KEY_MAP_ROAD_COLOR, Prefs.KEY_MAP_ROUTE_COLOR, Prefs.KEY_MAP_THICKNESS,
            Prefs.KEY_MAP_AUTO_ZOOM -> updateOutput()
            Prefs.KEY_MAP_HIDE_TYRES -> applyMap()
            Prefs.KEY_BSD_SLANT, Prefs.KEY_BSD_QUIET_WIDTH, Prefs.KEY_BSD_ALARM_WIDTH,
            Prefs.KEY_BSD_BRIGHTNESS_DAY, Prefs.KEY_BSD_BRIGHTNESS_NIGHT,
            Prefs.KEY_NAVI_HINTS, Prefs.KEY_NAVI_STREET, Prefs.KEY_NAVI_ARRIVAL,
            Prefs.KEY_NAVI_X, Prefs.KEY_NAVI_Y, Prefs.KEY_NAVI_SIZE -> updateOutput()
            Prefs.KEY_USE_ADB -> {
                if (live) startSource()
                updateOutput()
                requestTick()
            }
            Prefs.KEY_AUTO_PROJECTION -> requestTick()
        }
    }

    // ---- foreground notification ----

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(if (LiveState.dormant) "Ожидание включения экрана" else "Полоса скорости работает")
            .setContentIntent(open)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            val wantsLocation = live && prefs.sourceMode != SourceMode.SIMULATION &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            try {
                startForeground(NOTIFICATION_ID, notification,
                    if (wantsLocation) base or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else base)
            } catch (e: Exception) {
                // e.g. Android 14 refuses the location type when started from the background
                startForeground(NOTIFICATION_ID, notification, base)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun displayManager() = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

    companion object {
        private const val TAG = "SpeedStrip"
        private const val BSD_CHECK_MS = 500L
        private const val MAP_CHECK_MS = 1_000L
        private const val MOVING_KMH = 5f
        /** With the gear unknown the map stays this long after the car last moved. */
        private const val MOVED_KEEP_MS = 180_000L
        /** The tyre panel comes back when the map has had nothing to draw for this long. */
        private const val DRAWN_GRACE_MS = 4_000L
        private const val CHANNEL_ID = "strip"
        private const val NOTIFICATION_ID = 1
        private const val STALE_MS = 4_000L
        private const val TICK_SECONDS = 10L
        private const val DISPLAYS_REFRESH_MS = 60_000L
        private const val RELAUNCH_MS = 8_000L
        private const val MAX_RELAUNCH_MS = 120_000L
        const val ACTION_REFRESH = "app.speedstrip.REFRESH"
        const val EXTRA_KIND = "kind"
        const val KIND_USER = "user"
        const val KIND_WAKE = "wake"
        const val KIND_COLD = "cold"
        const val KIND_UPDATE = "update"

        fun start(context: Context, kind: String = KIND_USER) {
            val intent = Intent(context, OverlayService::class.java).putExtra(EXTRA_KIND, kind)
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) {
                Log.w(TAG, "cannot start service", e)
                EventLog.add(context, "не удалось запустить службу: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        /** Re-reads everything: source, output and the car (permissions, displays). */
        fun refresh(context: Context) {
            val intent = Intent(context, OverlayService::class.java)
                .setAction(ACTION_REFRESH).putExtra(EXTRA_KIND, KIND_USER)
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) {
                Log.w(TAG, "cannot refresh service", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
