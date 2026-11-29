package app.speedstrip.navi

import android.app.Notification
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView

/**
 * A notification's own layouts (Yandex Navigator draws its guidance in them, not in the standard
 * fields), inflated here the way the status bar does it: public API only, no reflection. Must run on
 * a thread with a Looper (the notification listener's callbacks run on the main thread).
 */
object NaviViews {
    /** One inflated layout: "content" (collapsed), "big" (expanded) or "headsUp". [root] is null on failure. */
    class Layout(val name: String, val layoutId: Int, val root: View?, val error: String?)

    @Suppress("DEPRECATION")
    fun inflate(context: Context, n: Notification): List<Layout> = listOfNotNull(
        n.contentView?.let { inflateOne(context, "content", it) },
        n.bigContentView?.let { inflateOne(context, "big", it) },
        n.headsUpContentView?.let { inflateOne(context, "headsUp", it) },
    )

    private fun inflateOne(context: Context, name: String, rv: RemoteViews): Layout = try {
        Layout(name, rv.layoutId, rv.apply(context, FrameLayout(context)), null)
    } catch (t: Throwable) {
        Layout(name, rv.layoutId, null, "${t.javaClass.simpleName}: ${t.message}")
    }

    /** Every text and image view, for [NaviHintParser]; a view inside a hidden parent counts as hidden. */
    fun flatten(layouts: List<Layout>): List<NaviView> {
        val out = ArrayList<NaviView>()
        fun walk(layout: String, v: View, parentVisible: Boolean) {
            val visible = parentVisible && v.visibility == View.VISIBLE
            when (v) {
                is TextView -> out += NaviView(layout, idName(v), v.text?.toString(), hasImage = false, visible = visible)
                is ImageView -> out += NaviView(layout, idName(v), null, hasImage = v.drawable != null, visible = visible)
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(layout, v.getChildAt(i), visible)
        }
        layouts.forEach { l -> l.root?.let { walk(l.name, it, true) } }
        return out
    }

    /** The view called [id] in the layout called [layout]. */
    fun find(layouts: List<Layout>, layout: String?, id: String): View? {
        val root = layouts.firstOrNull { it.name == layout }?.root ?: return null
        fun search(v: View): View? {
            if (idName(v) == id) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) search(v.getChildAt(i))?.let { return it }
            return null
        }
        return search(root)
    }

    /** The view's id as named in the navigator's resources ("titleView"), or null. */
    fun idName(v: View): String? =
        if (v.id == View.NO_ID) null else runCatching { v.resources.getResourceEntryName(v.id) }.getOrNull()
}
