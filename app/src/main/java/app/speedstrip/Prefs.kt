package app.speedstrip

import android.content.Context
import android.content.SharedPreferences
import app.speedstrip.map.MapGeometry
import app.speedstrip.navi.NaviGeometry

/** Where the speed comes from. */
enum class SourceMode { AUTO, BYD, GPS, SIMULATION }

/**
 * How the strip reaches the cluster: an overlay window (display visible to the app), or a transparent
 * activity started on the display by the shell user (works for private displays, e.g. Han 2024).
 */
enum class OutputMode { AUTO, OVERLAY, ACTIVITY }

/** All user settings, stored in SharedPreferences so they survive restarts. */
class Prefs(context: Context) {
    val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_ENABLED, v).apply()

    var limitKmh: Int
        get() = sp.getInt(KEY_LIMIT, StripConfig.DEFAULT_LIMIT)
        set(v) = sp.edit().putInt(KEY_LIMIT, v).apply()

    var criticalKmh: Int
        get() = sp.getInt(KEY_CRITICAL, StripConfig.DEFAULT_CRITICAL)
        set(v) = sp.edit().putInt(KEY_CRITICAL, v).apply()

    var normalColor: Int
        get() = sp.getInt(KEY_COLOR_NORMAL, StripConfig.DEFAULT_NORMAL_COLOR)
        set(v) = sp.edit().putInt(KEY_COLOR_NORMAL, v).apply()

    var warningColor: Int
        get() = sp.getInt(KEY_COLOR_WARNING, StripConfig.DEFAULT_WARNING_COLOR)
        set(v) = sp.edit().putInt(KEY_COLOR_WARNING, v).apply()

    var criticalColor: Int
        get() = sp.getInt(KEY_COLOR_CRITICAL, StripConfig.DEFAULT_CRITICAL_COLOR)
        set(v) = sp.edit().putInt(KEY_COLOR_CRITICAL, v).apply()

    /** Strip height as a percentage of the target display height. */
    var heightPercent: Int
        get() = sp.getInt(KEY_HEIGHT, DEFAULT_HEIGHT_PERCENT)
        set(v) = sp.edit().putInt(KEY_HEIGHT, v).apply()

    var sourceMode: SourceMode
        get() = runCatching { SourceMode.valueOf(sp.getString(KEY_SOURCE, null) ?: "") }
            .getOrDefault(SourceMode.AUTO)
        set(v) = sp.edit().putString(KEY_SOURCE, v.name).apply()

    /**
     * Target display by name, or null to pick the instrument cluster automatically.
     * Stored by name because display ids change at every boot (BYD and Android alike).
     */
    var displayName: String?
        get() = sp.getString(KEY_DISPLAY, null)
        set(v) = sp.edit().putString(KEY_DISPLAY, v).apply()

    var outputMode: OutputMode
        get() = runCatching { OutputMode.valueOf(sp.getString(KEY_OUTPUT, null) ?: "") }
            .getOrDefault(OutputMode.AUTO)
        set(v) = sp.edit().putString(KEY_OUTPUT, v.name).apply()

    /** Use the head unit's own ADB (speed from the car, cluster access, permission grants). */
    var useCarAdb: Boolean
        get() = sp.getBoolean(KEY_USE_ADB, true)
        set(v) = sp.edit().putBoolean(KEY_USE_ADB, v).apply()

    /** Manual speed feature id; null = detect automatically. */
    var forcedFid: Int?
        get() = sp.getString(KEY_FORCED_FID, null)?.trim()?.toIntOrNull()
        set(v) = sp.edit().putString(KEY_FORCED_FID, v?.toString()).apply()

    /** Light the cluster's side edge where the car reports another car in the blind spot. */
    var bsdEdges: Boolean
        get() = sp.getBoolean(KEY_BSD_EDGES, true)
        set(v) = sp.edit().putBoolean(KEY_BSD_EDGES, v).apply()

    /** How far the cluster's side edge moves inwards from top to bottom, % of the display width. */
    var bsdSlantPercent: Int
        get() = sp.getInt(KEY_BSD_SLANT, EdgeGeometry.DEFAULT_SLANT)
        set(v) = sp.edit().putInt(KEY_BSD_SLANT, v).apply()

    /** Widest width of the amber "car in the blind spot" blade, % of the display width. */
    var bsdQuietWidthPercent: Int
        get() = sp.getInt(KEY_BSD_QUIET_WIDTH, EdgeGeometry.DEFAULT_QUIET_WIDTH)
        set(v) = sp.edit().putInt(KEY_BSD_QUIET_WIDTH, v).apply()

    /** Widest width of the red alarm blade, % of the display width. */
    var bsdAlarmWidthPercent: Int
        get() = sp.getInt(KEY_BSD_ALARM_WIDTH, EdgeGeometry.DEFAULT_ALARM_WIDTH)
        set(v) = sp.edit().putInt(KEY_BSD_ALARM_WIDTH, v).apply()

    /** Brightness of the blind-spot blades in the daytime, %. */
    var bsdBrightnessDay: Int
        get() = sp.getInt(KEY_BSD_BRIGHTNESS_DAY, EdgeGeometry.DEFAULT_BRIGHTNESS_DAY)
        set(v) = sp.edit().putInt(KEY_BSD_BRIGHTNESS_DAY, v).apply()

    /** The same while the system is in night mode, %. */
    var bsdBrightnessNight: Int
        get() = sp.getInt(KEY_BSD_BRIGHTNESS_NIGHT, EdgeGeometry.DEFAULT_BRIGHTNESS_NIGHT)
        set(v) = sp.edit().putInt(KEY_BSD_BRIGHTNESS_NIGHT, v).apply()

    /** Diagnostic: read the blind-spot radar signals along with the car speed and keep a log. */
    var blindSpotDiag: Boolean
        get() = sp.getBoolean(KEY_BLIND_SPOT_DIAG, false)
        set(v) = sp.edit().putBoolean(KEY_BLIND_SPOT_DIAG, v).apply()

    /** Show Yandex Navigator's next maneuver on the cluster (needs notification access). */
    var naviHints: Boolean
        get() = sp.getBoolean(KEY_NAVI_HINTS, true)
        set(v) = sp.edit().putBoolean(KEY_NAVI_HINTS, v).apply()

    /** Also the street under the distance. */
    var naviStreet: Boolean
        get() = sp.getBoolean(KEY_NAVI_STREET, true)
        set(v) = sp.edit().putBoolean(KEY_NAVI_STREET, v).apply()

    // Navigator card: centre in % of the display, height in % of the display height.
    var naviXPercent: Int
        get() = sp.getInt(KEY_NAVI_X, NaviGeometry.DEFAULT_X)
        set(v) = sp.edit().putInt(KEY_NAVI_X, v).apply()

    var naviYPercent: Int
        get() = sp.getInt(KEY_NAVI_Y, NaviGeometry.DEFAULT_Y)
        set(v) = sp.edit().putInt(KEY_NAVI_Y, v).apply()

    var naviSizePercent: Int
        get() = sp.getInt(KEY_NAVI_SIZE, NaviGeometry.DEFAULT_SIZE)
        set(v) = sp.edit().putInt(KEY_NAVI_SIZE, v).apply()

    /** Also the arrival time (and the travel time left) next to the distance. */
    var naviArrival: Boolean
        get() = sp.getBoolean(KEY_NAVI_ARRIVAL, true)
        set(v) = sp.edit().putBoolean(KEY_NAVI_ARRIVAL, v).apply()

    /** Diagnostic: record Yandex Navigator's notifications (needs notification access). */
    var naviDiag: Boolean
        get() = sp.getBoolean(KEY_NAVI_DIAG, false)
        set(v) = sp.edit().putBoolean(KEY_NAVI_DIAG, v).apply()

    // Strip position on the target display, in % of its size (the visible area of BYD's surface varies).
    var stripXPercent: Int
        get() = sp.getInt(KEY_STRIP_X, 0)
        set(v) = sp.edit().putInt(KEY_STRIP_X, v).apply()

    var stripWidthPercent: Int
        get() = sp.getInt(KEY_STRIP_WIDTH, 100)
        set(v) = sp.edit().putInt(KEY_STRIP_WIDTH, v).apply()

    var stripYPercent: Int
        get() = sp.getInt(KEY_STRIP_Y, 0)
        set(v) = sp.edit().putInt(KEY_STRIP_Y, v).apply()

    /** Show a labelled grid over the whole target display instead of the strip. */
    var calibration: Boolean
        get() = sp.getBoolean(KEY_CALIBRATION, false)
        set(v) = sp.edit().putBoolean(KEY_CALIBRATION, v).apply()

    /** Turn the cluster projection mode on by itself once the strip is on the cluster. */
    var autoProjection: Boolean
        get() = sp.getBoolean(KEY_AUTO_PROJECTION, false)
        set(v) = sp.edit().putBoolean(KEY_AUTO_PROJECTION, v).apply()

    /**
     * Set before projection mode is switched on and cleared after it is switched off. If the car is
     * turned off in between (the app is killed within ~1 s), the next start switches it off first,
     * so the cluster cannot stay black. Written synchronously for that reason.
     */
    var projectionMarker: Boolean
        get() = sp.getBoolean(KEY_PROJECTION_MARKER, false)
        set(v) {
            sp.edit().putBoolean(KEY_PROJECTION_MARKER, v).commit()
        }

    // ---- mini-map on the cluster ----

    /** Draw the roads around the car on the cluster, where the tyre pressures are. */
    var miniMap: Boolean
        get() = sp.getBoolean(KEY_MINIMAP, false)
        set(v) = sp.edit().putBoolean(KEY_MINIMAP, v).apply()

    // Mini-map: centre in % of the display, side in % of the display height.
    var mapXPercent: Int
        get() = sp.getInt(KEY_MAP_X, MapGeometry.DEFAULT_X)
        set(v) = sp.edit().putInt(KEY_MAP_X, v).apply()

    var mapYPercent: Int
        get() = sp.getInt(KEY_MAP_Y, MapGeometry.DEFAULT_Y)
        set(v) = sp.edit().putInt(KEY_MAP_Y, v).apply()

    var mapSizePercent: Int
        get() = sp.getInt(KEY_MAP_SIZE, MapGeometry.DEFAULT_SIZE)
        set(v) = sp.edit().putInt(KEY_MAP_SIZE, v).apply()

    /** Metres from the car to the edge of the map at town speeds. */
    var mapRangeM: Int
        get() = sp.getInt(KEY_MAP_RANGE, MapGeometry.DEFAULT_RANGE_M)
        set(v) = sp.edit().putInt(KEY_MAP_RANGE, v).apply()

    var mapBrightnessDay: Int
        get() = sp.getInt(KEY_MAP_BRIGHTNESS_DAY, MapGeometry.DEFAULT_BRIGHTNESS_DAY)
        set(v) = sp.edit().putInt(KEY_MAP_BRIGHTNESS_DAY, v).apply()

    var mapBrightnessNight: Int
        get() = sp.getInt(KEY_MAP_BRIGHTNESS_NIGHT, MapGeometry.DEFAULT_BRIGHTNESS_NIGHT)
        set(v) = sp.edit().putInt(KEY_MAP_BRIGHTNESS_NIGHT, v).apply()

    /** While the map is drawn, make the cluster remove its tyre-pressure panel (see car/TyreHide). */
    var mapHideTyres: Boolean
        get() = sp.getBoolean(KEY_MAP_HIDE_TYRES, true)
        set(v) = sp.edit().putBoolean(KEY_MAP_HIDE_TYRES, v).apply()

    /** Highlight the road up to Navigator's next maneuver (needs the navigator hints). */
    var mapRoute: Boolean
        get() = sp.getBoolean(KEY_MAP_ROUTE, true)
        set(v) = sp.edit().putBoolean(KEY_MAP_ROUTE, v).apply()

    /** The name of the street the car is on, under the map. */
    var mapStreetName: Boolean
        get() = sp.getBoolean(KEY_MAP_STREET_NAME, true)
        set(v) = sp.edit().putBoolean(KEY_MAP_STREET_NAME, v).apply()

    /** Small arrows along one-way streets. */
    var mapOneWay: Boolean
        get() = sp.getBoolean(KEY_MAP_ONEWAY, true)
        set(v) = sp.edit().putBoolean(KEY_MAP_ONEWAY, v).apply()

    /** Water and parks. */
    var mapLand: Boolean
        get() = sp.getBoolean(KEY_MAP_LAND, true)
        set(v) = sp.edit().putBoolean(KEY_MAP_LAND, v).apply()

    /** Building outlines: a heavy layer in a dense town, off by default. */
    var mapBuildings: Boolean
        get() = sp.getBoolean(KEY_MAP_BUILDINGS, false)
        set(v) = sp.edit().putBoolean(KEY_MAP_BUILDINGS, v).apply()

    /** Service roads in yards: heavy as well, off by default. */
    var mapYards: Boolean
        get() = sp.getBoolean(KEY_MAP_YARDS, false)
        set(v) = sp.edit().putBoolean(KEY_MAP_YARDS, v).apply()

    /** The map leaned back, 0..[MapGeometry.MAX_TILT] degrees; 0 = seen from straight above. */
    var mapTilt: Int
        get() = sp.getInt(KEY_MAP_TILT, 0)
        set(v) = sp.edit().putInt(KEY_MAP_TILT, v).apply()

    /** A round map with a rim instead of one that fades out towards its edge. */
    var mapCircle: Boolean
        get() = sp.getBoolean(KEY_MAP_CIRCLE, false)
        set(v) = sp.edit().putBoolean(KEY_MAP_CIRCLE, v).apply()

    /** North stays up and the arrow turns, instead of the map turning under the arrow. */
    var mapNorthUp: Boolean
        get() = sp.getBoolean(KEY_MAP_NORTH_UP, false)
        set(v) = sp.edit().putBoolean(KEY_MAP_NORTH_UP, v).apply()

    /** Indices into [app.speedstrip.map.MapPalette]. */
    var mapRoadColor: Int
        get() = sp.getInt(KEY_MAP_ROAD_COLOR, 0)
        set(v) = sp.edit().putInt(KEY_MAP_ROAD_COLOR, v).apply()

    var mapRouteColor: Int
        get() = sp.getInt(KEY_MAP_ROUTE_COLOR, 0)
        set(v) = sp.edit().putInt(KEY_MAP_ROUTE_COLOR, v).apply()

    /** Line width in % of the usual one. */
    var mapThickness: Int
        get() = sp.getInt(KEY_MAP_THICKNESS, 100)
        set(v) = sp.edit().putInt(KEY_MAP_THICKNESS, v).apply()

    /** Show more ground the faster the car goes. */
    var mapAutoZoom: Boolean
        get() = sp.getBoolean(KEY_MAP_AUTO_ZOOM, true)
        set(v) = sp.edit().putBoolean(KEY_MAP_AUTO_ZOOM, v).apply()

    /** The area being downloaded in advance: "lat,lon,radiusKm", or "" when there is none. */
    var mapArea: String
        get() = sp.getString(KEY_MAP_AREA, "").orEmpty()
        set(v) = sp.edit().putString(KEY_MAP_AREA, v).apply()

    var mapAreaRadiusKm: Int
        get() = sp.getInt(KEY_MAP_AREA_RADIUS, 10)
        set(v) = sp.edit().putInt(KEY_MAP_AREA_RADIUS, v).apply()

    /** Diagnostic: read the car's navigation-mode values even while the map is off. */
    var tyreDiag: Boolean
        get() = sp.getBoolean(KEY_TYRE_DIAG, false)
        set(v) = sp.edit().putBoolean(KEY_TYRE_DIAG, v).apply()

    /** Allow writing to the car by numbers known from other BYD cars when the firmware has no such name. */
    var tyreAllowFallback: Boolean
        get() = sp.getBoolean(KEY_TYRE_ALLOW_FALLBACK, false)
        set(v) = sp.edit().putBoolean(KEY_TYRE_ALLOW_FALLBACK, v).apply()

    /** Also write the extra navigation-mode flag [key] (one of TyreHide's keys) when hiding the tyres. */
    fun tyreExtra(key: String): Boolean = sp.getBoolean(KEY_TYRE_EXTRA + key, false)

    fun setTyreExtra(key: String, on: Boolean) = sp.edit().putBoolean(KEY_TYRE_EXTRA + key, on).apply()

    /**
     * What has to be written back to the car to bring the tyre panel back (TyreHide.encodeMarker), or
     * null when nothing of ours is set there. Saved before the first write and written synchronously:
     * the car kills the app within a second when it is switched off.
     */
    var tyreMarker: String?
        get() = sp.getString(KEY_TYRE_MARKER, null)
        set(v) {
            sp.edit().putString(KEY_TYRE_MARKER, v).commit()
        }

    // Position, course and gear used by [SourceMode.SIMULATION] (test mode on a phone / PC).
    var simLat: Double
        get() = sp.getString(KEY_SIM_LAT, null)?.toDoubleOrNull() ?: 55.7539
        set(v) = sp.edit().putString(KEY_SIM_LAT, v.toString()).apply()

    var simLon: Double
        get() = sp.getString(KEY_SIM_LON, null)?.toDoubleOrNull() ?: 37.6208
        set(v) = sp.edit().putString(KEY_SIM_LON, v.toString()).apply()

    var simBearing: Float
        get() = sp.getFloat(KEY_SIM_BEARING, 0f)
        set(v) = sp.edit().putFloat(KEY_SIM_BEARING, v).apply()

    /** Raw gear value: 1 P, 2 R, 3 N, 4 D. */
    var simGear: Int
        get() = sp.getInt(KEY_SIM_GEAR, 4)
        set(v) = sp.edit().putInt(KEY_SIM_GEAR, v).apply()

    /** The car's ADB has answered at least once on this install. */
    var adbEverWorked: Boolean
        get() = sp.getBoolean(KEY_ADB_EVER_WORKED, false)
        set(v) = sp.edit().putBoolean(KEY_ADB_EVER_WORKED, v).apply()

    /** Version code the settings screen was last opened with (for the after-update reminder). */
    var lastSeenVersion: Int
        get() = sp.getInt(KEY_LAST_VERSION, 0)
        set(v) = sp.edit().putInt(KEY_LAST_VERSION, v).apply()

    /** Speed used by [SourceMode.SIMULATION] (test mode on a phone / PC). */
    var simulatedSpeed: Float
        get() = sp.getFloat(KEY_SIM_SPEED, 0f)
        set(v) = sp.edit().putFloat(KEY_SIM_SPEED, v).apply()

    fun stripConfig() = StripConfig(
        limitKmh = limitKmh,
        criticalKmh = criticalKmh,
        normalColor = normalColor,
        warningColor = warningColor,
        criticalColor = criticalColor,
    )

    fun resetColors() {
        sp.edit()
            .remove(KEY_COLOR_NORMAL)
            .remove(KEY_COLOR_WARNING)
            .remove(KEY_COLOR_CRITICAL)
            .apply()
    }

    companion object {
        const val FILE = "speedstrip"
        const val KEY_ENABLED = "enabled"
        const val KEY_LIMIT = "limit_kmh"
        const val KEY_CRITICAL = "critical_kmh"
        const val KEY_COLOR_NORMAL = "color_normal"
        const val KEY_COLOR_WARNING = "color_warning"
        const val KEY_COLOR_CRITICAL = "color_critical"
        const val KEY_HEIGHT = "height_percent"
        const val KEY_SOURCE = "source_mode"
        const val KEY_DISPLAY = "display_name"
        const val KEY_SIM_SPEED = "sim_speed"
        const val KEY_OUTPUT = "output_mode"
        const val KEY_USE_ADB = "use_car_adb"
        const val KEY_FORCED_FID = "forced_fid"
        const val KEY_BLIND_SPOT_DIAG = "blind_spot_diag"
        const val KEY_NAVI_DIAG = "navi_diag"
        const val KEY_NAVI_HINTS = "navi_hints"
        const val KEY_NAVI_STREET = "navi_street"
        const val KEY_NAVI_ARRIVAL = "navi_arrival"
        const val KEY_NAVI_X = "navi_x"
        const val KEY_NAVI_Y = "navi_y"
        const val KEY_NAVI_SIZE = "navi_size"
        const val KEY_BSD_EDGES = "bsd_edges"
        const val KEY_BSD_SLANT = "bsd_slant"
        const val KEY_BSD_QUIET_WIDTH = "bsd_quiet_width"
        const val KEY_BSD_ALARM_WIDTH = "bsd_alarm_width"
        const val KEY_BSD_BRIGHTNESS_DAY = "bsd_brightness_day"
        const val KEY_BSD_BRIGHTNESS_NIGHT = "bsd_brightness_night"
        const val KEY_STRIP_X = "strip_x"
        const val KEY_STRIP_WIDTH = "strip_width"
        const val KEY_STRIP_Y = "strip_y"
        const val KEY_CALIBRATION = "calibration"
        const val KEY_AUTO_PROJECTION = "auto_projection"
        const val KEY_PROJECTION_MARKER = "projection_marker"
        const val KEY_ADB_EVER_WORKED = "adb_ever_worked"
        const val KEY_LAST_VERSION = "last_seen_version"
        const val KEY_EVENT_LOG = "event_log"
        const val KEY_MINIMAP = "minimap"
        const val KEY_MAP_X = "map_x"
        const val KEY_MAP_Y = "map_y"
        const val KEY_MAP_SIZE = "map_size"
        const val KEY_MAP_RANGE = "map_range"
        const val KEY_MAP_BRIGHTNESS_DAY = "map_brightness_day"
        const val KEY_MAP_BRIGHTNESS_NIGHT = "map_brightness_night"
        const val KEY_MAP_HIDE_TYRES = "map_hide_tyres"
        const val KEY_MAP_ROUTE = "map_route"
        const val KEY_MAP_STREET_NAME = "map_street_name"
        const val KEY_MAP_ONEWAY = "map_oneway"
        const val KEY_MAP_LAND = "map_land"
        const val KEY_MAP_BUILDINGS = "map_buildings"
        const val KEY_MAP_YARDS = "map_yards"
        const val KEY_MAP_TILT = "map_tilt"
        const val KEY_MAP_CIRCLE = "map_circle"
        const val KEY_MAP_NORTH_UP = "map_north_up"
        const val KEY_MAP_ROAD_COLOR = "map_road_color"
        const val KEY_MAP_ROUTE_COLOR = "map_route_color"
        const val KEY_MAP_THICKNESS = "map_thickness"
        const val KEY_MAP_AUTO_ZOOM = "map_auto_zoom"
        const val KEY_MAP_AREA = "map_area"
        const val KEY_MAP_AREA_RADIUS = "map_area_radius"
        const val KEY_TYRE_DIAG = "tyre_diag"
        const val KEY_TYRE_ALLOW_FALLBACK = "tyre_allow_fallback"
        const val KEY_TYRE_EXTRA = "tyre_extra_"
        const val KEY_TYRE_MARKER = "tyre_marker"
        const val KEY_SIM_LAT = "sim_lat"
        const val KEY_SIM_LON = "sim_lon"
        const val KEY_SIM_BEARING = "sim_bearing"
        const val KEY_SIM_GEAR = "sim_gear"

        const val DEFAULT_HEIGHT_PERCENT = 8
        const val MIN_HEIGHT_PERCENT = 2
        const val MAX_HEIGHT_PERCENT = 40
    }
}
