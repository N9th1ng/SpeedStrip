package app.speedstrip.map

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RoadCacheTest {
    private val dir: File = Files.createTempDirectory("speedstrip-roads").toFile()

    @After fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun roads(x: Int) = TestRoads.tile(TestRoads.way(1, 0.0 to 0.0, 0.0 to 100.0, name = "Улица"), tile = Tile(x, 7))

    @Test fun keepsLayersApartAndSurvivesARestart() {
        val cache = RoadCache(dir)
        val tile = Tile(3, 7)
        cache.put(roads(3))
        cache.put(ShapeTile(tile, 5L, Layer.LAND, arrayOf(emptyArray(), emptyArray()), IntArray(0)))
        assertNotNull(cache.roads(tile))
        assertEquals(Layer.LAND, cache.inMemory(Layer.LAND, tile)!!.layer)
        assertNull(cache.inMemory(Layer.BUILDINGS, tile))
        assertEquals(1 to true, cache.diskUse().let { it.first to (it.second > 0) })

        val again = RoadCache(dir)
        assertNull(again.roads(tile)) // not in memory yet
        assertTrue(again.onDisk(Need(Layer.ROADS, tile)))
        assertEquals("Улица", (again.load(Need(Layer.ROADS, tile)) as RoadTile).names.single())
        assertNotNull(again.roads(tile))
        assertFalse(again.onDisk(Need(Layer.YARDS, tile)))
    }

    @Test fun anAreaDownloadGoesToDiskOnly() {
        val cache = RoadCache(dir)
        cache.put(roads(4), keepInMemory = false)
        assertNull(cache.roads(Tile(4, 7)))
        assertTrue(cache.onDisk(Need(Layer.ROADS, Tile(4, 7))))
    }

    @Test fun pruningDropsOldFormatFilesAndTheLeastRecentlyUsed() {
        val cache = RoadCache(dir)
        for (x in 1..3) cache.put(roads(x))
        val files = File(dir, "13").listFiles()!!.sortedBy { it.name }
        assertEquals(3, files.size)
        // Tile 2 was used long ago, tile 1 a little ago, tile 3 just now.
        File(dir, "13/2_7.r2").setLastModified(1_000_000L)
        File(dir, "13/1_7.r2").setLastModified(2_000_000L)
        File(dir, "13/9_9.bin").writeBytes(ByteArray(100)) // a tile of version 0.7
        File(dir, "13/3_7.r2.tmp").writeBytes(ByteArray(10)) // a write cut short
        val one = files[0].length()
        cache.prune(maxBytes = one * 2)
        assertEquals(listOf("1_7.r2", "3_7.r2"), File(dir, "13").list()!!.sorted())
        cache.prune(maxBytes = one)
        assertEquals(listOf("3_7.r2"), File(dir, "13").list()!!.sorted())
    }

    @Test fun aDamagedFileIsDeletedAndReadsAsMissing() {
        val cache = RoadCache(dir)
        cache.put(roads(5), keepInMemory = false)
        val f = File(dir, "13/5_7.r2")
        f.writeBytes(f.readBytes().copyOf(20))
        assertNull(cache.load(Need(Layer.ROADS, Tile(5, 7))))
        assertFalse(f.exists())
    }
}
