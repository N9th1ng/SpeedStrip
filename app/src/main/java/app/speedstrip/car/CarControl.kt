package app.speedstrip.car

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import app.speedstrip.ClusterStripActivity
import app.speedstrip.EventLog
import app.speedstrip.LiveState
import app.speedstrip.Prefs
import app.speedstrip.navi.NaviListener

/** Shell-user actions on the head unit, all over [CarAdb]. Blocking: call off the main thread. */
object CarControl {

    /**
     * Grants, once, only what is still missing (re-granting on every start broke a DiLink 3 unit in
     * BYDMate): drawing over apps, seeing BYD's projection displays (PROJECT_MEDIA), location for the
     * GPS fallback, WRITE_SECURE_SETTINGS (needed later to bring ADB back after a reboot), the
     * battery-optimisation whitelist (an extra exemption for starting the service in the background)
     * and, while the navigator card is on, notification access (it reads Yandex Navigator's hints).
     * Returns the shell output ("" when nothing was missing or everything succeeded silently).
     */
    fun grantMissing(context: Context): String {
        val pkg = context.packageName
        val cmds = ArrayList<String>()
        if (!Settings.canDrawOverlays(context)) cmds += "appops set $pkg SYSTEM_ALERT_WINDOW allow"
        if (!opAllowed(context, "android:project_media")) cmds += "appops set $pkg PROJECT_MEDIA allow"
        for (perm in listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            Manifest.permission.WRITE_SECURE_SETTINGS,
        )) {
            if (context.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) cmds += "pm grant $pkg $perm"
        }
        val pm = context.getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(pkg)) cmds += "cmd deviceidle whitelist +$pkg"
        val listener = Prefs(context).naviHints && !NaviListener.accessGranted(context)
        if (listener) cmds += NaviListener.allowCommand(context)
        if (cmds.isEmpty()) return ""
        val out = CarAdb.shell(context, cmds.joinToString("; ") { "$it 2>&1" }).trim()
        if (listener) NaviListener.rebind(context)
        EventLog.add(context, "выданы разрешения: ${cmds.size}" + if (out.isNotBlank()) " ($out)" else "")
        return out
    }

    private fun opAllowed(context: Context, op: String): Boolean = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(op, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(op, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /**
     * Gives the app notification access (for the navigator hints) from the shell, so nobody has to
     * look for the screen in the car's settings, then asks the system to bind the listener.
     */
    fun allowNotificationListener(context: Context): String {
        val out = CarAdb.shell(context, NaviListener.allowCommand(context) + " 2>&1").trim()
        NaviListener.rebind(context)
        EventLog.add(context, "доступ к уведомлениям: выдан" + if (out.isNotBlank()) " ($out)" else "")
        return out
    }

    /** Every display, including private ones the app itself cannot see. */
    fun displays(context: Context): List<ShellDisplay> =
        DumpsysDisplays.parse(CarAdb.shell(context, "dumpsys display"))

    /**
     * Switches the cluster projection mode on, safely:
     * - only when our strip is already confirmed on a cluster display (BYD cars showed a black area
     *   when the compositor was powered with nothing drawn on it);
     * - the marker is saved before the command, so if the car is switched off in projection mode the
     *   next start switches it off first instead of leaving the cluster black.
     * Returns a message for the user.
     */
    fun projectionOn(context: Context): String {
        if (!LiveState.stripOnCluster()) {
            return "Сначала полоса должна появиться на приборке (статус «Вывод» без ⚠). " +
                "Проекцию без нашего окна включать нельзя: приборка может стать чёрной."
        }
        // "On in this process" first, so the service's recovery check never mistakes our own fresh
        // marker for one left by a previous run.
        LiveState.projectionOnHere = true
        Prefs(context).projectionMarker = true
        val out = sendProjection(context, listOf(CODE_ON))
        EventLog.add(context, "проекция: ВКЛ")
        return out
    }

    /** Switches projection mode off (18, pause, 0) and clears the marker. */
    fun projectionOff(context: Context, reason: String): String {
        val out = sendProjection(context, listOf(CODE_OFF, CODE_IDLE))
        Prefs(context).projectionMarker = false
        LiveState.projectionOnHere = false
        EventLog.add(context, "проекция: ВЫКЛ ($reason)")
        return out
    }

    private fun sendProjection(context: Context, codes: List<Int>): String {
        val out = StringBuilder()
        codes.forEachIndexed { i, code ->
            require(code == CODE_ON || code == CODE_OFF || code == CODE_IDLE)
            if (i > 0) Thread.sleep(1_000)
            // `auto_container` on newer firmware, `AutoContainer` on DiLink 3.
            val cmd = "n=auto_container; service check \$n | grep -q ': found' || n=AutoContainer; " +
                "service call \$n 2 i32 1000 i32 $code s16 '' 2>&1"
            out.append("[$code] ").append(CarAdb.shell(context, cmd).trim()).append('\n')
        }
        return out.toString().trim()
    }

    /** Starts the transparent strip activity on [displayId] (works for private displays too). */
    fun launchStripActivity(context: Context, displayId: Int): String {
        val component = "${context.packageName}/${ClusterStripActivity::class.java.name}"
        // No forced windowing mode: a display that only allows freeform windows sends a
        // forced-fullscreen launch to the main screen instead (seen on Samsung desktop mode).
        return CarAdb.shell(context, "am start --display $displayId -n $component 2>&1").trim()
    }

    /** Short system facts for the diagnostics block, with a warning for UI7 ("platformized") firmware. */
    fun systemInfo(context: Context): String {
        val out = CarAdb.shell(
            context,
            "echo \"Android \$(getprop ro.build.version.release), \$(getprop ro.product.model), " +
                "\$(getprop ro.build.display.id)\"; getprop ro.build.ui_platformized",
        ).lines().map { it.trim() }.filter { it.isNotEmpty() }
        val base = out.firstOrNull().orEmpty()
        val ui7 = out.getOrNull(1) == "1"
        return if (ui7) "$base\n⚠ прошивка UI7: Android-окна видны только в центральной рамке «Карта» приборки" else base
    }

    const val CODE_ON = 16
    const val CODE_OFF = 18
    const val CODE_IDLE = 0
}
