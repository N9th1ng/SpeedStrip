package app.speedstrip.navi

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.speedstrip.LiveState
import app.speedstrip.Prefs

/**
 * Receives the notifications of every app once notification access is granted (the system binds it).
 * Only Yandex Navigator and Yandex Maps are read: their guidance becomes the cluster card
 * ([NaviHints]) and, while the diagnostic is on, a record ([NaviCapture], [NaviLog]). Of other apps
 * just the package name is counted. Callbacks run on the main thread.
 */
class NaviListener : NotificationListenerService() {

    override fun onListenerConnected() {
        NaviLog.connected = true
        LiveState.changed()
        // What is already shown (a route started before the app ran).
        runCatching { activeNotifications }.getOrNull()?.forEach { onNotificationPosted(it) }
    }

    override fun onListenerDisconnected() {
        NaviLog.connected = false
        NaviHints.clear() // no more updates: an old arrow must not stay on the cluster
        LiveState.changed()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!NaviHistory.isNavigator(sbn.packageName)) {
            NaviLog.onOther(sbn.packageName)
            return
        }
        val prefs = Prefs(this)
        val hints = prefs.naviHints
        val diag = prefs.naviDiag
        if (!hints && !diag) return
        // Inflated once for both users.
        val layouts = runCatching { NaviViews.inflate(this, sbn.notification) }
            .onFailure { Log.w("SpeedStrip", "navi layouts: ${it.message}") }
            .getOrDefault(emptyList())
        if (diag) {
            val record = runCatching { NaviCapture.record(this, sbn, layouts) { NaviLog.saveImage(this, it) } }
                .getOrElse {
                    NaviRecord(
                        sbn.packageName, NaviCapture.keyOf(sbn),
                        listOf("ошибка разбора: ${it.javaClass.simpleName}: ${it.message}"),
                    )
                }
            NaviLog.onPosted(this, record)
        }
        if (hints) {
            runCatching { NaviHints.onPosted(sbn, layouts) }
                .onFailure { Log.w("SpeedStrip", "navi hint: ${it.message}") }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (!NaviHistory.isNavigator(sbn.packageName)) return
        NaviHints.onRemoved(sbn)
        if (Prefs(this).naviDiag) NaviLog.onRemoved(this, sbn.packageName, NaviCapture.keyOf(sbn))
    }

    companion object {
        fun component(context: Context) = ComponentName(context, NaviListener::class.java)

        /** Whether the user (or the car's ADB) has given this app notification access. */
        fun accessGranted(context: Context): Boolean {
            val cn = component(context)
            if (Build.VERSION.SDK_INT >= 27) {
                runCatching {
                    return context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(cn)
                }
            }
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == cn }
        }

        /** Asks the system to bind the listener again (after access was granted from the shell). */
        fun rebind(context: Context) {
            runCatching { requestRebind(component(context)) }
        }

        /** The shell command that gives notification access. */
        fun allowCommand(context: Context) = "cmd notification allow_listener ${component(context).flattenToString()}"
    }
}
