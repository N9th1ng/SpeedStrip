package app.speedstrip.car

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.speedstrip.EventLog
import app.speedstrip.LiveState
import app.speedstrip.Prefs
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Keeps the car's navigation status open while [LiveState.tyresWanted] is set (see [TyreHide]) and
 * puts everything back afterwards. It runs on its own thread, apart from the service's ADB tick, so a
 * slow command there cannot leave the tyre panel hidden.
 *
 * Whatever is written is first recorded in [Prefs.tyreMarker] (synchronously): the car kills the app
 * within a second when it is switched off, and the next start then restores from the marker.
 * While nothing is wanted and no marker is left it sends nothing to the car at all.
 */
class TyreHolder(context: Context) {
    private val app = context.applicationContext
    private val prefs = Prefs(app)
    private val exec = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "tyres").apply { isDaemon = true }
    }
    private var lastWriteAt = 0L
    private var refused = 0
    private var hiddenLogged = false
    /** No `autoservice` on this device (a phone): nothing to do until the app restarts. */
    @Volatile private var unsupported = false

    fun start() {
        exec.scheduleWithFixedDelay({ safeRun() }, 500L, PERIOD_MS, TimeUnit.MILLISECONDS)
    }

    /** Called on the main thread whenever the wish changes; acts at once instead of at the next period. */
    fun setWanted(want: Boolean) {
        if (LiveState.tyresWanted == want) return
        LiveState.tyresWanted = want
        runCatching { exec.execute { safeRun() } }
    }

    /** Stops the thread. Anything still set in the car gets one last restore attempt of its own. */
    fun shutdown() {
        LiveState.tyresWanted = false
        exec.shutdownNow()
        if (prefs.tyreMarker != null) {
            Thread({ runCatching { restore("служба остановлена") } }, "tyres-restore").start()
        }
    }

    private fun safeRun() {
        try {
            run()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            Log.w(TAG, "tyres: ${e.message}")
            note("ошибка: " + CarAdb.describe(e))
        }
    }

    private fun run() {
        val want = LiveState.tyresWanted
        val marker = prefs.tyreMarker != null
        if (!want) {
            refused = 0
            hiddenLogged = false
            if (!marker) return
        }
        if (unsupported) return
        if (!prefs.useCarAdb) {
            note("нужен ADB машины")
            return
        }
        if (!CarAdb.isConnected && !CarAdb.mayAutoConnect()) return
        val now = SystemClock.elapsedRealtime()
        // A one-off test write from the settings screen: leave it alone while it is being watched.
        if (!want && now < LiveState.tyreProbeUntil) return
        val status = LiveState.naviFlags.value(TyreHide.KEY_NAVI, now)
        when (TyreHide.step(want, marker, status, now - lastWriteAt, refused)) {
            TyreHide.Step.OPEN -> open(status, now)
            TyreHide.Step.RESTORE -> restore("больше не нужно")
            TyreHide.Step.IDLE -> when {
                want && status == TyreHide.NAVI_OPEN -> {
                    refused = 0
                    note("статус навигации открыт, шины скрыты")
                    if (!hiddenLogged) {
                        hiddenLogged = true
                        EventLog.add(app, "шины: скрыты (статус навигации открыт)")
                    }
                }
                want && refused >= TyreHide.MAX_REFUSED ->
                    note("машина не принимает статус навигации (${TyreHide.MAX_REFUSED} попыток подряд)")
            }
        }
    }

    private fun open(status: Int?, now: Long) {
        val marker = TyreHide.decodeMarker(prefs.tyreMarker).toMutableList()
        val writes = ArrayList<Pair<NaviFlagsTracker.Where, Int>>()
        for (flag in TyreHide.FLAGS) {
            val key = flag.def.key
            val main = flag === TyreHide.NAVI
            if (!main && !prefs.tyreExtra(key)) continue
            val where = LiveState.naviFlags.where(key)
            if (where == null) {
                if (main) {
                    note("жду номера сигналов от помощника (нужен источник скорости из машины)")
                    return
                }
                continue
            }
            if (!where.fromFirmware && !prefs.tyreAllowFallback) {
                if (main) {
                    note("номер статуса не найден в прошивке: запись запрещена (можно разрешить в диагностике)")
                    return
                }
                continue
            }
            val current = LiveState.naviFlags.value(key, now)
            if (marker.none { it.key == key }) {
                // What the car had before our first write; a flag that cannot be put back is left alone.
                val back = TyreHide.restoreValue(flag, current) ?: continue
                marker += TyreHide.Restore(key, where.device, where.fid, back)
            }
            if (main || current != flag.on) writes += where to flag.on
        }
        prefs.tyreMarker = TyreHide.encodeMarker(marker) // saved before anything is written
        lastWriteAt = now
        var last: TyreHide.Reply = TyreHide.Reply.Bad("")
        for ((where, value) in writes) {
            last = TyreHide.parseReply(CarAdb.shell(app, TyreHide.writeCommand(where.device, where.fid, value)))
            if (last == TyreHide.Reply.NoService) {
                unsupported = true
                prefs.tyreMarker = null
                note("службы autoservice нет: это не головное устройство BYD")
                return
            }
        }
        if (status != null) refused++ // readable, and still not open after our earlier writes
        note("статус навигации записан: " + TyreHide.describe(last))
    }

    private fun restore(reason: String) {
        val marker = TyreHide.decodeMarker(prefs.tyreMarker)
        lastWriteAt = SystemClock.elapsedRealtime()
        var ok = true
        for (r in marker) {
            when (val reply = TyreHide.parseReply(CarAdb.shell(app, TyreHide.writeCommand(r.device, r.fid, r.value)))) {
                is TyreHide.Reply.Words -> if (!reply.accepted) ok = false
                is TyreHide.Reply.Bad -> ok = false
                TyreHide.Reply.NoService -> unsupported = true // nothing can be set here
            }
        }
        if (ok) {
            prefs.tyreMarker = null
            EventLog.add(app, "шины: возвращены ($reason)")
            note("шины возвращены")
        } else {
            note("не удалось вернуть значения машины, повтор через ${TyreHide.RESTORE_RETRY_MS / 1000} с")
        }
    }

    private fun note(text: String) {
        if (text == LiveState.tyreNote) return
        LiveState.tyreNote = text
        LiveState.changed()
    }

    companion object {
        private const val TAG = "SpeedStrip"
        private const val PERIOD_MS = 500L

        /** How long a test write from the settings screen is left alone before it is undone. */
        const val PROBE_MS = 60_000L

        /**
         * Diagnostic: one write of the navigation status ([open] or closed), with the raw readings
         * before and after. An "open" is recorded in the marker and undone after [PROBE_MS], so the
         * user can watch how long the car keeps it by itself. Blocking: call off the main thread.
         */
        fun probe(context: Context, open: Boolean): String {
            val app = context.applicationContext
            val prefs = Prefs(app)
            val def = TyreHide.NAVI.def
            val where = LiveState.naviFlags.where(TyreHide.KEY_NAVI)
                ?: NaviFlagsTracker.Where(def.fallbackDevice, def.fallbackFid, fromFirmware = false)
            if (!where.fromFirmware && !prefs.tyreAllowFallback) {
                return "Номер статуса навигации не получен из прошивки (помощник не запущен или в прошивке его нет). " +
                    "Запись по запасному номеру ${where.device}/${where.fid} запрещена — включите " +
                    "«Разрешить запасные номера», если хотите попробовать."
            }
            fun read() = TyreHide.parseReply(CarAdb.shell(app, TyreHide.readCommand(where.device, where.fid)))
            fun show(r: TyreHide.Reply) = when (r) {
                is TyreHide.Reply.Words -> if (r.accepted) "${r.value}" else "ошибка ${r.status}"
                else -> TyreHide.describe(r)
            }
            val before = read()
            if (before == TyreHide.Reply.NoService) return "Службы autoservice нет: это не головное устройство BYD."
            val value = if (open) TyreHide.NAVI_OPEN else TyreHide.NAVI_CLOSED
            if (open) {
                val marker = TyreHide.decodeMarker(prefs.tyreMarker)
                if (marker.none { it.key == TyreHide.KEY_NAVI }) {
                    prefs.tyreMarker = TyreHide.encodeMarker(
                        marker + TyreHide.Restore(TyreHide.KEY_NAVI, where.device, where.fid, TyreHide.NAVI_CLOSED),
                    )
                }
                LiveState.tyreProbeUntil = SystemClock.elapsedRealtime() + PROBE_MS
            } else {
                LiveState.tyreProbeUntil = 0L
            }
            val reply = TyreHide.parseReply(CarAdb.shell(app, TyreHide.writeCommand(where.device, where.fid, value)))
            Thread.sleep(400L)
            val after = read()
            EventLog.add(app, "шины: проверка, статус навигации ${show(before)} → запись $value → ${show(after)}")
            return "Статус навигации (${where.device}/${where.fid}, " +
                (if (where.fromFirmware) "номер из прошивки" else "запасной номер") + ")\n" +
                "до: ${show(before)}\nзапись $value: ${TyreHide.describe(reply)}\nпосле: ${show(after)}\n\n" +
                if (open) {
                    "Посмотрите на приборку: пропали ли шины. Значение внизу блока обновляется само — видно, " +
                        "через сколько секунд машина сбросит статус. Через ${PROBE_MS / 1000} с приложение закроет его само."
                } else {
                    "Шины должны вернуться."
                }
        }
    }
}
