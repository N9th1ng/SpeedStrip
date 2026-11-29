package app.speedstrip

import android.content.Context
import android.view.Display
import android.view.WindowManager
import app.speedstrip.car.BsdSides

/** What the blind-spot edge windows look like on a display. */
data class EdgeSpec(val displayW: Int, val displayH: Int, val slantPercent: Int, val alarmWidthPercent: Int)

/** The two blind-spot edge windows (left and right) on the display that shows the strip. */
class EdgeWindows private constructor(
    val displayId: Int,
    val spec: EdgeSpec,
    private val wm: WindowManager,
    private val left: BlindSpotEdgeView,
    private val right: BlindSpotEdgeView,
) {
    fun show(sides: BsdSides) {
        left.level = sides.left
        right.level = sides.right
    }

    fun remove() {
        runCatching { wm.removeViewImmediate(left) }
        runCatching { wm.removeViewImmediate(right) }
    }

    companion object {
        fun specFor(display: Display, prefs: Prefs): EdgeSpec {
            val size = DisplayTargets.size(display)
            return EdgeSpec(
                displayW = size.x,
                displayH = size.y,
                slantPercent = prefs.bsdSlantPercent.coerceIn(EdgeGeometry.MIN_SLANT, EdgeGeometry.MAX_SLANT),
                alarmWidthPercent = prefs.bsdAlarmWidthPercent
                    .coerceIn(EdgeGeometry.MIN_ALARM_WIDTH, EdgeGeometry.MAX_ALARM_WIDTH),
            )
        }

        /** Throws if a window cannot be added; nothing is left behind then. */
        fun attach(context: Context, display: Display, spec: EdgeSpec): EdgeWindows {
            val windowContext = OverlayWindow.windowContext(context, display)
            val wm = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            fun add(side: EdgeSide): BlindSpotEdgeView {
                val r = EdgeGeometry.windowRect(side, spec.displayW, spec.displayH, spec.slantPercent, spec.alarmWidthPercent)
                val view = BlindSpotEdgeView(
                    windowContext, side, spec.displayW, spec.displayH, spec.slantPercent, spec.alarmWidthPercent,
                )
                val title = "SpeedStrip edge " + if (side == EdgeSide.LEFT) "L" else "R"
                wm.addView(view, OverlayWindow.layoutParams(display, r.left, r.top, r.width, r.height, title))
                return view
            }
            val left = add(EdgeSide.LEFT)
            val right = try {
                add(EdgeSide.RIGHT)
            } catch (e: Exception) {
                runCatching { wm.removeViewImmediate(left) }
                throw e
            }
            return EdgeWindows(display.displayId, spec, wm, left, right)
        }
    }
}
