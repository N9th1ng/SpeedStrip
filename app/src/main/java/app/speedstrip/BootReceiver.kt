package app.speedstrip

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager

/**
 * Autostart. On DiLink, switching the car on is a resume from "quickboot" that re-sends
 * BOOT_COMPLETED with from_quickboot=true; BOOT_COMPLETED without it is a real (cold) boot,
 * which some firmware also does by itself on a parked car. MY_PACKAGE_REPLACED restarts the
 * strip after an APK update.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in AUTOSTART_ACTIONS) return
        val fromQuickboot = intent.getBooleanExtra("from_quickboot", false)
        val interactive = context.getSystemService(PowerManager::class.java).isInteractive
        val kind = when {
            action == Intent.ACTION_MY_PACKAGE_REPLACED -> OverlayService.KIND_UPDATE
            action == Intent.ACTION_BOOT_COMPLETED && !fromQuickboot -> OverlayService.KIND_COLD
            else -> OverlayService.KIND_WAKE
        }
        val enabled = Prefs(context).enabled
        EventLog.add(
            context,
            "автозапуск: ${action.substringAfterLast('.')}" +
                (if (fromQuickboot) " (quickboot)" else "") +
                ", экран ${if (interactive) "вкл" else "выкл"}" +
                if (enabled) "" else " — полоса выключена в настройках",
        )
        if (enabled) OverlayService.start(context, kind)
    }

    companion object {
        val AUTOSTART_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
    }
}
