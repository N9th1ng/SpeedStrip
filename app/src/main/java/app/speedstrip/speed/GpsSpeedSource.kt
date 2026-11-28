package app.speedstrip.speed

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper

/** Fallback source: speed from the GPS receiver (works on a phone and on the head unit). */
class GpsSpeedSource(context: Context) : SpeedSource {
    override val label = "GPS"

    private val appContext = context.applicationContext
    private val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager?
    private var callback: ((Float) -> Unit)? = null

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val kmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
            callback?.invoke(kmh)
        }

        // Required on API < 30, where these methods are abstract.
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    fun hasPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    override fun start(onSpeed: (Float) -> Unit): Boolean {
        val manager = lm ?: return false
        if (!hasPermission()) return false
        if (!manager.allProviders.contains(LocationManager.GPS_PROVIDER)) return false
        callback = onSpeed
        return try {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 500L, 0f, listener, Looper.getMainLooper()
            )
            true
        } catch (e: SecurityException) {
            callback = null
            false
        }
    }

    override fun stop() {
        lm?.removeUpdates(listener)
        callback = null
    }
}
