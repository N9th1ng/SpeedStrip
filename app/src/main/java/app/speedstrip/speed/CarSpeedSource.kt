package app.speedstrip.speed

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.speedstrip.EventLog
import app.speedstrip.LiveState
import app.speedstrip.car.AdbLink
import app.speedstrip.car.BlindSpotSignals
import app.speedstrip.car.CarAdb
import app.speedstrip.car.SignalLog
import app.speedstrip.car.SignalStats
import app.speedstrip.car.SpeedDecode
import app.speedstrip.helper.HelperArgs
import app.speedstrip.helper.HelperSignals
import app.speedstrip.helper.SpeedHelper
import kotlin.math.abs

/**
 * Vehicle speed straight from BYD's autoservice. Starts [SpeedHelper] on the head unit as the shell
 * user over [CarAdb] and parses its output. Reconnects with back-off while running, and a watchdog
 * restarts the helper when its stream goes silent (a stalled socket must not freeze the strip color).
 * With [signals] the helper also reports blind-spot signals: the LCA levels feed
 * [LiveState.blindSpot] (cluster edges), and with [logSignals] every value also goes to [SignalLog].
 */
class CarSpeedSource(
    context: Context,
    private val forcedFid: Int?,
    private val signals: HelperSignals = HelperSignals.NONE,
    private val logSignals: Boolean = false,
    /** Also read the gear selector and the navigation-mode values (mini-map, tyre panel). */
    private val carState: Boolean = false,
) : SpeedSource {
    private val appContext = context.applicationContext

    override val label: String
        get() = "автомобиль" + (LiveState.carFid?.let { " (fid $it)" } ?: "")

    @Volatile private var running = false
    @Volatile private var stream: AdbLink.ShellStream? = null
    @Volatile private var lastLineAt = 0L
    @Volatile private var noAutoservice = false
    private var thread: Thread? = null
    private var watchdog: Thread? = null

    override fun start(onSpeed: (Float) -> Unit): Boolean {
        running = true
        thread = Thread({ loop(onSpeed) }, "car-speed").apply {
            isDaemon = true
            start()
        }
        watchdog = Thread({ watch() }, "car-speed-watchdog").apply {
            isDaemon = true
            start()
        }
        return true
    }

    override fun stop() {
        running = false
        LiveState.blindSpot.reset()
        LiveState.changed()
        runCatching { stream?.close() }
        thread?.interrupt()
        watchdog?.interrupt()
        thread = null
        watchdog = null
    }

    private fun loop(onSpeed: (Float) -> Unit) {
        var backoffMs = 2_000L
        while (running) {
            try {
                if (!CarAdb.isConnected && !CarAdb.mayAutoConnect()) {
                    // Paused after a refused/unanswered "Allow debugging": wait for a tap or screen-on.
                    Thread.sleep(2_000L)
                    continue
                }
                val s = CarAdb.openShellStream(appContext, helperCommand())
                stream = s
                lastLineAt = SystemClock.elapsedRealtime()
                note("помощник запущен")
                if (logSignals) SignalLog.onSession(appContext)
                // A new helper starts dark: levels from the previous session must not come back.
                LiveState.blindSpot.reset()
                LiveState.changed()
                while (running) {
                    val line = s.readLine() ?: break
                    if (!running) break // stop() already reset the levels; do not revive them
                    lastLineAt = SystemClock.elapsedRealtime()
                    LiveState.blindSpot.onLine(lastLineAt)
                    LiveState.gear.onLine(lastLineAt)
                    LiveState.naviFlags.onLine(lastLineAt)
                    if (handle(line.trim(), onSpeed)) backoffMs = 2_000L
                }
                if (running) note("помощник остановился")
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                if (!running) break
                note(CarAdb.describe(e))
            } finally {
                runCatching { stream?.close() }
                stream = null
            }
            if (!running) break
            // No autoservice at all (not a BYD head unit, e.g. a test phone): no point retrying often.
            val wait = if (noAutoservice) 60_000L else backoffMs
            try {
                Thread.sleep(wait)
            } catch (e: InterruptedException) {
                break
            }
            backoffMs = (backoffMs * 2).coerceAtMost(10_000L)
        }
    }

    /** Closes a silent stream (the helper writes a line at least every second), forcing a restart. */
    private fun watch() {
        while (running) {
            try {
                Thread.sleep(1_000L)
            } catch (e: InterruptedException) {
                return
            }
            val s = stream ?: continue
            if (SystemClock.elapsedRealtime() - lastLineAt > SILENCE_MS) {
                note("помощник молчит ${SILENCE_MS / 1000} с — перезапуск")
                runCatching { s.close() }
            }
        }
    }

    private fun helperCommand(): String {
        val apk = appContext.applicationInfo.sourceDir
        // Kill a leftover copy first (matched by its exact process name), then start a fresh one.
        return "p=\$(pidof $PROCESS_NAME) && kill \$p 2>/dev/null; " +
            "export CLASSPATH='$apk'; exec app_process /system/bin --nice-name=$PROCESS_NAME " +
            "${SpeedHelper::class.java.name} $PERIOD_MS ${forcedFid ?: ""} ${HelperArgs.flags(signals, gear = carState, naviStatus = carState)}"
    }

    /** Returns true for a valid reading. */
    private fun handle(line: String, onSpeed: (Float) -> Unit): Boolean {
        val parts = line.split(' ', limit = 3)
        when (parts[0]) {
            "SPEED" -> {
                val v = parts.getOrNull(1)?.toFloatOrNull() ?: return false
                LiveState.carSpeedAt = System.currentTimeMillis()
                onSpeed(abs(v))
                return true
            }
            "FID" -> {
                LiveState.carFid = parts.getOrNull(1)?.toIntOrNull()
                val how = when (parts.getOrNull(2)) {
                    "reflection" -> "из прошивки"
                    "forced" -> "задан вручную"
                    "reflection-ambiguous" -> "в прошивке несколько значений, выбран по ответу"
                    "probe" -> "подобран перебором — не проверен, сверь скорость со спидометром"
                    else -> parts.getOrNull(2) ?: "?"
                }
                note("fid скорости ${parts.getOrNull(1)} ($how)")
            }
            "NODATA" -> {
                val why = parts.getOrNull(1).orEmpty()
                val text = if (why.startsWith("0x")) SpeedDecode.reason(why) else why
                if (System.currentTimeMillis() - LiveState.carSpeedAt > 3_000L) {
                    note("машина не отдаёт скорость: $text")
                }
            }
            "SIGDEF" -> {
                // SIGDEF <key> <device> <fid> <how>
                val p = line.split(' ')
                val key = p.getOrNull(1) ?: return false
                LiveState.naviFlags.onDef(
                    key, p.getOrNull(2)?.toIntOrNull() ?: 0, p.getOrNull(3)?.toIntOrNull() ?: 0, p.getOrNull(4) ?: "?",
                )
                if (!logSignals) return false
                SignalLog.onDef(
                    appContext,
                    SignalStats.Def(
                        key = key,
                        label = BlindSpotSignals.label(key),
                        device = p.getOrNull(2)?.toIntOrNull() ?: 0,
                        fid = p.getOrNull(3)?.toIntOrNull() ?: 0,
                        how = p.getOrNull(4) ?: "?",
                        core = BlindSpotSignals.CORE.any { it.key == key },
                    ),
                )
            }
            "SIG" -> {
                val key = parts.getOrNull(1) ?: return false
                val value = parts.getOrNull(2)?.trim().orEmpty()
                if (value.isEmpty()) return false
                val edgesChanged = LiveState.blindSpot.onSignal(key, value)
                val now = SystemClock.elapsedRealtime()
                val gearChanged = LiveState.gear.onSignal(key, value, now)
                val naviChanged = LiveState.naviFlags.onSignal(key, value, now, holding = LiveState.tyresWanted)
                val logged = logSignals && SignalLog.onValue(appContext, key, value)
                if (edgesChanged || gearChanged || naviChanged || logged) LiveState.changed()
            }
            "SIGINFO" -> EventLog.add(appContext, "Слепые зоны: " + line.removePrefix("SIGINFO").trim())
            "INFO" -> note(line.removePrefix("INFO").trim())
            "ERR" -> {
                if (line.contains("autoservice not found")) noAutoservice = true
                note(line.removePrefix("ERR").trim())
            }
        }
        return false
    }

    private fun note(text: String) {
        if (text != LiveState.carNote) Log.i("SpeedStrip", "car speed: $text")
        LiveState.carNote = text
        LiveState.changed()
    }

    companion object {
        const val PERIOD_MS = 200
        const val PROCESS_NAME = "speedstrip_helper"
        private const val SILENCE_MS = 3_000L
    }
}
