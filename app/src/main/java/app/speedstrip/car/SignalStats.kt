package app.speedstrip.car

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the blind-spot diagnostic has seen: for each signal the current raw value, each distinct value
 * with how often it came up, the number of changes, and the latest changes overall.
 *
 * Values are text: a raw number, or "?<why>" when the read failed. Pure Kotlin (unit-tested).
 * [SignalLog] stores the lines from [defLine], [valueLine] and [sessionLine] in a file and rebuilds
 * the state after a restart with [replay].
 */
class SignalStats(private val maxRecent: Int = 300) {
    data class Def(
        val key: String,
        val label: String,
        val device: Int,
        val fid: Int,
        /** "firmware" = number taken from this car's firmware, "fallback" = number from other cars. */
        val how: String,
        /** One of the main signals ([BlindSpotSignals.CORE]) rather than an extra one found by name. */
        val core: Boolean,
    )

    /** One change. [key] null marks a helper start (car switched on or helper restarted). */
    data class Change(val atMs: Long, val key: String?, val from: String?, val to: String)

    private class Track(var def: Def) {
        var current: String? = null
        val seen = LinkedHashMap<String, Int>()
        var changes = 0
    }

    private val tracks = LinkedHashMap<String, Track>()
    private val recent = ArrayDeque<Change>()

    /** Returns true when the definition is new or differs from the known one. */
    @Synchronized
    fun onDef(def: Def): Boolean {
        val t = tracks[def.key]
        if (t == null) {
            tracks[def.key] = Track(def)
            return true
        }
        if (t.def == def) return false
        t.def = def
        return true
    }

    /**
     * Records [value] for [key]. Returns the change, or null when the value is the same as before.
     * The first value of a signal is its starting point: it is returned (to be stored) but neither
     * counted as a change nor listed among the recent changes.
     */
    @Synchronized
    fun onValue(key: String, value: String, atMs: Long): Change? {
        val t = tracks.getOrPut(key) { Track(Def(key, key, 0, 0, "?", core = false)) }
        if (t.current == value) return null
        val change = Change(atMs, key, t.current, value)
        if (t.current != null) {
            t.changes++
            push(change)
        }
        t.current = value
        t.seen[value] = (t.seen[value] ?: 0) + 1
        return change
    }

    @Synchronized
    fun onSession(atMs: Long): Change = Change(atMs, null, null, "").also { push(it) }

    /** Forgets the history but keeps the definitions, with the current values as the new start. */
    @Synchronized
    fun clear() {
        for (t in tracks.values) {
            t.seen.clear()
            t.current?.let { t.seen[it] = 1 }
            t.changes = 0
        }
        recent.clear()
    }

    /** Lines that rebuild the present state alone: the definitions and the current values. */
    @Synchronized
    fun snapshotLines(atMs: Long): List<String> =
        tracks.values.map { defLine(it.def) } +
            tracks.values.mapNotNull { t -> t.current?.let { valueLine(Change(atMs, t.def.key, null, it)) } }

    /** Applies one stored line; unknown or broken lines are skipped. */
    @Synchronized
    fun replay(line: String) {
        val p = line.split('\t')
        when (p.firstOrNull()) {
            "D" -> if (p.size >= 7) {
                onDef(Def(p[1], p[2], p[3].toIntOrNull() ?: 0, p[4].toIntOrNull() ?: 0, p[5], p[6] == "1"))
            }
            "V" -> if (p.size >= 4) p[1].toLongOrNull()?.let { onValue(p[2], p[3], it) }
            "S" -> if (p.size >= 2) p[1].toLongOrNull()?.let { onSession(it) }
        }
    }

    /**
     * One line per main signal, then the extra ones that changed at least once, then how many extra
     * ones stayed put. [meaning] explains the raw values that are known (turn signal, gear).
     */
    @Synchronized
    fun summary(meaning: (key: String, raw: Int) -> String?): String {
        if (tracks.isEmpty()) return ""
        val extras = tracks.values.filter { !it.def.core }
        val moved = extras.filter { it.changes > 0 }
        val lines = tracks.values.filter { it.def.core }.map { line(it, meaning) } + moved.map { line(it, meaning) }
        val quiet = extras.size - moved.size
        return (lines + listOfNotNull(if (quiet > 0) "Ещё $quiet доп. сигналов ADAS не менялись" else null))
            .joinToString("\n")
    }

    /** The latest [limit] changes, newest first, one per line. */
    @Synchronized
    fun recentText(limit: Int, meaning: (key: String, raw: Int) -> String?): String =
        recent.reversed().take(limit).joinToString("\n") { c ->
            val time = TIME.format(Date(c.atMs))
            val key = c.key
            if (key == null) {
                "$time  ── запуск помощника ──"
            } else {
                val label = tracks[key]?.def?.label ?: key
                val from = c.from?.let { show(key, it, meaning) + " → " }.orEmpty()
                "$time  $label: $from${show(key, c.to, meaning)}"
            }
        }

    private fun line(t: Track, meaning: (String, Int) -> String?): String = buildString {
        val d = t.def
        append(d.label.padEnd(LABEL_WIDTH)).append(' ')
        append("${d.device}/${d.fid}".padEnd(17))
        append(if (d.how == "firmware") "прошивка  " else "чужой №   ")
        append("сейчас ").append(show(d.key, t.current, meaning).padEnd(14))
        append("было: ").append(t.seen.entries.joinToString(", ") { "${show(d.key, it.key, meaning)} ×${it.value}" })
        if (t.changes > 0) append(";  смен ").append(t.changes)
    }

    private fun show(key: String, value: String?, meaning: (String, Int) -> String?): String {
        if (value == null) return "—"
        if (value.startsWith("?")) return "нет ответа (${value.drop(1)})"
        val raw = value.toIntOrNull() ?: return value
        return meaning(key, raw)?.let { "$raw ($it)" } ?: value
    }

    private fun push(c: Change) {
        recent.addLast(c)
        while (recent.size > maxRecent) recent.removeFirst()
    }

    companion object {
        private const val LABEL_WIDTH = 15
        private val TIME = SimpleDateFormat("dd.MM HH:mm:ss.SSS", Locale.US)

        fun defLine(d: Def): String =
            listOf("D", d.key, d.label, d.device, d.fid, d.how, if (d.core) "1" else "0").joinToString("\t")

        fun valueLine(c: Change): String = listOf("V", c.atMs, c.key, c.to).joinToString("\t")

        fun sessionLine(atMs: Long): String = "S\t$atMs"
    }
}
