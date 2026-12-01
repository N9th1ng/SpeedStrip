package app.speedstrip.map

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.speedstrip.LiveState
import app.speedstrip.Prefs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Position fixes for the mini-map, delivered on the main thread: the GPS receiver once a second, or,
 * with [simulated], a point that starts at [Prefs.simLat]/[Prefs.simLon] and drives along
 * [Prefs.simBearing] at the simulated speed (test mode on a phone; it also feeds [Prefs.simGear]).
 * Separate from the GPS speed source, which may not be running at all.
 */
class LocationFeed(context: Context, private val prefs: Prefs, val simulated: Boolean, private val onFix: (MapFix) -> Unit) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager?
    var started = false
        private set

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            onFix(
                MapFix(
                    l.latitude, l.longitude,
                    if (l.hasBearing()) l.bearing else null,
                    if (l.hasSpeed()) l.speed else 0f,
                    l.elapsedRealtimeNanos,
                ),
            )
        }

        // Required on API < 30, where these methods are abstract.
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    private var simLat = 0.0
    private var simLon = 0.0
    private var simFrom = Pair(Double.NaN, Double.NaN)
    private val simTick = object : Runnable {
        override fun run() {
            val start = Pair(prefs.simLat, prefs.simLon)
            if (start != simFrom) { // a new start point was set from the PC
                simFrom = start
                simLat = start.first
                simLon = start.second
            }
            val speedMs = prefs.simulatedSpeed / 3.6f
            val gear = prefs.simGear
            val bearing = prefs.simBearing
            val rad = Math.toRadians(bearing.toDouble())
            val dist = speedMs * SIM_PERIOD_MS / 1000.0 * (if (gear == 2) -1 else 1)
            val p = GeoMath.offset(simLat, simLon, dist * sin(rad), dist * cos(rad))
            simLat = p.first
            simLon = p.second
            LiveState.gear.set(gear, SystemClock.elapsedRealtime())
            onFix(MapFix(simLat, simLon, bearing, speedMs, SystemClock.elapsedRealtimeNanos()))
            main.postDelayed(this, SIM_PERIOD_MS)
        }
    }

    /** False when there is no GPS or no permission for it yet. */
    fun start(): Boolean {
        if (started) return true
        if (simulated) {
            main.post(simTick)
            started = true
            return true
        }
        val manager = lm ?: return false
        if (appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        if (!manager.allProviders.contains(LocationManager.GPS_PROVIDER)) return false
        started = try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, listener, Looper.getMainLooper())
            true
        } catch (e: SecurityException) {
            false
        }
        return started
    }

    fun stop() {
        main.removeCallbacks(simTick)
        if (started && !simulated) lm?.removeUpdates(listener)
        started = false
    }

    companion object {
        private const val SIM_PERIOD_MS = 500L
    }
}
