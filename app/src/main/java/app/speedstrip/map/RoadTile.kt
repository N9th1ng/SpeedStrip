package app.speedstrip.map

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.hypot

/**
 * What a tile can hold. Each layer has its own request to the map server and its own cache file,
 * so the heavy ones (buildings, yards) are fetched only when they are switched on.
 */
enum class Layer(val id: Int, val ext: String) {
    /** The roads the map always draws, as whole lines with their names. */
    ROADS(0, "r2"),

    /** Service roads (yards), as plain segments. */
    YARDS(1, "y2"),

    /** Water and green areas, and the lines of rivers. */
    LAND(2, "l2"),
    BUILDINGS(3, "b2");

    companion object {
        fun of(id: Int): Layer? = values().firstOrNull { it.id == id }
    }
}

/** One layer of one tile: what is fetched, cached and loaded as a unit. */
data class Need(val layer: Layer, val tile: Tile)

sealed interface TileData {
    val tile: Tile
    val fetchedAtMs: Long
    val layer: Layer
}

/**
 * A piece of a road inside one tile: [pts] are lat, lon pairs in 1e-7 degrees ([GeoMath.E7]), at
 * least two points, cut at the tile border. Pieces of one road share its OpenStreetMap [id].
 * [name] and [ref] index [RoadTile.names], -1 when the road has none.
 */
class RoadWay(val id: Long, val cls: Int, val flags: Int, val name: Int, val ref: Int, val pts: IntArray) {
    /** Traffic runs only along the order of the points. */
    val oneWay: Boolean get() = flags and ONEWAY != 0
    val roundabout: Boolean get() = flags and ROUNDABOUT != 0
    val points: Int get() = pts.size / 2

    companion object {
        const val ONEWAY = 1
        const val ROUNDABOUT = 2

        /** A slip road (`*_link`). */
        const val LINK = 4
    }
}

/** The roads of one tile. */
class RoadTile(
    override val tile: Tile,
    override val fetchedAtMs: Long,
    val names: Array<String>,
    val ways: Array<RoadWay>,
) : TileData {
    override val layer: Layer get() = Layer.ROADS

    val segments: Int get() = ways.sumOf { it.points - 1 }

    /** The road's name, else its number ("М-7"), else null. */
    fun nameOf(w: RoadWay): String? = names.getOrNull(w.name) ?: names.getOrNull(w.ref)

    /**
     * The roads as segments for drawing, one flat array per class: lat0, lon0, lat1, lon1 per
     * segment in 1e-7 degrees.
     */
    val classes: Array<IntArray> by lazy {
        val sizes = IntArray(CLASSES)
        for (w in ways) sizes[w.cls] += (w.points - 1) * 4
        val out = Array(CLASSES) { IntArray(sizes[it]) }
        val n = IntArray(CLASSES)
        for (w in ways) {
            val a = out[w.cls]
            var k = n[w.cls]
            for (i in 0 until w.points - 1) {
                a[k++] = w.pts[2 * i]
                a[k++] = w.pts[2 * i + 1]
                a[k++] = w.pts[2 * i + 2]
                a[k++] = w.pts[2 * i + 3]
            }
            n[w.cls] = k
        }
        out
    }

    /**
     * Small arrows along the one-way streets of the two lower classes (two segments per arrow, in
     * the format of [classes]): the first [CHEVRON_FIRST_M] from the start of the piece, then every
     * [CHEVRON_EVERY_M].
     */
    val chevrons: IntArray by lazy {
        val out = ArrayList<Int>()
        val ky = GeoMath.METERS_PER_DEG_LAT / GeoMath.E7
        for (w in ways) {
            if (!w.oneWay || w.roundabout || w.cls == MAJOR) continue
            val kx = GeoMath.metersPerDegLon(w.pts[0] / GeoMath.E7) / GeoMath.E7
            var next = CHEVRON_FIRST_M
            for (i in 0 until w.points - 1) {
                val dx = (w.pts[2 * i + 3] - w.pts[2 * i + 1]) * kx
                val dy = (w.pts[2 * i + 2] - w.pts[2 * i]) * ky
                val len = hypot(dx, dy)
                if (len < 0.01) continue
                val ux = dx / len
                val uy = dy / len
                while (next <= len) {
                    // The tip of the arrow, and its two arms going back and to the sides.
                    val tipLon = w.pts[2 * i + 1] + ux * next / kx
                    val tipLat = w.pts[2 * i] + uy * next / ky
                    for (side in intArrayOf(-1, 1)) {
                        val bx = -ux * CHEVRON_ARM_M - side * uy * CHEVRON_ARM_M * 0.7
                        val by = -uy * CHEVRON_ARM_M + side * ux * CHEVRON_ARM_M * 0.7
                        out += Math.round(tipLat + by / ky).toInt()
                        out += Math.round(tipLon + bx / kx).toInt()
                        out += Math.round(tipLat).toInt()
                        out += Math.round(tipLon).toInt()
                    }
                    next += CHEVRON_EVERY_M
                }
                next -= len
            }
        }
        out.toIntArray()
    }

    companion object {
        /** Road classes, drawn in this order from thin to thick. */
        const val MINOR = 0
        const val MIDDLE = 1
        const val MAJOR = 2
        const val CLASSES = 3

        const val CHEVRON_FIRST_M = 45.0
        const val CHEVRON_EVERY_M = 90.0
        const val CHEVRON_ARM_M = 7.0
    }
}

