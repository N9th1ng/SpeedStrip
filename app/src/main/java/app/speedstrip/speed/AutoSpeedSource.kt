package app.speedstrip.speed

/**
 * Car speed when it is fresh, otherwise GPS. Both run at the same time, so switching is instant
 * (e.g. ADB not enabled yet, or the head unit lost the ADB connection).
 */
class AutoSpeedSource(
    private val car: SpeedSource,
    private val gps: SpeedSource,
) : SpeedSource {
    @Volatile private var lastCarAt = 0L
    @Volatile private var usingCar = false
    private var gpsStarted = false

    override val label: String
        get() = if (usingCar) "авто → ${car.label}" else if (gpsStarted) "авто → GPS" else "авто (ждёт автомобиль/GPS)"

    override fun start(onSpeed: (Float) -> Unit): Boolean {
        car.start { v ->
            lastCarAt = System.currentTimeMillis()
            usingCar = true
            onSpeed(v)
        }
        gpsStarted = gps.start { v ->
            if (System.currentTimeMillis() - lastCarAt > CAR_FRESH_MS) {
                usingCar = false
                onSpeed(v)
            }
        }
        return true
    }

    override fun stop() {
        car.stop()
        gps.stop()
    }

    companion object {
        private const val CAR_FRESH_MS = 2_000L
    }
}
