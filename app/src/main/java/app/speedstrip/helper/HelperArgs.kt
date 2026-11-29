package app.speedstrip.helper

/** Which car signals the helper reads besides the speed. */
enum class HelperSignals {
    NONE,

    /** Only the two blind-spot levels (LCA left/right) for the cluster edges. */
    BSD,

    /** Every blind-spot related signal, for the diagnostic block. */
    ALL,
}

/** Command line of [SpeedHelper]: `<periodMs> [speedFid] [--bsd | --signals]`. Pure Kotlin (unit-tested). */
internal data class HelperArgs(val periodMs: Long, val forcedFid: Int?, val signals: HelperSignals) {
    companion object {
        const val SIGNALS_FLAG = "--signals"
        const val BSD_FLAG = "--bsd"

        /** The command-line flag for [signals] ("" for none). */
        fun flag(signals: HelperSignals): String = when (signals) {
            HelperSignals.NONE -> ""
            HelperSignals.BSD -> BSD_FLAG
            HelperSignals.ALL -> SIGNALS_FLAG
        }

        fun parse(args: Array<String>): HelperArgs {
            val period = args.getOrNull(0)?.toLongOrNull()?.coerceIn(50L, 5_000L) ?: 200L
            val rest = args.drop(1)
            return HelperArgs(
                periodMs = period,
                forcedFid = rest.firstNotNullOfOrNull { it.toIntOrNull() },
                signals = when {
                    SIGNALS_FLAG in rest -> HelperSignals.ALL
                    BSD_FLAG in rest -> HelperSignals.BSD
                    else -> HelperSignals.NONE
                },
            )
        }
    }
}
