package app.speedstrip.map

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * The roads of one tile. Each class is a flat list of segments, four integers per segment:
 * lat0, lon0, lat1, lon1 in 1e-7 degrees ([GeoMath.E7]), already cut at the tile border.
 */
class RoadTile(val tile: Tile, val fetchedAtMs: Long, val classes: Array<IntArray>) {
    val segments: Int get() = classes.sumOf { it.size / 4 }

    companion object {
        /** Road classes, drawn in this order from thin to thick. */
        const val MINOR = 0
        const val MIDDLE = 1
        const val MAJOR = 2
        const val CLASSES = 3
    }
}

/**
 * The cache file of a [RoadTile]: a signature, the body length, the body. A file cut short (the car
 * was switched off while it was written) or damaged reads as null. Pure Kotlin (unit-tested).
 */
object RoadTileCodec {
    private const val MAGIC = 0x53535254 // "SSRT"
    private const val VERSION = 1

    fun encode(t: RoadTile): ByteArray {
        val body = ByteArrayOutputStream()
        DataOutputStream(body).use { o ->
            o.writeInt(VERSION)
            o.writeInt(t.tile.x)
            o.writeInt(t.tile.y)
            o.writeLong(t.fetchedAtMs)
            o.writeInt(t.classes.size)
            for (c in t.classes) {
                o.writeInt(c.size)
                for (v in c) o.writeInt(v)
            }
        }
        val bytes = body.toByteArray()
        val out = ByteArrayOutputStream(bytes.size + 8)
        DataOutputStream(out).use { o ->
            o.writeInt(MAGIC)
            o.writeInt(bytes.size)
            o.write(bytes)
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): RoadTile? = runCatching {
        val i = DataInputStream(ByteArrayInputStream(bytes))
        if (i.readInt() != MAGIC) return null
        if (i.readInt() != bytes.size - 8) return null
        if (i.readInt() != VERSION) return null
        val tile = Tile(i.readInt(), i.readInt())
        val at = i.readLong()
        val n = i.readInt()
        if (n != RoadTile.CLASSES) return null
        val classes = Array(n) {
            val size = i.readInt()
            if (size < 0 || size % 4 != 0 || size > bytes.size) return null
            IntArray(size) { i.readInt() }
        }
        RoadTile(tile, at, classes)
    }.getOrNull()
}
