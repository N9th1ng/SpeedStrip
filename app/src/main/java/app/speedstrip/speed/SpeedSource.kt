package app.speedstrip.speed

/** A provider of the current vehicle speed in km/h. */
interface SpeedSource {
    /** Short human-readable name shown in the settings screen. */
    val label: String

    /**
     * Starts delivering speed values to [onSpeed] (any thread).
     * Returns false when the source is not available on this device; then [stop] need not be called.
     */
    fun start(onSpeed: (Float) -> Unit): Boolean

    fun stop()
}
