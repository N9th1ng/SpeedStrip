package app.speedstrip.navi

import android.content.Context
import android.view.Display
import android.view.WindowManager
import app.speedstrip.DisplayTargets
import app.speedstrip.EdgeRect
import app.speedstrip.OverlayWindow
import app.speedstrip.Prefs

/** What the navigator card window looks like on a display. */
data class NaviSpec(val rect: EdgeRect, val showStreet: Boolean, val showArrival: Boolean)

/** The navigator card ([NaviHintView]) as an overlay window on the display that shows the strip. */
class NaviWindow private constructor(
    val displayId: Int,
    val spec: NaviSpec,
    private val wm: WindowManager,
    private val view: NaviHintView,
) {
    fun show(hint: NaviHint?) {
        view.hint = hint
    }

    fun remove() {
        runCatching { wm.removeViewImmediate(view) }
    }

    companion object {
        fun specFor(display: Display, prefs: Prefs): NaviSpec {
            val size = DisplayTargets.size(display)
            return NaviSpec(
                NaviGeometry.rect(size.x, size.y, prefs.naviXPercent, prefs.naviYPercent, prefs.naviSizePercent),
                prefs.naviStreet,
                prefs.naviArrival,
            )
        }

        /** Throws if the window cannot be added. */
        fun attach(context: Context, display: Display, spec: NaviSpec): NaviWindow {
            val windowContext = OverlayWindow.windowContext(context, display)
            val wm = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val r = spec.rect
            val view = NaviHintView(windowContext, spec.showStreet, spec.showArrival)
            wm.addView(view, OverlayWindow.layoutParams(display, r.left, r.top, r.width, r.height, "SpeedStrip navi"))
            return NaviWindow(display.displayId, spec, wm, view)
        }
    }
}
