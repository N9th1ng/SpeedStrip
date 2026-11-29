package app.speedstrip.navi

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextView

/**
 * Flattens a navigator notification into "name: value" lines ([NaviRecord]) for the diagnostic:
 * its own fields, every extra (nested bundles too) and, for a custom layout, every view of it after
 * inflating it here the way the status bar would. Pictures go through `saveImage`, which stores them
 * and returns their reference ("img:<hash> W×H").
 */
object NaviCapture {
    private const val MAX_TEXT = 160
    private const val MAX_DEPTH = 3
    private const val FALLBACK_SIZE = 96
    private const val MAX_SIZE = 1024

    fun record(context: Context, sbn: StatusBarNotification, saveImage: (Bitmap) -> String): NaviRecord {
        val n = sbn.notification
        val out = ArrayList<String>()
        out += "flags: " + flagsText(n.flags)
        if (Build.VERSION.SDK_INT >= 26) n.channelId?.let { out += "channel: $it" }
        n.category?.let { out += "category: $it" }
        n.tickerText?.takeIf { it.isNotBlank() }?.let { out += "ticker: ${clip(it)}" }
        n.actions?.takeIf { it.isNotEmpty() }?.let { actions ->
            out += "actions: " + actions.joinToString(" | ") { clip(it.title ?: "") }
        }
        image(context, n.smallIcon, saveImage)?.let { out += "smallIcon: $it" }
        dumpBundle(context, n.extras, "", 0, out, saveImage)
        @Suppress("DEPRECATION")
        run {
            views(context, "content", n.contentView, out, saveImage)
            views(context, "big", n.bigContentView, out, saveImage)
            views(context, "headsUp", n.headsUpContentView, out, saveImage)
        }
        return NaviRecord(sbn.packageName, keyOf(sbn), out)
    }

    fun keyOf(sbn: StatusBarNotification): String = sbn.id.toString() + (sbn.tag?.let { " $it" } ?: "")

    private fun flagsText(flags: Int): String {
        val names = listOf(
            Notification.FLAG_ONGOING_EVENT to "ongoing",
            Notification.FLAG_FOREGROUND_SERVICE to "fgs",
            Notification.FLAG_ONLY_ALERT_ONCE to "alert-once",
            Notification.FLAG_NO_CLEAR to "no-clear",
            Notification.FLAG_GROUP_SUMMARY to "group-summary",
            Notification.FLAG_LOCAL_ONLY to "local-only",
        ).filter { flags and it.first != 0 }.map { it.second }
        return (names + String.format("0x%X", flags)).joinToString(",")
    }

    private fun dumpBundle(
        context: Context,
        b: Bundle?,
        prefix: String,
        depth: Int,
        out: MutableList<String>,
        save: (Bitmap) -> String,
    ) {
        if (b == null) return
        val keys = runCatching { b.keySet().sorted() }.getOrElse {
            out += "${prefix}extras: не прочитались (${it.javaClass.simpleName})"
            return
        }
        for (k in keys) {
            val name = prefix + k.removePrefix("android.")
            @Suppress("DEPRECATION")
            val v = runCatching { b.get(k) }.getOrElse {
                out += "$name: не прочиталось (${it.javaClass.simpleName})"
                null
            } ?: continue
            when (v) {
                is CharSequence -> if (v.isNotBlank()) out += "$name: ${clip(v)}"
                is Boolean, is Number -> out += "$name: $v"
                is Bitmap -> out += "$name: ${saved(v, save)}"
                is Icon -> out += "$name: ${image(context, v, save) ?: "icon"}"
                is Bundle ->
                    if (depth < MAX_DEPTH) dumpBundle(context, v, "$name.", depth + 1, out, save)
                    else out += "$name: {…}"
                is Array<*> ->
                    if (v.isNotEmpty()) out += "$name: [" + v.joinToString(" | ") { describe(context, it, save) } + "]"
                is IntArray -> out += "$name: " + v.joinToString(",")
                is LongArray -> out += "$name: " + v.joinToString(",")
                is FloatArray -> out += "$name: " + v.joinToString(",")
                else -> out += "$name: <${v.javaClass.simpleName}>"
            }
        }
    }

