package app.speedstrip

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import app.speedstrip.car.BlindSpotTracker
import app.speedstrip.car.BsdSides
import app.speedstrip.car.GearTracker
import app.speedstrip.car.NaviFlagsTracker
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

    // Gear and the car's navigation mode (mini-map, tyre panel)
    /** The gear selector, from the speed helper (or the simulation). */
    val gear = GearTracker()
    /** The navigation-mode values of the car and where the firmware keeps them. */
    val naviFlags = NaviFlagsTracker()
    /** The tyre panel should be hidden right now (the navigation status is being held open). */
    @Volatile var tyresWanted = false
    /** What the last attempt to hide or restore the tyre panel did, for the settings screen. */
    @Volatile var tyreNote: String = "—"
    /** A test write from the settings screen is being watched until then: it is not undone before. */
    @Volatile var tyreProbeUntil: Long = 0L
    /** The settings screen asked to hold the tyre panel hidden until then, map or no map. */
    @Volatile var tyreHoldUntil: Long = 0L

    // Mini-map (times are SystemClock.elapsedRealtime())
    /** Show the map until then whatever the gear (the «show for 20 s» button). */
    @Volatile var mapPreviewUntil: Long = 0L
    /** What the map is doing, for the settings screen. */
    @Volatile var mapStatus: String = "—"

    /** Whether the map window is drawn by the graphics processor (null until its first frame). */
    @Volatile var mapAccelerated: Boolean? = null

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
