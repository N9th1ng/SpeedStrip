package app.speedstrip.speed

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import app.speedstrip.Prefs

/**
 * Test source: the speed is whatever is stored in [Prefs.simulatedSpeed].
 * It is changed by the slider in the settings screen or from the PC:
 *   adb shell am broadcast -a app.speedstrip.SIMULATE -n app.speedstrip/.SimulationReceiver --ei speed 63
 * The value is re-sent every second, like a real sensor, so the strip never goes stale.
 */
class SimulatedSpeedSource(private val prefs: Prefs) : SpeedSource {
    override val label = "симуляция"

    private val main = Handler(Looper.getMainLooper())
    private var callback: ((Float) -> Unit)? = null

    // Kept in a field: SharedPreferences holds listeners only weakly.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_SIM_SPEED) emit()
    }
    private val tick = object : Runnable {
        override fun run() {
            emit()
            main.postDelayed(this, 1_000L)
        }
    }

    private fun emit() {
        callback?.invoke(prefs.simulatedSpeed)
    }

    override fun start(onSpeed: (Float) -> Unit): Boolean {
        callback = onSpeed
        prefs.sp.registerOnSharedPreferenceChangeListener(listener)
        main.post(tick)
        return true
    }

    override fun stop() {
        prefs.sp.unregisterOnSharedPreferenceChangeListener(listener)
        main.removeCallbacks(tick)
        callback = null
    }
}
