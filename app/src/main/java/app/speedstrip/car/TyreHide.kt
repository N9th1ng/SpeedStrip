package app.speedstrip.car

/**
 * Hiding the cluster's tyre-pressure panel. While the car believes a navigation app is guiding
 * ("navigation status" open), the Han's cluster removes the tyre pressures on the left and leaves that
 * zone empty: the mini-map is drawn there. The status is one integer of BYD's `autoservice`, written
 * as the shell user (`service call autoservice 6 ...`, transaction 6 = setInt: device, fid, value).
 * The firmware drops the status after a few seconds, so it is written again whenever it falls.
 *
 * The numbers and values are facts from the BYDMate research (its "HUD method 2"). The helper looks the
 * fids up by name in the firmware first and falls back to these numbers.
 *
 * Checked on the Han (2026-12-01): the firmware has none of these names, but the status number works.
 * It read 4, a write of 2 removed the tyre panel at once, and the status then stayed 2 for the whole
 * minute it was watched: this car does not drop it. So the status is written by its fallback number
 * without asking; the three extra flags are not confirmed and still need the switch.
 * Pure Kotlin (unit-tested).
 */
object TyreHide {
    const val TX_SET_INT = 6
    const val NAVI_OPEN = 2
    const val NAVI_CLOSED = 4

    const val KEY_NAVI = "NAVI_ST"
    const val KEY_SCREEN = "NAVI_SCREEN"
    const val KEY_CAN = "CAN_NAVI"
    const val KEY_ISA = "ISA_MAP"

    /** The device numbers are used as they are: a guessed constant name could name another device. */
    private const val NO_DEVICE_CONST = ""

    /** One value of the car: [on] while the tyres are hidden; [off] afterwards (null = only "as found"). */
    class Flag(val def: BlindSpotSignals.Def, val on: Int, val off: Int?)

    /** The navigation status itself: the only flag written by default. */
    val NAVI = Flag(
        BlindSpotSignals.Def(
            KEY_NAVI, "Статус навигации", "Instrument", "INSTRUMENT_SEND_NAVI_STATUS",
            NO_DEVICE_CONST, 1007, 1138753594,
        ),
        on = NAVI_OPEN, off = NAVI_CLOSED,
    )

    /** Screen layout "navigation": stays in the car's settings, so it is restored to what it was. */
    val SCREEN = Flag(
        BlindSpotSignals.Def(
            KEY_SCREEN, "Раскладка экрана", "Setting", "SET_NAVI_SCREEN_STATUS",
            NO_DEVICE_CONST, 1023, 1276174357,
        ),
        on = 3, off = null,
    )
    val CAN_NAVI = Flag(
        BlindSpotSignals.Def(
            KEY_CAN, "CAN: навигация", "Statistic", "CAN_NAVI_STATUS",
            NO_DEVICE_CONST, 1014, 1083203624,
        ),
        on = 1, off = 0,
    )
    val ISA = Flag(
        BlindSpotSignals.Def(
            KEY_ISA, "ISA: карта", "Statistic", "STATISTICS_ISA_MAP_STATUS",
            NO_DEVICE_CONST, 1014, 1262485592,
        ),
        on = 1, off = 0,
    )

    val FLAGS: List<Flag> = listOf(NAVI, SCREEN, CAN_NAVI, ISA)
    val DEFS: List<BlindSpotSignals.Def> = FLAGS.map { it.def }

    fun flag(key: String): Flag? = FLAGS.firstOrNull { it.def.key == key }

    // ---- shell commands ----

    fun writeCommand(device: Int, fid: Int, value: Int): String =
        "service call autoservice $TX_SET_INT i32 $device i32 $fid i32 $value 2>&1"

    fun readCommand(device: Int, fid: Int): String =
        "service call autoservice ${BlindSpotSignals.TX_GET_INT} i32 $device i32 $fid 2>&1"

    /** What `service call` printed. */
    sealed interface Reply {
        /**
         * A reply parcel: its first two words. For a read these are 0 and the value. For a write the
         * first word is the result: the Han answered 1 to a write that worked (2026-12-01), other BYD
         * firmware answers 0 for "already so"; a negative number is a refusal.
         */
        data class Words(val status: Int, val value: Int?) : Reply {
            /** The car took the write. */
            val accepted: Boolean get() = status >= 0

