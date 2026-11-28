package app.speedstrip.car

import android.content.Context
import app.speedstrip.EventLog
import app.speedstrip.LiveState
import app.speedstrip.Prefs
import java.io.File
import java.io.IOException

/**
 * The head unit's own adbd (127.0.0.1:5555, "wireless ADB" switched on in the car), reached with
 * [AdbLink]. Commands run as the shell user, which may read the vehicle speed, see the private
 * cluster display and grant app-ops. The very first connection makes the head unit ask
 * "Allow USB debugging?" — the user ticks "Always allow" and taps Allow.
 *
 * One shared link carries short commands; a long-lived stream (the speed helper) gets a link of its
 * own. Handshakes are serialized, so at most one "Allow" prompt is pending at a time.
 * All calls block: use them off the main thread.
 */
object CarAdb {
    const val HOST = "127.0.0.1"
    const val PORT = 5555
    /** How long the user has to answer the "Allow USB debugging" prompt. */
    private const val PROMPT_TIMEOUT_MS = 60_000
    /** The speed helper writes a line every 0.2–1 s; silence this long means the stream is dead. */
    private const val STREAM_READ_TIMEOUT_MS = 15_000

    enum class State { IDLE, CONNECTING, CONNECTED, PORT_CLOSED, WAITING_AUTH, AUTH_REJECTED, ERROR }

    private val lock = Any()
    @Volatile private var link: AdbLink? = null
    /** Link for the speed helper's stream, reused across helper restarts (no new handshake each time). */
    @Volatile private var streamLink: AdbLink? = null
    @Volatile private var keys: AdbKeys? = null
    /** False after a refused or unanswered prompt: automatic retries wait for a tap or screen-on. */
    @Volatile private var autoRetry = true

    @Volatile var state: State = State.IDLE
        private set
    @Volatile var status: String = "не подключено"
        private set

    val isConnected: Boolean get() = link?.isClosed == false

    /** Whether background code (service tick, speed helper) may try to open a new connection. */
    fun mayAutoConnect(): Boolean = autoRetry

    /** Called on a user tap or when the screen comes on. */
    fun allowAutoRetry() {
        autoRetry = true
    }

    /**
     * The shared, authorized command link (connects and authenticates if needed). A user tap always
     * starts a fresh handshake, so a one-time "Allow" can be answered again with "Always allow".
     */
    @Throws(IOException::class)
    fun connection(context: Context, userInitiated: Boolean = false): AdbLink {
        if (!userInitiated) link?.takeIf { !it.isClosed }?.let { return it }
        synchronized(lock) {
            if (userInitiated) {
                autoRetry = true
                link?.close()
                streamLink?.close()
                link = null
                streamLink = null
            }
            link?.takeIf { !it.isClosed }?.let { return it }
            if (!autoRetry) throw IOException("автоподключение приостановлено: $status")
            val l = handshake(context, quiet = false, allowPrompt = true)
            link = l
            return l
        }
    }

    /** Runs a shell command on the shared link and returns its output. */
    @Throws(IOException::class)
    fun shell(context: Context, command: String): String {
        val l = connection(context)
        return try {
            l.exec(command)
        } catch (e: IOException) {
            drop(l, e)
            throw e
        }
    }

    /**
     * Starts a long-lived shell command on the stream link and returns its line reader. The link is
     * reused for the next command once this one has ended. It never raises an "Allow" dialog itself:
     * the command link does that, and an untrusted key here means the permission was one-time.
     */
    @Throws(IOException::class)
    fun openShellStream(context: Context, command: String): AdbLink.ShellStream {
        connection(context) // authorizes the key first (the prompt, if any, happens there)
        val l = synchronized(lock) {
            streamLink?.takeIf { !it.isClosed }
                ?: handshake(context, quiet = true, allowPrompt = false).also { streamLink = it }
        }
        return try {
            l.openStream(command, STREAM_READ_TIMEOUT_MS)
        } catch (e: IOException) {
            l.close()
            throw e
        }
    }

    /** Drops [failed] after an error; a newer link made meanwhile is left alone. */
    fun drop(failed: AdbLink?, reason: Throwable?) {
        synchronized(lock) {
            if (failed != null && failed === streamLink) {
                streamLink?.close()
                streamLink = null
                return
            }
            if (failed != null && link !== failed) return
            link?.close()
            link = null
            setState(State.IDLE, reason?.let { "соединение потеряно: ${it.message}" } ?: "отключено")
        }
    }

