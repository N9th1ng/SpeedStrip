package app.speedstrip.navi

/**
 * One captured state of a navigator notification, flattened to "name: value" lines ([NaviCapture]).
 * [key] tells the notifications of one app apart (id and tag).
 */
data class NaviRecord(val pkg: String, val key: String, val fields: List<String>)

/**
 * The navigator-hints diagnostic: what the navigator notifications show now, and a log of their
 * changes. The first state of a notification is logged in full, later ones only with the lines that
 * changed; a field that disappeared is shown as "name: —". Blocks never contain blank lines (the log
 * file separates them with one). Pure Kotlin (unit-tested).
 */
class NaviHistory(private val maxBlocks: Int = MAX_BLOCKS) {
    private val shown = LinkedHashMap<String, NaviRecord>()
    private val blocks = ArrayDeque<String>() // oldest first

    /** Grows on every change, so a screen can skip redrawing when nothing happened. */
    var version = 0
        private set

    /** Returns the block to append to the log, or null when this notification shows the same as before. */
    fun onPosted(record: NaviRecord, time: String): String? {
        val id = idOf(record.pkg, record.key)
        val old = shown[id]
        if (old != null && old.fields == record.fields) return null
        shown[id] = record
        val head = "$time ${label(record.pkg)} #${record.key}"
        val block = if (old == null) {
            (listOf("$head (новое)") + record.fields.map { "  $it" }).joinToString("\n")
        } else {
            val added = record.fields.filter { it !in old.fields }
            val names = record.fields.map(::nameOf).toSet()
            val gone = old.fields.map(::nameOf).distinct().filter { it !in names }.map { "$it: —" }
            if (added.isEmpty() && gone.isEmpty()) {
                version++ // only the order changed: nothing worth a log line
                return null
            }
            (listOf(head) + (added + gone).map { "  $it" }).joinToString("\n")
        }
        add(block)
        return block
    }

    /** Returns the block to log, or null for a notification that was not shown. */
    fun onRemoved(pkg: String, key: String, time: String): String? {
        shown.remove(idOf(pkg, key)) ?: return null
        val block = "$time ${label(pkg)} #$key убрано"
        add(block)
        return block
    }

    /** Logged blocks, newest first. */
    fun recent(): List<String> = blocks.reversed()

    /** Every navigator notification shown now, in full. */
    fun currentText(): String = shown.values.joinToString("\n") { r ->
        (listOf("${label(r.pkg)} #${r.key}") + r.fields.map { "  $it" }).joinToString("\n")
    }

    /** Puts back blocks read from the log file (oldest first). */
    fun restore(saved: List<String>) {
        saved.forEach(::add)
    }

    fun clear() {
        shown.clear()
        blocks.clear()
        version++
    }

    private fun add(block: String) {
        blocks.addLast(block)
        while (blocks.size > maxBlocks) blocks.removeFirst()
        version++
    }

    companion object {
        const val MAX_BLOCKS = 80
        const val NAVIGATOR = "ru.yandex.yandexnavi"
        const val MAPS = "ru.yandex.yandexmaps"

        /** Navigator or Maps, including other builds of them (e.g. "ru.yandex.yandexnavi.inhouse"). */
        fun isNavigator(pkg: String): Boolean = pkg.startsWith(NAVIGATOR) || pkg.startsWith(MAPS)

        fun label(pkg: String): String = when {
            pkg.startsWith(NAVIGATOR) -> "Навигатор"
            pkg.startsWith(MAPS) -> "Карты"
            else -> pkg
        }

        /** "title: 300 м" -> "title". */
        fun nameOf(field: String): String = field.substringBefore(": ")

        private fun idOf(pkg: String, key: String) = "$pkg|$key"
    }
}
