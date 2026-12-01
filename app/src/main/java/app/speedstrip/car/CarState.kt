package app.speedstrip.car

/** The selector position as far as the mini-map cares. */
enum class Gear { PARK, MOVING, UNKNOWN }

/** Raw values that mean "no data" for any integer signal. */
internal fun signalInt(value: String?): Int? {
    val v = value?.trim()?.toIntOrNull() ?: return null
    return if (v == 0xFFFF || v == 0xFFFFF || v == -10011 || v == -10013) null else v
}

/**
 * The gear from the helper's GEAR signal (checked on the Han: 1 P, 2 R, 3 N, 4 D). The helper prints
 * a value only when it changes, so the last one stays valid while the helper keeps talking, and for
 * [keepMs] after it went quiet: the helper is restarted now and then, and the map must not blink off
 * each time. Written by the speed reader thread, read on the main thread. Times are elapsedRealtime.
 */
class GearTracker(private val keepMs: Long = KEEP_MS) {
    @Volatile private var raw: Int? = null
    @Volatile private var aliveAt = 0L

    /** Any line from the helper while a gear is known: the value is still fresh. */
    fun onLine(nowMs: Long) {
        if (raw != null) aliveAt = nowMs
    }

    /** Returns true when the gear changed. */
    fun onSignal(key: String, value: String, nowMs: Long): Boolean {
        if (key != KEY) return false
        val v = signalInt(value)
        val changed = v != raw
        raw = v
        if (v != null) aliveAt = nowMs
        return changed
    }

    /** A gear given directly (simulation). */
    fun set(value: Int?, nowMs: Long) {
        raw = value
        aliveAt = nowMs
    }

    fun rawValue(nowMs: Long): Int? = raw?.takeIf { nowMs - aliveAt <= keepMs }

    fun current(nowMs: Long): Gear = when (rawValue(nowMs)) {
        1 -> Gear.PARK
        2, 3, 4 -> Gear.MOVING
        else -> Gear.UNKNOWN
    }

    fun isReverse(nowMs: Long): Boolean = rawValue(nowMs) == 2

    companion object {
        const val KEY = "GEAR"
        const val KEEP_MS = 20_000L
    }
}

/**
 * The navigation-mode values of the car ([TyreHide.FLAGS]) as the helper reports them, and where the
 * firmware keeps them. Unlike the gear these go stale quickly: a write decision must not rest on an
 * old reading. It also counts how often the car dropped the status while we were holding it.
 */
class NaviFlagsTracker(private val staleAfterMs: Long = STALE_MS) {
    data class Where(val device: Int, val fid: Int, val fromFirmware: Boolean)

    private val values = HashMap<String, Int?>()
    private val where = HashMap<String, Where>()
    @Volatile private var aliveAt = 0L
    private var openSince = 0L

    /** Times the car closed the status by itself while it was held, in this run. */
    @Volatile var drops = 0
        private set
    /** How long the status had been open before the last such drop, ms. */
    @Volatile var lastHeldMs = 0L
        private set

    fun onLine(nowMs: Long) {
        aliveAt = nowMs
    }

    @Synchronized
    fun onDef(key: String, device: Int, fid: Int, how: String) {
        if (TyreHide.flag(key) != null) where[key] = Where(device, fid, how == "firmware")
    }

    /** [holding]: we want the status open right now. Returns true when a value changed. */
    @Synchronized
    fun onSignal(key: String, value: String, nowMs: Long, holding: Boolean): Boolean {
        if (TyreHide.flag(key) == null) return false
        val v = signalInt(value)
        val old = values[key]
        if (key == TyreHide.KEY_NAVI) {
            if (v == TyreHide.NAVI_OPEN && old != TyreHide.NAVI_OPEN) openSince = nowMs
            if (old == TyreHide.NAVI_OPEN && v != TyreHide.NAVI_OPEN && holding) {
                drops++
                lastHeldMs = nowMs - openSince
            }
        }
        values[key] = v
        return v != old
    }

    /** The last value of [key], or null when it cannot be read or the helper is silent. */
    @Synchronized
    fun value(key: String, nowMs: Long): Int? = if (nowMs - aliveAt > staleAfterMs) null else values[key]

    @Synchronized
    fun where(key: String): Where? = where[key]

    companion object {
        const val STALE_MS = 3_000L
    }
}
