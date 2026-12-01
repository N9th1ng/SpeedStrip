package app.speedstrip.helper

import app.speedstrip.car.BlindSpotSignals
import java.lang.reflect.Modifier

/** Raw reply of one `autoservice` read: the 32-bit value, or why there is none. */
internal class RawReply(val bits: Int?, val why: String, val dead: Boolean = false)

/**
 * Reads the blind-spot signals ([BlindSpotSignals]) next to the speed and prints a line only when a
 * value changes:
 *   "SIGDEF <key> <device> <fid> <how>"  once per signal at start; how = firmware | fallback
 *   "SIG <key> <raw int>"                 a new value
 *   "SIG <key> ?<why>"                    the read failed (status=N, short-reply, ...)
 *   "SIGINFO <text>"                      diagnostics
 * The core signals are read on every tick; the extra ADAS fields found by name every [EXTRA_EVERY]
 * ticks; a signal that keeps failing only every [SLOW_EVERY] ticks. With [only] just those core
 * signals are read (no ADAS extras), e.g. [BSD_KEYS] for the cluster edges. The [more] signals (the
 * navigation-mode values) are always read, on every tick; their fid is looked up by name in every
 * nested class of the firmware catalog.
 */
internal class SignalPoller(
    private val only: Set<String>? = null,
    more: List<BlindSpotSignals.Def> = emptyList(),
    private val emit: (String) -> Unit,
) {
    private class Sig(val key: String, val device: Int, val fid: Int, val core: Boolean) {
        var last: String? = null
        var failures = 0
    }

    private val sigs = ArrayList<Sig>()

    init {
        val root = runCatching { Class.forName("android.hardware.bydauto.BYDAutoFeatureIds") }.getOrNull()
        val nested: Map<String, Class<*>> = root?.let { r ->
            runCatching { r.declaredClasses.associateBy { it.simpleName } }.getOrNull()
        } ?: emptyMap()
        val constants = runCatching { Class.forName("android.hardware.bydauto.BYDAutoConstants") }.getOrNull()
        fun device(name: String, fallback: Int) = constants?.let { SpeedHelper.staticInt(it, name) } ?: fallback

        for (d in BlindSpotSignals.CORE + more) {
            if (only != null && d.key !in only && d !in more) continue
            val fromFirmware = nested[d.cls]?.let { SpeedHelper.staticInt(it, d.field) }
                ?: if (d in more) nested.values.firstNotNullOfOrNull { SpeedHelper.staticInt(it, d.field) } else null
            add(
                d.key, device(d.deviceConst, d.fallbackDevice), fromFirmware ?: d.fallbackFid,
                if (fromFirmware != null) "firmware" else "fallback", core = true,
            )
        }
        val adas = nested[BlindSpotSignals.ADAS_CLASS]
        if (only != null) {
            // Just the requested signals: no extras, nothing to report.
        } else if (adas == null) {
            emit("SIGINFO в прошивке нет BYDAutoFeatureIds.Adas: читаются номера с других машин")
        } else {
            val adasDevice = device(BlindSpotSignals.ADAS_DEVICE_CONST, BlindSpotSignals.ADAS_DEVICE)
            val extras = runCatching { adas.declaredFields.toList() }.getOrDefault(emptyList())
                .filter {
                    Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType &&
                        BlindSpotSignals.isExtra(it.name)
                }
                .sortedBy { it.name }
                .take(BlindSpotSignals.MAX_EXTRAS)
            for (f in extras) {
                val fid = SpeedHelper.staticInt(adas, f.name) ?: continue
                add(f.name, adasDevice, fid, "firmware", core = false)
            }
            emit("SIGINFO читается ${sigs.count { it.core }} основных и ${sigs.count { !it.core }} доп. сигналов ADAS")
        }
    }

    private fun add(key: String, device: Int, fid: Int, how: String, core: Boolean) {
        sigs += Sig(key, device, fid, core)
        emit("SIGDEF $key $device $fid $how")
    }

    /** Lines that clear every signal; sent when reading stops mid-session, so no level stays lit. */
    fun stopLines(): List<String> = sigs.map { "SIG ${it.key} ?stopped" }

    /** Reads what is due on [tick]. Returns true when autoservice died (the caller reconnects). */
    fun poll(tick: Long, read: (tx: Int, device: Int, fid: Int) -> RawReply): Boolean {
        for (s in sigs) {
            if (!s.core && tick % EXTRA_EVERY != 0L) continue
            if (s.failures >= FAILURES_BEFORE_SLOW && tick % SLOW_EVERY != 0L) continue
            val r = read(BlindSpotSignals.TX_GET_INT, s.device, s.fid)
            if (r.dead) return true
            s.failures = if (r.bits == null) s.failures + 1 else 0
            val value = r.bits?.toString() ?: "?${r.why}"
            if (value != s.last) {
                s.last = value
                emit("SIG ${s.key} $value")
            }
        }
        return false
    }

    companion object {
        /** The two blind-spot levels the cluster edges need. */
        val BSD_KEYS = setOf("LCA_L", "LCA_R")

        const val EXTRA_EVERY = 5L
        const val FAILURES_BEFORE_SLOW = 25
        const val SLOW_EVERY = 25L
    }
}
