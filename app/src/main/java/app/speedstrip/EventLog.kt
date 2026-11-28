package app.speedstrip

import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The last events (autostart, wake, ADB, projection, output) kept in the app itself:
 * logcat on DiLink rotates within minutes, so "the strip did not come up" must be readable later.
 */
object EventLog {
    private const val MAX_LINES = 30
    private val time = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)

    fun add(context: Context, text: String) {
        Log.i("SpeedStrip", text)
        val sp = Prefs(context).sp
        synchronized(this) {
            val old = sp.getString(Prefs.KEY_EVENT_LOG, "").orEmpty().lines().filter { it.isNotBlank() }
            if (old.lastOrNull()?.substringAfter("  ") == text) return // same as the last event
            val lines = old.takeLast(MAX_LINES - 1) + (time.format(Date()) + "  " + text)
            sp.edit().putString(Prefs.KEY_EVENT_LOG, lines.joinToString("\n")).apply()
        }
        LiveState.changed()
    }

    /** Newest first. */
    fun read(context: Context): String =
        Prefs(context).sp.getString(Prefs.KEY_EVENT_LOG, "").orEmpty().lines().reversed().joinToString("\n")
}
