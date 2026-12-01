package app.speedstrip.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class TileCodecTest {
    private val roads = RoadTile(
        Tile(4952, 2561), 1_700_000_000_000L,
        arrayOf("улица Покровка", "М-7"),
        arrayOf(
            RoadWay(5169713L, RoadTile.MAJOR, RoadWay.ONEWAY or RoadWay.LINK, 0, 1, intArrayOf(1, 2, 3, 4, 5, 6)),
            RoadWay(77L, RoadTile.MINOR, 0, -1, -1, intArrayOf(-557539000, 376208000, 557540000, -376209000)),
        ),
    )

    @Test fun roadsRoundTrip() {
        val back = TileCodec.decode(TileCodec.encode(roads)) as RoadTile
        assertEquals(roads.tile, back.tile)
        assertEquals(roads.fetchedAtMs, back.fetchedAtMs)
        assertArrayEquals(roads.names, back.names)
        assertEquals(2, back.ways.size)
        val w = back.ways[0]
        assertEquals(5169713L, w.id)
        assertEquals(RoadTile.MAJOR, w.cls)
        assertEquals(true, w.oneWay)
        assertEquals("улица Покровка", back.nameOf(w))
        assertArrayEquals(intArrayOf(1, 2, 3, 4, 5, 6), w.pts)
        assertNull(back.nameOf(back.ways[1]))
        assertEquals(3, back.segments)
        assertArrayEquals(intArrayOf(1, 2, 3, 4, 3, 4, 5, 6), back.classes[RoadTile.MAJOR])
    }

    @Test fun shapesRoundTrip() {
        val land = ShapeTile(
            Tile(1, 2), 5L, Layer.LAND,
            arrayOf(arrayOf(intArrayOf(1, 2, 3, 4, 5, 6)), arrayOf(intArrayOf(7, 8, 9, 10, 11, 12), intArrayOf(1, 1, 2, 2, 3, 3))),
            intArrayOf(1, 2, 3, 4),
        )
        val back = TileCodec.decode(TileCodec.encode(land)) as ShapeTile
        assertEquals(Layer.LAND, back.layer)
        assertEquals(1, back.rings[ShapeTile.GREEN].size)
        assertEquals(2, back.rings[ShapeTile.WATER].size)
        assertArrayEquals(intArrayOf(1, 1, 2, 2, 3, 3), back.rings[ShapeTile.WATER][1])
        assertArrayEquals(intArrayOf(1, 2, 3, 4), back.lines)
    }

    @Test fun damagedFilesReadAsNull() {
        val bytes = TileCodec.encode(roads)
        assertNull(TileCodec.decode(bytes.copyOf(bytes.size - 5))) // cut short
        assertNull(TileCodec.decode(ByteArray(0)))
        assertNull(TileCodec.decode(bytes.copyOf().also { it[0] = 0 })) // wrong signature
        assertNull(TileCodec.decode(bytes + byteArrayOf(1, 2, 3)))
    }

    /** A cache file of version 0.7: signature, length, version 1. */
    @Test fun oldFilesAreNotTiles() {
        val body = ByteArrayOutputStream()
        DataOutputStream(body).use { o ->
            o.writeInt(1)
            o.writeInt(4952)
            o.writeInt(2561)
            o.writeLong(0L)
            o.writeInt(3)
            repeat(3) { o.writeInt(0) }
        }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { o ->
            o.writeInt(0x53535254)
            o.writeInt(body.size())
            o.write(body.toByteArray())
        }
        assertNull(TileCodec.decode(out.toByteArray()))
    }

    @Test fun arrowsAlongOneWayStreets() {
        val t = TestRoads.tile(
            TestRoads.way(1, 0.0 to 0.0, 0.0 to 200.0, oneWay = true),
            TestRoads.way(2, 50.0 to 0.0, 50.0 to 200.0),
            TestRoads.way(3, 90.0 to 0.0, 90.0 to 200.0, oneWay = true, cls = RoadTile.MAJOR),
        )
        val a = t.chevrons
        assertEquals(2 * 2 * 4, a.size) // arrows at 45 m and 135 m, two segments each
        // The tip of the first arrow is 45 m north of the start; an arm starts 7 m behind and 4.9 m aside.
        assertEquals(45.0, TestRoads.north(a[2]), 0.05)
        assertEquals(0.0, TestRoads.east(a[3]), 0.05)
        assertEquals(38.0, TestRoads.north(a[0]), 0.05)
        assertEquals(4.9, Math.abs(TestRoads.east(a[1])), 0.05)
    }
}