/**
 * Areas and plain lines of one tile. [rings] holds closed outlines per kind, each a list of lat, lon
 * pairs in 1e-7 degrees without the closing point repeated: outer outlines run counter-clockwise,
 * holes clockwise. [lines] are segments in the format of [RoadTile.classes].
 * [Layer.LAND]: kinds [GREEN] and [WATER], lines = rivers. [Layer.BUILDINGS]: one kind.
 * [Layer.YARDS]: no rings, lines = the service roads.
 */
class ShapeTile(
    override val tile: Tile,
    override val fetchedAtMs: Long,
    override val layer: Layer,
    val rings: Array<Array<IntArray>>,
    val lines: IntArray,
) : TileData {
    companion object {
        const val GREEN = 0
        const val WATER = 1
    }
}

/**
 * The cache file of a tile layer: a signature, the body length, the body. A file cut short (the car
 * was switched off while it was written), damaged, or of the old format reads as null.
 * Pure Kotlin (unit-tested).
 */
object TileCodec {
    private const val MAGIC = 0x53535254 // "SSRT"
    private const val VERSION = 2

    fun encode(t: TileData): ByteArray {
        val body = ByteArrayOutputStream()
        DataOutputStream(body).use { o ->
            o.writeInt(VERSION)
            o.writeInt(t.layer.id)
            o.writeInt(t.tile.x)
            o.writeInt(t.tile.y)
            o.writeLong(t.fetchedAtMs)
            when (t) {
                is RoadTile -> {
                    o.writeInt(t.names.size)
                    for (s in t.names) {
                        val b = s.toByteArray(Charsets.UTF_8)
                        o.writeInt(b.size)
                        o.write(b)
                    }
                    o.writeInt(t.ways.size)
                    for (w in t.ways) {
                        o.writeLong(w.id)
                        o.writeByte(w.cls)
                        o.writeByte(w.flags)
                        o.writeInt(w.name)
                        o.writeInt(w.ref)
                        writeInts(o, w.pts)
                    }
                }
                is ShapeTile -> {
                    o.writeInt(t.rings.size)
                    for (kind in t.rings) {
                        o.writeInt(kind.size)
                        for (r in kind) writeInts(o, r)
                    }
                    writeInts(o, t.lines)
                }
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

    fun decode(bytes: ByteArray): TileData? = runCatching {
        val i = DataInputStream(ByteArrayInputStream(bytes))
        if (i.readInt() != MAGIC) return null
        if (i.readInt() != bytes.size - 8) return null
        if (i.readInt() != VERSION) return null
        val layer = Layer.of(i.readInt()) ?: return null
        val tile = Tile(i.readInt(), i.readInt())
        val at = i.readLong()
        val max = bytes.size
        fun count(): Int = i.readInt().also { require(it in 0..max) }
        fun ints(multipleOf: Int): IntArray {
            val n = count()
            require(n % multipleOf == 0)
            return IntArray(n) { i.readInt() }
        }
        when (layer) {
            Layer.ROADS -> {
                val names = Array(count()) {
                    val b = ByteArray(count())
                    i.readFully(b)
                    String(b, Charsets.UTF_8)
                }
                val ways = Array(count()) {
                    val id = i.readLong()
                    val cls = i.readByte().toInt()
                    val flags = i.readByte().toInt()
                    val name = i.readInt()
                    val ref = i.readInt()
                    val pts = ints(2)
                    require(cls in 0 until RoadTile.CLASSES && pts.size >= 4)
                    require(name in -1 until names.size && ref in -1 until names.size)
                    RoadWay(id, cls, flags, name, ref, pts)
                }
                RoadTile(tile, at, names, ways)
            }
            else -> {
                val rings = Array(count()) { Array(count()) { ints(2) } }
                ShapeTile(tile, at, layer, rings, ints(4))
            }
        }.takeIf { i.available() == 0 }
    }.getOrNull()

    private fun writeInts(o: DataOutputStream, a: IntArray) {
        o.writeInt(a.size)
        for (v in a) o.writeInt(v)
    }
}
