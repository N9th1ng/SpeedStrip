package app.speedstrip.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoadTileCodecTest {
    private val tile = RoadTile(
        Tile(4952, 2561), 1_700_000_000_000L,
        arrayOf(intArrayOf(1, 2, 3, 4, 5, 6, 7, 8), intArrayOf(), intArrayOf(-557539000, 376208000, 557540000, -376209000)),
    )

    @Test fun roundTrip() {
        val back = RoadTileCodec.decode(RoadTileCodec.encode(tile))!!
        assertEquals(tile.tile, back.tile)
        assertEquals(tile.fetchedAtMs, back.fetchedAtMs)
        for (c in 0 until RoadTile.CLASSES) assertArrayEquals(tile.classes[c], back.classes[c])
        assertEquals(3, back.segments)
    }

    @Test fun damagedFilesReadAsNull() {
        val bytes = RoadTileCodec.encode(tile)
        assertNull(RoadTileCodec.decode(bytes.copyOf(bytes.size - 5))) // cut short
        assertNull(RoadTileCodec.decode(ByteArray(0)))
        assertNull(RoadTileCodec.decode(bytes.copyOf().also { it[0] = 0 })) // wrong signature
        assertNull(RoadTileCodec.decode(bytes + byteArrayOf(1, 2, 3)))
    }
}