    private fun describe(context: Context, item: Any?, save: (Bitmap) -> String): String = when (item) {
        null -> "null"
        is CharSequence -> clip(item)
        is Bitmap -> saved(item, save)
        is Icon -> image(context, item, save) ?: "icon"
        is Bundle -> "{" + runCatching {
            item.keySet().sorted().joinToString(", ") { k ->
                @Suppress("DEPRECATION")
                val v = runCatching { item.get(k) }.getOrNull()
                "${k.removePrefix("android.")}=" + if (v is CharSequence) clip(v) else (v?.javaClass?.simpleName ?: "null")
            }
        }.getOrDefault("?") + "}"
        else -> "<${item.javaClass.simpleName}>"
    }

    /** Inflates a custom layout (as the status bar does) and lists what each view shows. */
    private fun views(context: Context, label: String, rv: RemoteViews?, out: MutableList<String>, save: (Bitmap) -> String) {
        if (rv == null) return
        val root = try {
            rv.apply(context, FrameLayout(context))
        } catch (t: Throwable) {
            out += "$label: не раскрылся (${t.javaClass.simpleName}: ${clip(t.message ?: "")})"
            return
        }
        val layout = runCatching { root.resources.getResourceEntryName(rv.layoutId) }.getOrNull() ?: rv.layoutId.toString()
        out += "$label: макет $layout"
        walk(root, label, out, save)
    }

    private fun walk(v: View, label: String, out: MutableList<String>, save: (Bitmap) -> String) {
        val id = if (v.id != View.NO_ID) runCatching { v.resources.getResourceEntryName(v.id) }.getOrNull() else null
        val name = "$label.${v.javaClass.simpleName}" + (id?.let { "#$it" } ?: "")
        val hidden = if (v.visibility != View.VISIBLE) " (скрыт)" else ""
        when (v) {
            is TextView -> v.text?.takeIf { it.isNotBlank() }?.let { out += "$name$hidden: ${clip(it)}" }
            is ImageView -> image(v.drawable, save)?.let { out += "$name$hidden: $it" }
            is ProgressBar -> out += "$name$hidden: ${v.progress}/${v.max}"
        }
        v.contentDescription?.takeIf { it.isNotBlank() }?.let { out += "$name desc: ${clip(it)}" }
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), label, out, save)
    }

    private fun image(context: Context, icon: Icon?, save: (Bitmap) -> String): String? {
        if (icon == null) return null
        val d = runCatching { icon.loadDrawable(context) }.getOrNull() ?: return "icon (не загрузилась)"
        return image(d, save)
    }

    private fun image(d: Drawable?, save: (Bitmap) -> String): String? {
        if (d == null) return null
        val bitmap = (d as? BitmapDrawable)?.bitmap ?: runCatching {
            val w = d.intrinsicWidth.takeIf { it in 1..MAX_SIZE } ?: FALLBACK_SIZE
            val h = d.intrinsicHeight.takeIf { it in 1..MAX_SIZE } ?: FALLBACK_SIZE
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                d.setBounds(0, 0, w, h)
                d.draw(Canvas(b))
            }
        }.getOrNull() ?: return "<${d.javaClass.simpleName}>"
        return saved(bitmap, save)
    }

    /** A failed save (recycled bitmap, odd format) must not lose the rest of the record. */
    private fun saved(bitmap: Bitmap, save: (Bitmap) -> String): String =
        runCatching { save(bitmap) }.getOrElse { "картинка не сохранилась (${it.javaClass.simpleName})" }

    /** One line, at most [MAX_TEXT] characters: blocks in the log must not contain blank lines. */
    private fun clip(s: CharSequence): String {
        val t = s.toString().replace("\r", "").replace("\n", " ⏎ ").trim()
        return if (t.length > MAX_TEXT) t.take(MAX_TEXT) + "…" else t
    }
}
