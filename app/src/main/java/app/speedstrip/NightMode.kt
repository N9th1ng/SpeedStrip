package app.speedstrip

import android.content.res.Configuration

/** Whether the system (the head unit's day/night theme) is in night mode. */
object NightMode {
    fun isNight(config: Configuration): Boolean =
        (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
}