            /** The value of a read, or null when the read failed. */
            val read: Int? get() = if (status == 0) value else null
        }

        /** No `autoservice` here (not a BYD head unit, e.g. the test phone). */
        data object NoService : Reply
        data class Bad(val text: String) : Reply
    }

    private val OFFSET = Regex("0x[0-9a-fA-F]+:")
    private val WORD = Regex("\\b[0-9a-fA-F]{8}\\b")

    /**
     * `Result: Parcel(00000000 00000002   '........')`, or the multi-line dump with `0x00000000:`
     * offsets. The text after a quote is the ASCII column and is ignored.
     */
    fun parseReply(out: String): Reply {
        if (out.contains("does not exist") || out.contains("not found", ignoreCase = true)) return Reply.NoService
        val at = out.indexOf("Parcel(")
        if (at < 0) return Reply.Bad(out.trim().take(120))
        val words = out.substring(at + "Parcel(".length).lineSequence().flatMap { line ->
            WORD.findAll(OFFSET.replace(line.substringBefore('\''), " ")).map { it.value.toLong(16).toInt() }
        }.toList()
        if (words.isEmpty()) return Reply.Bad(out.trim().take(120))
        return Reply.Words(words[0], words.getOrNull(1))
    }

    /** Short text of a reply for the diagnostics. */
    fun describe(reply: Reply): String = when (reply) {
        is Reply.Words -> (if (reply.accepted) "принято" else "отказ") +
            " (ответ ${reply.status}${reply.value?.let { " $it" } ?: ""})"
        Reply.NoService -> "службы autoservice нет"
        is Reply.Bad -> "непонятный ответ: ${reply.text}"
    }

    // ---- what to restore ----

    /** One value to write back when the tyres return. */
    data class Restore(val key: String, val device: Int, val fid: Int, val value: Int)

    fun encodeMarker(list: List<Restore>): String =
        list.joinToString(";") { "${it.key}:${it.device}:${it.fid}:${it.value}" }

    fun decodeMarker(text: String?): List<Restore> = text.orEmpty().split(';').mapNotNull { part ->
        val p = part.split(':')
        if (p.size != 4 || p[0].isBlank()) return@mapNotNull null
        Restore(p[0], p[1].toIntOrNull() ?: return@mapNotNull null, p[2].toIntOrNull() ?: return@mapNotNull null,
            p[3].toIntOrNull() ?: return@mapNotNull null)
    }

    /**
     * The value to put back for [flag] given what the car had before our first write ([asFound], null =
     * unknown). The navigation status always goes back to "closed". Null = cannot be restored, so the
     * flag must not be written at all.
     */
    fun restoreValue(flag: Flag, asFound: Int?): Int? = when {
        flag.def.key == KEY_NAVI -> NAVI_CLOSED
        asFound != null && asFound in 0..10 && asFound != flag.on -> asFound
        else -> flag.off
    }

    // ---- when to write ----

    enum class Step { IDLE, OPEN, RESTORE }

    /** A status that fell is written again no sooner than this. */
    const val REWRITE_MS = 1_000L
    /** While the status cannot be read back it is simply written this often. */
    const val BLIND_MS = 4_000L
    const val RESTORE_RETRY_MS = 2_000L
    /** This many writes in a row that the car did not take: stop trying until asked again. */
    const val MAX_REFUSED = 8

    /**
     * [want]: the tyres should be hidden now. [status]: the navigation status as last read (null =
     * cannot be read). [marker]: something of ours is still set in the car. [sinceWriteMs]: time since
     * our last write of any kind.
     */
    fun step(want: Boolean, marker: Boolean, status: Int?, sinceWriteMs: Long, refused: Int): Step = when {
        want && refused < MAX_REFUSED -> when {
            status == NAVI_OPEN -> Step.IDLE
            status != null -> if (sinceWriteMs >= REWRITE_MS) Step.OPEN else Step.IDLE
            else -> if (sinceWriteMs >= BLIND_MS) Step.OPEN else Step.IDLE
        }
        marker -> if (sinceWriteMs >= RESTORE_RETRY_MS) Step.RESTORE else Step.IDLE
        else -> Step.IDLE
    }
}
