package app.speedstrip.car

import android.content.Context
import android.util.Log
import java.io.File

/**
 * The blind-spot diagnostic ([SignalStats]) kept in a file in the app's private storage, so it
 * survives the car being switched off (the app is killed within a second then) and can be read
 * after the drive. Thread-safe: the speed reader thread writes, the settings screen reads.
 */
object SignalLog {
    private const val FILE_NAME = "blindspot-signals.log"
    private const val MAX_BYTES = 512L * 1024
    private const val KEEP_LINES = 4_000

    private val lock = Any()
    private var stats: SignalStats? = null
    private var appendsSinceCheck = 0

    fun stats(context: Context): SignalStats = synchronized(lock) {
        stats ?: SignalStats().also { s ->
            runCatching { file(context).takeIf { it.exists() }?.forEachLine { s.replay(it) } }
                .onFailure { Log.w("SpeedStrip", "blind-spot log not read: ${it.message}") }
            stats = s
        }
    }

    fun onDef(context: Context, def: SignalStats.Def) {
        synchronized(lock) {
            if (stats(context).onDef(def)) append(context, SignalStats.defLine(def))
        }
    }

    /** Returns true when the value changed (the screen should be refreshed). */
    fun onValue(context: Context, key: String, value: String): Boolean = synchronized(lock) {
        val change = stats(context).onValue(key, value, System.currentTimeMillis()) ?: return false
        append(context, SignalStats.valueLine(change))
        true
    }

    /** Marks a helper start in the list of changes. */
    fun onSession(context: Context) {
        synchronized(lock) {
            val c = stats(context).onSession(System.currentTimeMillis())
            append(context, SignalStats.sessionLine(c.atMs))
        }
    }

    /** Forgets the history; the current values stay as the new starting point. */
    fun clear(context: Context) {
        synchronized(lock) {
            val s = stats(context)
            s.clear()
            val lines = s.snapshotLines(System.currentTimeMillis())
            runCatching { file(context).writeText(lines.joinToString("") { it + "\n" }) }
        }
    }

    private fun append(context: Context, line: String) {
        val f = file(context)
        runCatching { f.appendText(line + "\n") }
        if (++appendsSinceCheck >= 200) {
            appendsSinceCheck = 0
            if (f.length() > MAX_BYTES) compact(f)
        }
    }

    /** Keeps the definitions and the newest lines; the oldest history is dropped. */
    private fun compact(f: File) {
        runCatching {
            val lines = f.readLines()
            val defs = lines.filter { it.startsWith("D\t") }
            val rest = lines.filterNot { it.startsWith("D\t") }.takeLast(KEEP_LINES)
            f.writeText((defs + rest).joinToString("") { it + "\n" })
        }
    }

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)
}
