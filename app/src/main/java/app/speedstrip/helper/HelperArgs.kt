package app.speedstrip.helper

/** Which car signals the helper reads besides the speed. */
enum class HelperSignals {
    NONE,

    /** Only the two blind-spot levels (LCA left/right) for the cluster edges. */
    BSD,

    /** Every blind-spot related signal, for the diagnostic block. */
    ALL,
}

/**
 * Command line of [SpeedHelper]: `<periodMs> [speedFid] [--bsd | --signals] [--gear] [--navist]`.
 * `--gear` adds the gear selector and `--navist` the navigation-mode values (mini-map, tyre panel);
 * both combine with either blind-spot mode. Pure Kotlin (unit-tested).
 */
internal data class HelperArgs(
    val periodMs: Long,
    val forcedFid: Int?,
    val signals: HelperSignals,
    val gear: Boolean = false,
    val naviStatus: Boolean = false,
) {
    companion object {
        const val SIGNALS_FLAG = "--signals"
        const val BSD_FLAG = "--bsd"
        const val GEAR_FLAG = "--gear"
        const val NAVI_FLAG = "--navist"

        /** The command-line flag for [signals] ("" for none). */
        fun flag(signals: HelperSignals): String = when (signals) {
            HelperSignals.NONE -> ""
            HelperSignals.BSD -> BSD_FLAG
            HelperSignals.ALL -> SIGNALS_FLAG
        }

        /** Every flag of the command line, space separated. */
        fun flags(signals: HelperSignals, gear: Boolean, naviStatus: Boolean): String = listOfNotNull(
            flag(signals).takeIf { it.isNotEmpty() },
            GEAR_FLAG.takeIf { gear },
            NAVI_FLAG.takeIf { naviStatus },
        ).joinToString(" ")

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
                gear = GEAR_FLAG in rest,
                naviStatus = NAVI_FLAG in rest,
            )
        }
    }
}
