package app.speedstrip.navi

import org.junit.Assert.assertEquals
import org.junit.Test

class ArrowSideTest {
    private val size = 48

    /** A picture from rows of text: '#' is an opaque pixel. Each character is 4 x 4 pixels. */
    private fun picture(vararg rows: String): BooleanArray {
        val out = BooleanArray(size * size)
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { c, ch ->
                if (ch == '#') for (y in r * 4 until r * 4 + 4) for (x in c * 4 until c * 4 + 4) out[y * size + x] = true
            }
        }
        return out
    }

    private val right = arrayOf(
        "............",
        ".......#....",
        ".......##...",
        "..#########.",
        "..#########.",
        "..##...##...",
        "..##...#....",
        "..##........",
        "..##........",
        "..##........",
        "..##........",
        "............",
    )

    private val straight = arrayOf(
        "............",
        ".....##.....",
        "....####....",
        "...######...",
        ".....##.....",
        ".....##.....",
        ".....##.....",
        ".....##.....",
        ".....##.....",
        ".....##.....",
        ".....##.....",
        "............",
    )

    @Test fun readsTheSideOfATurn() {
        assertEquals(Side.RIGHT, ArrowSide.of(picture(*right), size, size))
        val left = right.map { it.reversed() }.toTypedArray()
        assertEquals(Side.LEFT, ArrowSide.of(picture(*left), size, size))
    }

    @Test fun straightOrEmptyIsUnknown() {
        assertEquals(Side.UNKNOWN, ArrowSide.of(picture(*straight), size, size))
        assertEquals(Side.UNKNOWN, ArrowSide.of(BooleanArray(size * size), size, size))
        assertEquals(Side.UNKNOWN, ArrowSide.of(BooleanArray(4), size, size))
    }
}
