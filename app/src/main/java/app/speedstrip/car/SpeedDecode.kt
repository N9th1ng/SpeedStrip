package app.speedstrip.car

/**
 * Constants and value decoding for BYD's `autoservice` binder (pure Kotlin, unit-tested).
 * Facts taken from the BYDMate research: device 1013 = BYDAutoSpeedDevice, transaction 7 = getFloat,
 * the value is an IEEE-754 float in km/h, and the speed feature id differs between firmwares.
 */
object SpeedDecode {
    const val DEVICE_SPEED = 1013
    const val TX_GET_FLOAT = 7

    /** Known values of BYDAutoFeatureIds SPEED_AUTO_SPEED (DiLink 4 / Yuan Pro, Leopard 3, Song Plus). */
    val KNOWN_SPEED_FIDS = intArrayOf(303038472, -1807745016, -1176502256)

    /** Raw 32-bit replies that mean "no data" rather than a value. */
    private val INT_SENTINELS = setOf(
        0x0000FFFF, // feature not linked to the CAN signal
        0x000FFFFF, // not initialised (20-bit)
        -10013,     // wrong transaction code
        -10011,     // wrong direction / not readable
    )

    const val MAX_KMH = 400f

    /** Decodes the raw reply bits into km/h, or null for sentinels and impossible values. */
    fun decode(bits: Int): Float? {
        if (bits in INT_SENTINELS) return null
        // Denormals (exponent bits zero, mantissa not) are small integer sentinels read as a float,
        // e.g. 0x0000FFFF would otherwise pass as "0 km/h". +0 and -0 stay a real standstill.
        if ((bits and 0x7F800000) == 0 && (bits and 0x007FFFFF) != 0) return null
        val v = Float.fromBits(bits)
        if (v.isNaN() || v.isInfinite() || v == -1.0f) return null
        if (v < -MAX_KMH || v > MAX_KMH) return null
        return v
    }

    /** Human-readable meaning of a raw reply the helper reported as NODATA (hex "0x...."). */
    fun reason(raw: String): String {
        val bits = raw.removePrefix("0x").toLongOrNull(16)?.toInt() ?: return raw
        return when (bits) {
            0x0000FFFF -> "параметр не связан с CAN (65535)"
            0x000FFFFF -> "не инициализировано"
            -10013 -> "неверный код запроса"
            -10011 -> "неверное направление"
            (-1.0f).toRawBits() -> "значение ещё не готово"
            else -> "служебное значение $raw"
        }
    }
}
