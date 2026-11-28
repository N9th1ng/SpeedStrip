package app.speedstrip.car

/** A display as seen by the shell user in `dumpsys display` (sees private displays the app cannot). */
data class ShellDisplay(
    val id: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val ownerUid: Int,
    val flags: Set<String>,
) {
    /** A private display that belongs to an ordinary app (e.g. another projection tool). */
    val ownedByOtherApp: Boolean get() = "FLAG_PRIVATE" in flags && ownerUid >= FIRST_APP_UID

    companion object {
        const val FIRST_APP_UID = 10000
    }
}

/** Parses `dumpsys display` output (Android 9–13 formats). Pure Kotlin, unit-tested. */
object DumpsysDisplays {
    // Android 10: DisplayInfo{"<name>, displayId N", ...   Android 12: DisplayInfo{"<name>", displayId N", ...
    private val LOGICAL = Regex("""DisplayInfo\{"([^"]*)"?, displayId (\d+)""")
    private val REAL_SIZE = Regex("""\breal (\d+) x (\d+)""")
    private val DEVICE_NAME = Regex("""DisplayDeviceInfo\{"([^"]*)"""")
    private val DEVICE_SIZE = Regex("""(\d+) x (\d+)""")
    private val OWNER_UID = Regex("""\bowner \S+ \(uid (\d+)\)""")
    private val FLAG = Regex("""FLAG_[A-Z_]+""")

    fun parse(raw: String): List<ShellDisplay> {
        val deviceLines = HashMap<String, String>()
        raw.lineSequence().filter { it.contains("DisplayDeviceInfo{") }.forEach { line ->
            DEVICE_NAME.find(line)?.groupValues?.get(1)?.let { deviceLines.putIfAbsent(it, line) }
        }
        val seen = HashSet<Int>()
        val result = ArrayList<ShellDisplay>()
        raw.lineSequence().filter { it.contains("mBaseDisplayInfo=") }.forEach { line ->
            val m = LOGICAL.find(line) ?: return@forEach
            val name = m.groupValues[1]
            val id = m.groupValues[2].toIntOrNull() ?: return@forEach
            if (!seen.add(id)) return@forEach
            val device = deviceLines[name]
            val size = REAL_SIZE.find(line) ?: device?.let { DEVICE_SIZE.find(it) }
            val flags = FLAG.findAll(line).map { it.value }.toMutableSet()
            device?.let { d -> FLAG.findAll(d).forEach { flags += it.value } }
            result += ShellDisplay(
                id = id,
                name = name,
                width = size?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                height = size?.groupValues?.get(2)?.toIntOrNull() ?: 0,
                ownerUid = device?.let { OWNER_UID.find(it) }?.groupValues?.get(1)?.toIntOrNull() ?: -1,
                flags = flags,
            )
        }
        return result.sortedBy { it.id }
    }

    /** The cluster among the shell-visible displays; displays of other apps are skipped. */
    fun pickCluster(displays: List<ShellDisplay>): ShellDisplay? =
        ClusterPick.pick(displays.filterNot { it.ownedByOtherApp }, { it.id }, { it.name })
}
