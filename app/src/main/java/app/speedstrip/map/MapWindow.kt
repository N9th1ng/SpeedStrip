package app.speedstrip.map

import android.content.Context
import android.view.Display
import android.view.View
import android.view.WindowManager
import app.speedstrip.DisplayTargets
import app.speedstrip.EdgeRect
import app.speedstrip.OverlayWindow
import app.speedstrip.Prefs

/** What the mini-map window looks like on a display. */
data class MapSpec(val rect: EdgeRect, val look: MapLook)

/** The mini-map ([MiniMapView]) as an overlay window on the display that shows the strip. */
class MapWindow private constructor(
    val displayId: Int,
    val spec: MapSpec,
    private val wm: WindowManager,
    private val view: MiniMapView,
) {
    fun setScene(scene: Scene?) {
        view.scene = scene
    }

    fun setLand(land: LandPicture?) {
        view.land = land
    }

    /** Hidden while parked: the window stays, it just draws nothing. */
    fun setShown(shown: Boolean) {
        val v = if (shown) View.VISIBLE else View.INVISIBLE
        if (view.visibility != v) view.visibility = v
    }

    fun remove() {
        runCatching { wm.removeViewImmediate(view) }
    }

    companion object {
        /** [night]: the system is in night mode, so the night brightness applies. */
        fun specFor(display: Display, prefs: Prefs, night: Boolean): MapSpec {
            val size = DisplayTargets.size(display)
            return MapSpec(
                MapGeometry.rect(size.x, size.y, prefs.mapXPercent, prefs.mapYPercent, prefs.mapSizePercent),
                lookOf(prefs, night),
            )
        }

        fun lookOf(prefs: Prefs, night: Boolean): MapLook = MapLook(
            brightness = (if (night) prefs.mapBrightnessNight else prefs.mapBrightnessDay)
                .coerceIn(MapGeometry.MIN_BRIGHTNESS, MapGeometry.MAX_BRIGHTNESS) / 100f,
            rangeM = prefs.mapRangeM.coerceIn(MapGeometry.MIN_RANGE_M, MapGeometry.MAX_RANGE_M),
            autoZoom = prefs.mapAutoZoom,
            northUp = prefs.mapNorthUp,
            circle = prefs.mapCircle,
            roadColor = prefs.mapRoadColor,
            routeColor = prefs.mapRouteColor,
            thickness = prefs.mapThickness.coerceIn(MapGeometry.MIN_THICKNESS, MapGeometry.MAX_THICKNESS) / 100f,
            tiltDeg = prefs.mapTilt.coerceIn(0, MapGeometry.MAX_TILT),
        )

        /** Throws if the window cannot be added. */
        fun attach(context: Context, display: Display, spec: MapSpec, tracker: PoseTracker): MapWindow {
            val windowContext = OverlayWindow.windowContext(context, display)
            val wm = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val r = spec.rect
            val view = MiniMapView(windowContext, tracker, spec.look)
            view.visibility = View.INVISIBLE
            wm.addView(view, OverlayWindow.layoutParams(display, r.left, r.top, r.width, r.height, "SpeedStrip map"))
            return MapWindow(display.displayId, spec, wm, view)
        }
    }
}
