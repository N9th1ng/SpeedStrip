package app.speedstrip

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/** What the strip window should look like on a display. */
data class StripSpec(val rect: StripRect, val calibration: Boolean)

/** The strip as an overlay window (TYPE_APPLICATION_OVERLAY) on a display visible to the app. */
class OverlayWindow private constructor(
    val displayId: Int,
    val spec: StripSpec,
    private val wm: WindowManager,
    private val view: View,
) {
    /** The gradient view, or null while the calibration grid is shown. */
    val strip: GradientStripView? get() = view as? GradientStripView

    fun remove() {
        runCatching { wm.removeViewImmediate(view) }
    }

    companion object {
        fun specFor(display: Display, prefs: Prefs): StripSpec {
            val size = DisplayTargets.size(display)
            return StripSpec(StripGeometry.rect(size.x, size.y, prefs), prefs.calibration)
        }

        /** Throws if the window cannot be added (no permission, display gone, etc.). */
        fun attach(context: Context, display: Display, spec: StripSpec): OverlayWindow {
            val displayContext = context.createDisplayContext(display)
            val windowContext = if (Build.VERSION.SDK_INT >= 30) {
                displayContext.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            } else {
                displayContext
            }
            val wm = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

            var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            // Touch pass-through only matters on a touch screen. On Android 12+ it also caps a
            // non-touchable overlay's opacity at 80 %, so the cluster gets a touchable window.
            if (display.displayId == Display.DEFAULT_DISPLAY) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            val r = spec.rect
            val lp = WindowManager.LayoutParams(
                if (spec.calibration) WindowManager.LayoutParams.MATCH_PARENT else r.width,
                if (spec.calibration) WindowManager.LayoutParams.MATCH_PARENT else r.height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = if (spec.calibration) 0 else r.left
                y = if (spec.calibration) 0 else r.top
                title = "SpeedStrip"
                if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            val view: View = if (spec.calibration) {
                val size = DisplayTargets.size(display)
                CalibrationView(windowContext, r, "#${display.displayId} «${display.name}» ${size.x}×${size.y}")
            } else {
                GradientStripView(windowContext)
            }
            wm.addView(view, lp)
            return OverlayWindow(display.displayId, spec, wm, view)
        }
    }
}