    /** Must be called with [lock] held. [quiet] = an extra link: no state change or log on success. */
    private fun handshake(context: Context, quiet: Boolean, allowPrompt: Boolean): AdbLink {
        if (!quiet) setState(State.CONNECTING, "подключение к ADB машины…")
        try {
            val l = AdbLink.connect(
                keys(context), HOST, PORT, PROMPT_TIMEOUT_MS, allowPrompt = allowPrompt,
            ) { step ->
                setState(State.CONNECTING, "$step (отметьте «Всегда» и нажмите «Разрешить»)")
                EventLog.add(context, "ADB: $step")
                val system = AdbSystemInfo.read(context)
                LiveState.adbSystem = system.summary()
                if (system.promptBlocked) {
                    EventLog.add(context, "ADB: ⚠ окно не появится: ${AdbSystemInfo.PROMPT_BLOCKED_HINT}")
                }
            }
            val prefs = Prefs(context)
            if (!prefs.adbEverWorked) prefs.adbEverWorked = true
            if (!quiet) {
                setState(State.CONNECTED, "подключено")
                EventLog.add(context, "ADB: подключено")
            }
            return l
        } catch (e: IOException) {
            val (st, text) = classify(context, e)
            // Do not keep re-asking: a refused or unanswered prompt pauses background retries.
            if (st == State.AUTH_REJECTED || st == State.WAITING_AUTH) autoRetry = false
            if (text != status) EventLog.add(context, "ADB: $text")
            setState(st, text)
            throw e
        }
    }

    private fun classify(context: Context, e: IOException): Pair<State, String> {
        val failure = e as? AdbFailure ?: return State.ERROR to "ошибка ADB: ${e.javaClass.simpleName}: ${e.message}"
        return when (failure.kind) {
            AdbFailure.Kind.PORT_CLOSED -> State.PORT_CLOSED to
                if (Prefs(context).adbEverWorked) {
                    "ADB машины выключился (так бывает после перезагрузки на новых прошивках). " +
                        "Включите снова «Wireless adb debug switch»: ${AdbSystemInfo.SWITCHES_PATH}"
                } else {
                    "ADB машины выключен (порт $PORT закрыт). Включите беспроводную отладку ADB"
                }
            AdbFailure.Kind.NO_HELLO -> State.ERROR to "${failure.message}. Возможно, на порту $PORT не adbd"
            AdbFailure.Kind.TLS_REQUIRED -> State.ERROR to
                "${failure.message}: такой режим приложение пока не поддерживает"
            AdbFailure.Kind.PROMPT_TIMEOUT -> State.WAITING_AUTH to
                if (AdbSystemInfo.read(context).promptBlocked) {
                    "окно «Разрешить отладку» не появилось: ${AdbSystemInfo.PROMPT_BLOCKED_HINT}"
                } else {
                    "${failure.message}. Нажмите «Подключить ADB» и подтвердите запрос (отметьте «Всегда»)"
                }
            AdbFailure.Kind.REJECTED -> State.AUTH_REJECTED to
                "${failure.message}. Нажмите «Подключить ADB», отметьте «Всегда» и нажмите «Разрешить»"
            AdbFailure.Kind.NOT_TRUSTED -> State.WAITING_AUTH to
                "отладка разрешена только разово (без «Всегда»): после каждого включения машины пришлось бы " +
                    "разрешать заново. Нажмите «Подключить ADB», отметьте «Всегда разрешать» и нажмите «Разрешить»"
            AdbFailure.Kind.PROTOCOL -> State.ERROR to "ошибка ADB: ${failure.message}"
        }
    }

    /** Short user-facing text for any exception thrown by the calls above. */
    fun describe(e: Throwable): String = when {
        e.message?.startsWith("автоподключение приостановлено") == true -> e.message!!
        e is AdbFailure && state != State.CONNECTED -> status
        else -> "ошибка ADB: ${e.javaClass.simpleName}: ${e.message}"
    }

    private fun setState(st: State, text: String) {
        state = st
        status = text
        LiveState.changed()
    }

    private fun keys(context: Context): AdbKeys =
        keys ?: AdbKeys.loadOrCreate(File(context.filesDir, "adb")).also { keys = it }
}
