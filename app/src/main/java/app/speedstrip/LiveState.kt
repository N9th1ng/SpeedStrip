package app.speedstrip

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import app.speedstrip.car.BlindSpotTracker
import app.speedstrip.car.BsdSides
import app.speedstrip.car.ShellDisplay
import app.speedstrip.navi.NaviHint
import java.util.concurrent.CopyOnWriteArraySet

/** In-process state shared by the service, the cluster activity and the settings screen. */
object LiveState {
    @Volatile var serviceRunning = false
    @Volatile var speedKmh: Float? = null
    @Volatile var sourceLabel: String = "—"
    @Volatile var outputLabel: String = "—"
    @Volatile var problem: String? = null

    /** Current strip color (ARGB), already chosen for the current speed. */
    @Volatile var stripColor: Int = Color.TRANSPARENT

    /** Display the strip activity should live on (null = activity output not used). */
    @Volatile var clusterActivityWanted: Int? = null
    /** Display the strip activity currently lives on (null = not running). */
    @Volatile var clusterActivityDisplay: Int? = null
    /** Where the last strip activity launch actually landed when it was the wrong display. */
    @Volatile var stripLandedOn: Int? = null
    /** Display that currently hosts the strip as an overlay window (null = none). */
    @Volatile var overlayDisplay: Int? = null
    /** This process switched the cluster projection mode on and has not switched it off yet. */
    @Volatile var projectionOnHere = false
    /** The service is waiting for the screen to come on (cold boot of a parked car). */
    @Volatile var dormant = false

    /** True when the strip is really up on a display other than the center screen. */
    fun stripOnCluster(): Boolean {
        val overlay = overlayDisplay
        if (overlay != null && overlay != 0) return true
        val wanted = clusterActivityWanted
        return wanted != null && wanted != 0 && clusterActivityDisplay == wanted
    }

    // Car (ADB) side
    @Volatile var carFid: Int? = null
    @Volatile var carNote: String = "—"
    @Volatile var carSpeedAt: Long = 0L
    @Volatile var shellDisplays: List<ShellDisplay> = emptyList()
    @Volatile var carInfo: String = ""
    /** ADB-related system settings of the head unit (see AdbSystemInfo), refreshed now and then. */
    @Volatile var adbSystem: String = ""

    // Blind spots (times are SystemClock.elapsedRealtime())
    /** Latest blind-spot levels from the speed helper (LCA left/right). */
    val blindSpot = BlindSpotTracker()
    /** Preview asked for on the settings screen, shown until [bsdPreviewUntil]. */
    @Volatile var bsdPreview: BsdSides? = null
    @Volatile var bsdPreviewUntil: Long = 0L

    // Navigator card (times are SystemClock.elapsedRealtime())
    /** Yandex Navigator's current hint, from its guidance notification; null = no route. */
    @Volatile var naviHint: NaviHint? = null
    /** Sample card asked for on the settings screen, shown until [naviPreviewUntil]. */
    @Volatile var naviPreview: NaviHint? = null
    @Volatile var naviPreviewUntil: Long = 0L

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    /** Notifies listeners on the main thread. */
    fun changed() {
        main.post { listeners.forEach { it() } }
    }

    fun resetService() {
        serviceRunning = false
        speedKmh = null
        sourceLabel = "—"
        outputLabel = "—"
        problem = null
        stripColor = Color.TRANSPARENT
        clusterActivityWanted = null
        overlayDisplay = null
        dormant = false
        changed()
    }
}
