package app.speedstrip.car

/**
 * Blind-spot related signals of BYD's `autoservice`, read for the diagnostic block of the app.
 *
 * Field names are the firmware's own (nested classes of `BYDAutoFeatureIds`). The numbers are
 * fallbacks seen on other BYD cars in the BYDMate and Overdrive projects and are used only when the
 * firmware has no such field. What the values mean is not known yet: BYDMate reads the LCA warnings
 * as levels (2 = a car in the blind spot), Overdrive as counters that grow by one per warning.
 * The diagnostic therefore records raw values only. Pure Kotlin: the helper and the app share it.
 */
object BlindSpotSignals {
    /** `autoservice` transaction for getInt (getFloat is 7, see [SpeedDecode]). */
    const val TX_GET_INT = 5

    const val ADAS_CLASS = "Adas"
    const val ADAS_DEVICE_CONST = "BYDAUTO_DEVICE_ADAS"
    const val ADAS_DEVICE = 1038

    /** At most this many extra ADAS fields are picked up by name from the firmware. */
    const val MAX_EXTRAS = 40

    class Def(
        val key: String,
        val label: String,
        /** Nested class of BYDAutoFeatureIds that holds [field]. */
        val cls: String,
        val field: String,
        /** BYDAutoConstants field with the device id. */
        val deviceConst: String,
        val fallbackDevice: Int,
        val fallbackFid: Int,
    )

    val CORE: List<Def> = listOf(
        adas("LCA_L", "LCA слева", "ADAS_RIGHT_RADAR_LCA_WARNINGLEFT", 1098907664),
        adas("LCA_R", "LCA справа", "ADAS_RIGHT_RADAR_LCA_WARNINGRIGHT", 1098907666),
        adas("ALARM_L", "Тревога слева", "ADAS_FL_BLIND_SPOT_ALARM_ACTIVE_SIGNAL_STATUS", 1098907692),
        adas("ALARM_R", "Тревога справа", "ADAS_FR_BLIND_SPOT_ALARM_ACTIVE_SIGNAL_STATUS", 1098907694),
        adas("BSD", "BSD состояние", "ADAS_BSD_STATE", 1098907656),
        adas("HAS_BSD", "BSD есть", "ADAS_HAS_BSD", 1098907648),
        adas("RCTA_L", "RCTA слева", "ADAS_RIGHT_RADAR_RCTA_WARNINGLEFT", 1098907668),
        adas("RCTA_R", "RCTA справа", "ADAS_RIGHT_RADAR_RCTA_WARNINGRIGHT", 1098907669),
        adas("DOW_L", "DOW слева", "ADAS_DOW_WARN_LEFT", 1098907680),
        adas("DOW_R", "DOW справа", "ADAS_DOW_WARN_RIGHT", 1098907682),
        Def("TURN", "Поворотник", "Light", "LIGHT_TURN_SIGNAL_LIGHT", "BYDAUTO_DEVICE_LIGHT", 1004, 950009900),
        Def("GEAR", "Передача", "Gearbox", "GEARBOX_AUTO_MODE_TYPE", "BYDAUTO_DEVICE_GEARBOX", 1011, 555745336),
    )

    private val EXTRA_NAME = Regex("BSD|BLIND|LCA|BSIS|DOW|RCTA|RTCA|RCW")

    /** Other ADAS fields worth watching: blind-spot family names, not setters, not already in [CORE]. */
    fun isExtra(field: String): Boolean =
        EXTRA_NAME.containsMatchIn(field) && !field.endsWith("_SET") && CORE.none { it.field == field }

    fun label(key: String): String = CORE.firstOrNull { it.key == key }?.label ?: key

    /** Known meaning of a raw value, or null. The blind-spot values themselves are still unknown. */
    fun meaning(key: String, raw: Int): String? = when {
        raw == 0xFFFF -> "не связан с CAN"
        raw == 0xFFFFF -> "не инициализирован"
        raw == -10011 || raw == -10013 -> "не читается"
        key == "TURN" -> when (raw) {
            1 -> "выкл"
            2 -> "левый"
            4 -> "правый"
            6 -> "аварийка"
            else -> null
        }
        key == "GEAR" -> when (raw) {
            1 -> "P"
            2 -> "R"
            3 -> "N"
            4 -> "D"
            else -> null
        }
        else -> null
    }

    private fun adas(key: String, label: String, field: String, fid: Int) =
        Def(key, label, ADAS_CLASS, field, ADAS_DEVICE_CONST, ADAS_DEVICE, fid)
}
