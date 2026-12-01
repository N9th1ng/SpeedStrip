package app.speedstrip.map

import java.io.File

/**
 * Tile layers on disk (one small file per layer of a tile, kept between drives) with the most
 * recently used ones in memory. Files are written to a temporary name and renamed, so a write cut
 * off by switching the car off never leaves half a tile behind. Thread-safe.
 */
class RoadCache(private val dir: File) {
    private val mem = object : LinkedHashMap<Need, TileData>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Need, TileData>?): Boolean = size > MAX_IN_MEMORY
    }

    /** The layer if it is loaded already; never touches the disk. */
    @Synchronized
    fun inMemory(layer: Layer, tile: Tile): TileData? = mem[Need(layer, tile)]

    fun inMemory(need: Need): TileData? = inMemory(need.layer, need.tile)

    /** The roads of the tile if they are loaded already. */
    fun roads(tile: Tile): RoadTile? = inMemory(Layer.ROADS, tile) as? RoadTile

    fun onDisk(need: Need): Boolean = file(need).isFile

    /** The layer from memory or from its file (blocking). */
    fun load(need: Need): TileData? {
        inMemory(need)?.let { return it }
        val f = file(need)
        if (!f.isFile) return null
        val t = runCatching { TileCodec.decode(f.readBytes()) }.getOrNull()
        if (t == null || t.tile != need.tile || t.layer != need.layer) {
            f.delete() // damaged: fetch it again
            return null
        }
        f.setLastModified(System.currentTimeMillis()) // "last used", for pruning
        synchronized(this) { mem[need] = t }
        return t
    }

    /** [keepInMemory] false: only the file (a tile downloaded in advance, far from the car). */
    fun put(t: TileData, keepInMemory: Boolean = true) {
        val need = Need(t.layer, t.tile)
        if (keepInMemory) synchronized(this) { mem[need] = t }
        runCatching {
            val f = file(need)
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            tmp.writeBytes(TileCodec.encode(t))
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }
    }

    fun clear() {
        synchronized(this) { mem.clear() }
        dir.deleteRecursively()
    }

    private fun files(): List<File> = dir.walkTopDown().filter { it.isFile }.toList()

    /** Number of tiles (by their roads) and bytes on disk. */
    fun diskUse(): Pair<Int, Long> =
        files().let { list -> list.count { it.name.endsWith("." + Layer.ROADS.ext) } to list.sumOf { it.length() } }

    /**
     * Deletes leftovers of interrupted writes, files of the old format and, above [maxBytes], the
     * files not used for longest.
     */
    fun prune(maxBytes: Long = MAX_DISK_BYTES) {
        val all = files()
        val known = Layer.values().map { "." + it.ext }
        val (tiles, other) = all.partition { f -> known.any { f.name.endsWith(it) } }
        other.forEach { it.delete() }
        var total = tiles.sumOf { it.length() }
        for (f in tiles.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            total -= f.length()
            f.delete()
        }
    }

    private fun file(need: Need) = File(dir, "${GeoMath.ZOOM}/${need.tile.x}_${need.tile.y}.${need.layer.ext}")

    companion object {
        const val MAX_IN_MEMORY = 48
        const val MAX_DISK_BYTES = 500L * 1024 * 1024
    }
}
