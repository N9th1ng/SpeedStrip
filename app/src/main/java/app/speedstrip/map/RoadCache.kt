package app.speedstrip.map

import java.io.File

/**
 * Road tiles on disk (one small file per tile, kept between drives) with the most recently used ones
 * in memory. Files are written to a temporary name and renamed, so a write cut off by switching the
 * car off never leaves half a tile behind. Thread-safe.
 */
class RoadCache(private val dir: File) {
    private val mem = object : LinkedHashMap<Tile, RoadTile>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Tile, RoadTile>?): Boolean = size > MAX_IN_MEMORY
    }

    /** The tile if it is loaded already; never touches the disk. */
    @Synchronized
    fun inMemory(tile: Tile): RoadTile? = mem[tile]

    /** The tile from memory or from its file (blocking). */
    fun load(tile: Tile): RoadTile? {
        inMemory(tile)?.let { return it }
        val f = file(tile)
        if (!f.isFile) return null
        val t = runCatching { RoadTileCodec.decode(f.readBytes()) }.getOrNull()
        if (t == null || t.tile != tile) {
            f.delete() // damaged: fetch it again
            return null
        }
        f.setLastModified(System.currentTimeMillis()) // "last used", for pruning
        synchronized(this) { mem[tile] = t }
        return t
    }

    fun put(t: RoadTile) {
        synchronized(this) { mem[t.tile] = t }
        runCatching {
            val f = file(t.tile)
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            tmp.writeBytes(RoadTileCodec.encode(t))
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

    /** Number of tiles and bytes on disk. */
    fun diskUse(): Pair<Int, Long> = files().let { list -> list.count { it.name.endsWith(".bin") } to list.sumOf { it.length() } }

    /** Deletes leftovers of interrupted writes and, above [maxBytes], the tiles not used for longest. */
    fun prune(maxBytes: Long = MAX_DISK_BYTES) {
        val all = files()
        all.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
        val tiles = all.filter { it.name.endsWith(".bin") }.sortedBy { it.lastModified() }
        var total = tiles.sumOf { it.length() }
        for (f in tiles) {
            if (total <= maxBytes) break
            total -= f.length()
            f.delete()
        }
    }

    private fun file(tile: Tile) = File(dir, "${GeoMath.ZOOM}/${tile.x}_${tile.y}.bin")

    companion object {
        const val MAX_IN_MEMORY = 16
        const val MAX_DISK_BYTES = 200L * 1024 * 1024
    }
}
