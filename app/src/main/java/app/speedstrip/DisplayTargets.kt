package app.speedstrip

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display
import app.speedstrip.car.ClusterPick

/** Displays visible to the app itself (BYD's private cluster display may be missing here). */
object DisplayTargets {

    fun all(context: Context): List<Display> =
        displayManager(context).displays.sortedBy { it.displayId }

    fun byId(context: Context, id: Int): Display? = displayManager(context).getDisplay(id)

    fun byName(context: Context, name: String): Display? = all(context).firstOrNull { it.name == name }

    /**
     * The cluster among app-visible displays (see [ClusterPick]); if no name matches, the first
     * secondary display (e.g. the phone's simulated display while testing). Never the main display.
     */
    fun autoCluster(context: Context): Display? {
        val displays = all(context)
        return ClusterPick.pick(displays, { it.displayId }, { it.name })
            ?: displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
    }

    fun size(display: Display): Point = Point().also {
        @Suppress("DEPRECATION")
        display.getRealSize(it)
    }

    fun describe(display: Display): String {
        val s = size(display)
        val main = if (display.displayId == Display.DEFAULT_DISPLAY) ", главный" else ""
        return "#${display.displayId} «${display.name}» ${s.x}×${s.y}$main"
    }

    private fun displayManager(context: Context) =
        context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
}
