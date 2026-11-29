package app.speedstrip.helper

/** Command line of [SpeedHelper]: `<periodMs> [speedFid] [--signals]`. Pure Kotlin (unit-tested). */
internal data class HelperArgs(val periodMs: Long, val forcedFid: Int?, val signals: Boolean) {
    companion object {
        /** Also read the blind-spot signals (see [SignalPoller]). */
        const val SIGNALS_FLAG = "--signals"

        fun parse(args: Array<String>): HelperArgs {
            val period = args.getOrNull(0)?.toLongOrNull()?.coerceIn(50L, 5_000L) ?: 200L
            val rest = args.drop(1)
            return HelperArgs(
                periodMs = period,
                forcedFid = rest.firstNotNullOfOrNull { it.toIntOrNull() },
                signals = SIGNALS_FLAG in rest,
            )
        }
    }
}
