package app.speedstrip

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.speedstrip.car.CarControl

/**
 * Test hook for driving the strip from the PC over adb (only senders holding DUMP, i.e. adb shell):
 *   adb shell am broadcast -a app.speedstrip.SIMULATE -n app.speedstrip/.SimulationReceiver --ei speed 63
 *   adb shell am broadcast -a app.speedstrip.SIMULATE -n app.speedstrip/.SimulationReceiver --es source AUTO
 * Setting a speed switches the source to SIMULATION; "--es source AUTO|BYD|GPS" switches it back.
 * Output can be forced too: "--es output ACTIVITY --ei display_id 6" (display_id -1 = automatic).
 */
class SimulationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val prefs = Prefs(context)
        val extras = intent.extras ?: return

        @Suppress("DEPRECATION")
        val speed = (extras.get("speed") as? Number)?.toFloat()
            ?: extras.getString("speed")?.toFloatOrNull()
        if (speed != null) {
            prefs.sourceMode = SourceMode.SIMULATION
            prefs.simulatedSpeed = speed.coerceIn(0f, 400f)
        }

        extras.getString("source")?.let { name ->
            runCatching { SourceMode.valueOf(name.uppercase()) }.getOrNull()?.let { prefs.sourceMode = it }
        }
        // --es output AUTO|OVERLAY|ACTIVITY
        extras.getString("output")?.let { name ->
            runCatching { OutputMode.valueOf(name.uppercase()) }.getOrNull()?.let { prefs.outputMode = it }
        }
        // --ei display_id <current id> (saved as that display's name), -1 = automatic
        if (extras.containsKey("display_id")) {
            val id = extras.getInt("display_id", -1)
            prefs.displayName = if (id < 0) null else
                DisplayTargets.byId(context, id)?.name ?: LiveState.shellDisplays.firstOrNull { it.id == id }?.name
        }

        // Strip geometry and calibration: --ei height 8 --ei strip_y 0 --ei strip_x 0 --ei strip_width 100 --ez calibration true
        if (extras.containsKey("height")) prefs.heightPercent =
            extras.getInt("height").coerceIn(Prefs.MIN_HEIGHT_PERCENT, Prefs.MAX_HEIGHT_PERCENT)
        if (extras.containsKey("strip_y")) prefs.stripYPercent = extras.getInt("strip_y")
        if (extras.containsKey("strip_x")) prefs.stripXPercent = extras.getInt("strip_x")
        if (extras.containsKey("strip_width")) prefs.stripWidthPercent = extras.getInt("strip_width")
        if (extras.containsKey("calibration")) prefs.calibration = extras.getBoolean("calibration")
        // Mini-map: --ez minimap true --es map_lat 55.7539 --es map_lon 37.6208 --ef map_bearing 90 --ei gear 4
        // (position, course and gear act only with the SIMULATION source; gear: 1 P, 2 R, 3 N, 4 D),
        // and its place: --ei map_x 16 --ei map_y 52 --ei map_size 50 --ei map_range 300
        if (extras.containsKey("minimap")) prefs.miniMap = extras.getBoolean("minimap")
        extras.getString("map_lat")?.toDoubleOrNull()?.let { prefs.simLat = it.coerceIn(-85.0, 85.0) }
        extras.getString("map_lon")?.toDoubleOrNull()?.let { prefs.simLon = it.coerceIn(-180.0, 180.0) }
        @Suppress("DEPRECATION")
        ((extras.get("map_bearing") as? Number)?.toFloat() ?: extras.getString("map_bearing")?.toFloatOrNull())
            ?.let { prefs.simBearing = it }
        if (extras.containsKey("gear")) prefs.simGear = extras.getInt("gear", 4)
        if (extras.containsKey("map_x")) prefs.mapXPercent = extras.getInt("map_x")
        if (extras.containsKey("map_y")) prefs.mapYPercent = extras.getInt("map_y")
        if (extras.containsKey("map_size")) prefs.mapSizePercent = extras.getInt("map_size")
        if (extras.containsKey("map_range")) prefs.mapRangeM = extras.getInt("map_range")
        // Its look and layers: --ei map_tilt 50 --ez map_circle true --ez map_north true
        // --ez map_land true --ez map_buildings true --ez map_yards true
        if (extras.containsKey("map_tilt")) prefs.mapTilt = extras.getInt("map_tilt").coerceIn(0, 60)
        if (extras.containsKey("map_circle")) prefs.mapCircle = extras.getBoolean("map_circle")
        if (extras.containsKey("map_north")) prefs.mapNorthUp = extras.getBoolean("map_north")
        if (extras.containsKey("map_land")) prefs.mapLand = extras.getBoolean("map_land")
        if (extras.containsKey("map_buildings")) prefs.mapBuildings = extras.getBoolean("map_buildings")
        if (extras.containsKey("map_yards")) prefs.mapYards = extras.getBoolean("map_yards")
        // A made-up Navigator hint for the route highlight, shown for 10 minutes:
        // --es navi_distance "350 м" --es navi_street "ул. Покровка" --es navi_side right
        if (extras.containsKey("navi_distance") || extras.containsKey("navi_street")) {
            val side = when (extras.getString("navi_side")) {
                "left" -> app.speedstrip.navi.Side.LEFT
                "right" -> app.speedstrip.navi.Side.RIGHT
                else -> app.speedstrip.navi.Side.UNKNOWN
            }
            LiveState.naviPreview = app.speedstrip.navi.NaviHint(
                app.speedstrip.navi.NaviHints.sampleArrow(), alert = false,
                distance = extras.getString("navi_distance"), street = extras.getString("navi_street"),
                arrival = null, source = "simulation", side = side,
            )
            LiveState.naviPreviewUntil = android.os.SystemClock.elapsedRealtime() + 600_000L
            LiveState.changed()
        }
        // Projection mode, same safety rules as the buttons: --es projection on|off
        extras.getString("projection")?.let { cmd ->
            val app = context.applicationContext
            val pending = goAsync()
            Thread {
                try {
                    val out = runCatching {
                        if (cmd == "on") CarControl.projectionOn(app) else CarControl.projectionOff(app, "команда с ПК")
                    }.getOrElse { "ошибка: ${it.message}" }
                    EventLog.add(app, "проекция ($cmd) с ПК: ${out.take(120)}")
                } finally {
                    pending.finish()
                }
            }.start()
        }

        if (extras.containsKey("enabled")) {
            prefs.enabled = extras.getBoolean("enabled")
            if (prefs.enabled) OverlayService.start(context) else OverlayService.stop(context)
        }
    }

    companion object {
        const val ACTION = "app.speedstrip.SIMULATE"
    }
}
