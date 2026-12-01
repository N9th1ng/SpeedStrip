package app.speedstrip

import android.content.Context
import android.view.Display
import android.view.WindowManager
import app.speedstrip.car.BsdSides

/** What the blind-spot edge windows look like on a display. */
data class EdgeSpec(
    val displayW: Int,
    val displayH: Int,
    val slantPercent: Int,
    val quietWidthPercent: Int,
    val alarmWidthPercent: Int,
    val brightnessPercent: Int,
)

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
        /** [night]: the system is in night mode, so the night brightness applies. */
        fun specFor(display: Display, prefs: Prefs, night: Boolean): EdgeSpec {
            val size = DisplayTargets.size(display)
            return EdgeSpec(
                displayW = size.x,
                displayH = size.y,
                slantPercent = prefs.bsdSlantPercent.coerceIn(EdgeGeometry.MIN_SLANT, EdgeGeometry.MAX_SLANT),
                quietWidthPercent = prefs.bsdQuietWidthPercent
                    .coerceIn(EdgeGeometry.MIN_QUIET_WIDTH, EdgeGeometry.MAX_QUIET_WIDTH),
                alarmWidthPercent = prefs.bsdAlarmWidthPercent
                    .coerceIn(EdgeGeometry.MIN_ALARM_WIDTH, EdgeGeometry.MAX_ALARM_WIDTH),
                brightnessPercent = (if (night) prefs.bsdBrightnessNight else prefs.bsdBrightnessDay)
                    .coerceIn(EdgeGeometry.MIN_BRIGHTNESS, EdgeGeometry.MAX_BRIGHTNESS),
            )
        }

        /** Throws if a window cannot be added; nothing is left behind then. */
        fun attach(context: Context, display: Display, spec: EdgeSpec): EdgeWindows {
            val windowContext = OverlayWindow.windowContext(context, display)
            val wm = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            fun add(side: EdgeSide): BlindSpotEdgeView {
                val widest = maxOf(spec.quietWidthPercent, spec.alarmWidthPercent)
                val r = EdgeGeometry.windowRect(side, spec.displayW, spec.displayH, spec.slantPercent, widest)
                val view = BlindSpotEdgeView(
                    windowContext, side, spec.displayW, spec.displayH, spec.slantPercent,
                    spec.quietWidthPercent, spec.alarmWidthPercent, spec.brightnessPercent / 100f,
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
