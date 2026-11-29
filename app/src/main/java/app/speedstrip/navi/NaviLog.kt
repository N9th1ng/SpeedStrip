package app.speedstrip.navi

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import app.speedstrip.LiveState
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The navigator-hints diagnostic ([NaviHistory]) kept in the app's private storage, with every
 * distinct picture from the notifications saved as a PNG. Survives the car being switched off, so
 * it can be read after the drive. Thread-safe.
 */
object NaviLog {
    private const val DIR = "navi"
    private const val LOG_FILE = "log.txt"
    private const val MAX_LOG_BYTES = 1_000_000L
    private const val MAX_IMAGES = 300
    private const val MAX_IMAGE_SIDE = 2048
    private const val IMAGE_PREFIX = "img-"

    private val lock = Any()
    private var history: NaviHistory? = null
    private var imageCount = -1
    private val others = LinkedHashMap<String, Int>()
    private val timeFormat = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)

    /** The notification listener is bound right now. */
    @Volatile var connected = false
    /** Grows whenever a new picture is saved or the pictures are cleared. */
    @Volatile var imagesVersion = 0
        private set
    /** When a navigator notification last arrived (System.currentTimeMillis), 0 = never in this run. */
    @Volatile var lastPostAt = 0L
        private set

    fun history(context: Context): NaviHistory = synchronized(lock) {
        history ?: NaviHistory().also { h ->
            runCatching { h.restore(readBlocks(context)) }
                .onFailure { Log.w("SpeedStrip", "navi log not read: ${it.message}") }
            history = h
        }
    }

    fun onPosted(context: Context, record: NaviRecord) {
        synchronized(lock) {
            lastPostAt = System.currentTimeMillis()
            val block = history(context).onPosted(record, now()) ?: return
            append(context, block)
        }
        LiveState.changed()
    }

    fun onRemoved(context: Context, pkg: String, key: String) {
        synchronized(lock) {
            val block = history(context).onRemoved(pkg, key, now()) ?: return
            append(context, block)
        }
        LiveState.changed()
    }

    /** Another app posted a notification: only its package name is counted, nothing else is kept. */
    fun onOther(pkg: String) {
        synchronized(lock) { others[pkg] = (others[pkg] ?: 0) + 1 }
    }

    fun othersText(): String = synchronized(lock) {
        others.entries.sortedByDescending { it.value }.take(8).joinToString(", ") { "${it.key} (${it.value})" }
    }

    /** Saves [bitmap] once (by its pixels) and returns its reference for the log: "img:<hash> W×H". */
    fun saveImage(context: Context, bitmap: Bitmap): String {
        val bmp = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val hash = String.format("%08x", pixels.contentHashCode() xor (w * 31 + h))
        synchronized(lock) {
            val f = File(dir(context), "$IMAGE_PREFIX$hash.png")
            if (!f.exists() && w <= MAX_IMAGE_SIDE && h <= MAX_IMAGE_SIDE && imageCount(context) < MAX_IMAGES) {
                runCatching { FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    .onSuccess {
                        imageCount++
                        imagesVersion++
                    }
            }
        }
        return "img:$hash ${w}×$h"
    }

    /** Saved pictures, newest first. */
    fun images(context: Context): List<File> =
        dir(context).listFiles { f -> f.name.startsWith(IMAGE_PREFIX) }?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun clear(context: Context) {
        synchronized(lock) {
            history(context).clear()
            dir(context).listFiles()?.forEach { it.delete() }
            imageCount = 0
            imagesVersion++
            others.clear()
        }
        LiveState.changed()
    }

    private fun now(): String = timeFormat.format(Date())

    private fun imageCount(context: Context): Int {
        if (imageCount < 0) imageCount = images(context).size
        return imageCount
    }

    private fun append(context: Context, block: String) {
        val f = File(dir(context), LOG_FILE)
        runCatching { f.appendText(block + "\n\n") }
        if (f.length() > MAX_LOG_BYTES) {
            // Keep the newer half.
            runCatching {
                val blocks = readBlocks(context)
                f.writeText(blocks.takeLast(blocks.size / 2).joinToString("") { it + "\n\n" })
            }
        }
    }

    private fun readBlocks(context: Context): List<String> {
        val f = File(dir(context), LOG_FILE)
        if (!f.exists()) return emptyList()
        return f.readText().split("\n\n").filter { it.isNotBlank() }
    }

    private fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }
}
