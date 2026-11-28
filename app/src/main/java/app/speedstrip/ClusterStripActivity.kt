package app.speedstrip

import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * The strip as a transparent, non-touchable activity. [OverlayService] starts it on the cluster
 * display through the shell user (`am start --display N`), which works even when the display is
 * private to BYD's container service and invisible to the app (Han 2024 / Android 12).
 *
 * The window is only as big as the strip (never a full-screen transparent window), and it closes
 * itself whenever it is not on the display the service asked for: a launch redirected to the center
 * screen, or a task moved there, must not leave a window over the head unit.
 */
class ClusterStripActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private var strip: GradientStripView? = null
    private var shownSpec: StripSpec? = null
    private var myDisplayId = Display.INVALID_DISPLAY
    private val listener: () -> Unit = { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        myDisplayId = currentDisplayId()
        if (!onRightDisplay()) return
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        )
        root = FrameLayout(this)
        setContentView(root)

        LiveState.clusterActivityDisplay = myDisplayId
        LiveState.addListener(listener)
        LiveState.changed()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refresh() // a move to another display arrives as a configuration change
    }

    /** Finishes and returns false when this window is not on the display the service wants. */
    private fun onRightDisplay(): Boolean {
        val now = currentDisplayId()
        if (now == myDisplayId && LiveState.clusterActivityWanted == now) return true
        if (LiveState.clusterActivityWanted != null && LiveState.clusterActivityWanted != now) {
            LiveState.stripLandedOn = now
        }
        finishAndRemoveTask()
        return false
    }

    private fun refresh() {
        if (isFinishing || isDestroyed || !::root.isInitialized) return
        if (!onRightDisplay()) return
        @Suppress("DEPRECATION")
        val size = DisplayTargets.size(windowManager.defaultDisplay)
        val spec = StripSpec(StripGeometry.rect(size.x, size.y, prefs), prefs.calibration)
        if (spec != shownSpec) {
            shownSpec = spec
            root.removeAllViews()
            val lp = window.attributes
            lp.gravity = Gravity.TOP or Gravity.START
            if (spec.calibration) {
                lp.width = WindowManager.LayoutParams.MATCH_PARENT
                lp.height = WindowManager.LayoutParams.MATCH_PARENT
                lp.x = 0
                lp.y = 0
                strip = null
                root.addView(
                    CalibrationView(this, spec.rect, "#$myDisplayId окно через ADB ${size.x}×${size.y}"),
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                )
            } else {
                lp.width = spec.rect.width
                lp.height = spec.rect.height
                lp.x = spec.rect.left
                lp.y = spec.rect.top
                strip = GradientStripView(this).also {
                    root.addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
            }
            window.attributes = lp
        }
        strip?.setStripColor(LiveState.stripColor)
    }

    private fun currentDisplayId(): Int =
        if (Build.VERSION.SDK_INT >= 30) {
            display?.displayId ?: Display.INVALID_DISPLAY
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.displayId
        }

    override fun onDestroy() {
        LiveState.removeListener(listener)
        if (LiveState.clusterActivityDisplay == myDisplayId) {
            LiveState.clusterActivityDisplay = null
            LiveState.changed()
        }
        super.onDestroy()
    }
}
