package app.speedstrip.car

import android.content.Context
import android.provider.Settings

/**
 * What the head unit's own settings say about ADB, readable without ADB.
 *
 * The "Allow USB debugging" dialog is raised by the system's debugging service, which only listens
 * to adbd while USB debugging (Settings.Global `adb_enabled`) or Android's wireless debugging
 * (`adb_wifi_enabled`) is on. BYD's "Wireless adb debug switch" opens port 5555 through its own
 * properties (`persist.sys.adb.wiress.enable`, `sys.connect.adb.wiress`) without either: adbd then
 * accepts the connection and lets in keys allowed earlier (that is why BYDMate keeps working), but a
 * new key's request just waits in adbd and no dialog can appear on any screen. Android also resets
 * `adb_enabled` at boot from the USB configuration, so the switch "Debug mode when USB is
 * connected" can turn itself off after a head unit restart.
 */
object AdbSystemInfo {
    private val PROPS = listOf(
        "persist.sys.adb.wiress.enable", "sys.connect.adb.wiress", "service.adb.tcp.port", "persist.adb.tcp.port",
        "init.svc.adbd", "persist.sys.usb.config", "sys.usb.config", "ro.adb.secure",
    )

    data class Snapshot(
        val adbEnabled: Int?,
        val adbWifiEnabled: Int?,
        val developerOptions: Int?,
        val props: Map<String, String>,
    ) {
        /** True when the system is known not to listen to adbd: the "Allow" dialog cannot appear. */
        val promptBlocked: Boolean get() = adbEnabled == 0 && adbWifiEnabled != 1

        fun summary(): String {
            fun v(x: Int?) = x?.toString() ?: "?"
            val verdict = when {
                promptBlocked -> "«Debug mode when USB is connected» ВЫКЛ → окно «Разрешить» не появится"
                adbEnabled == 1 -> "«Debug mode when USB is connected» ВКЛ"
                adbWifiEnabled == 1 -> "беспроводная отладка Android ВКЛ"
                else -> "состояние отладки неизвестно"
            }
            val p = props.entries.joinToString(", ") { (k, value) -> "$k=${value.ifEmpty { "—" }}" }
            return "$verdict (adb_enabled=${v(adbEnabled)}, adb_wifi_enabled=${v(adbWifiEnabled)}, " +
                "режим разработчика=${v(developerOptions)}); $p"
        }
    }

    /** Blocking (runs getprop): call off the main thread or rarely. */
    fun read(context: Context): Snapshot {
        val cr = context.contentResolver
        fun global(key: String): Int? = runCatching { Settings.Global.getInt(cr, key) }.getOrNull()
        return Snapshot(
            adbEnabled = global(Settings.Global.ADB_ENABLED),
            adbWifiEnabled = global("adb_wifi_enabled"),
            developerOptions = global(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
            props = PROPS.associateWith { getprop(it) },
        )
    }

    private fun getprop(key: String): String = runCatching {
        val process = ProcessBuilder("getprop", key).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
        process.waitFor()
        out
    }.getOrDefault("")

    /** Where the two switches live on DiLink 5 (engineering menu) and on DiLink 3/4. */
    const val SWITCHES_PATH =
        "инженерное меню → TestTools (на DiLink 3/4 — BydDevelopmentTools)"

    /** The user-facing explanation when the dialog cannot appear. */
    const val PROMPT_BLOCKED_HINT =
        "на машине выключен переключатель «Debug mode when USB is connected» (adb_enabled=0). " +
            "Порт ADB открывает другой переключатель, «Wireless adb debug switch», поэтому приложение до ADB " +
            "достаёт, но окно «Разрешить отладку» система показывает только при включённом первом. " +
            "BYDMate при этом работает, потому что его разрешили раньше. Включите «Debug mode when USB is " +
            "connected»: $SWITCHES_PATH. Затем нажмите «Подключить ADB»"
}
