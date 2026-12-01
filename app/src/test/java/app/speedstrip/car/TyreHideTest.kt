package app.speedstrip.car

import app.speedstrip.car.TyreHide.Reply
import app.speedstrip.car.TyreHide.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TyreHideTest {
    @Test fun commands() {
        assertEquals(
            "service call autoservice 6 i32 1007 i32 1138753594 i32 2 2>&1",
            TyreHide.writeCommand(1007, 1138753594, TyreHide.NAVI_OPEN),
        )
        assertEquals("service call autoservice 5 i32 1011 i32 -5 2>&1", TyreHide.readCommand(1011, -5))
    }

    @Test fun parsesServiceCallOutput() {
        assertEquals(Reply.Words(0, 2), TyreHide.parseReply("Result: Parcel(00000000 00000002   '........')\n"))
        assertEquals(Reply.Words(0, null), TyreHide.parseReply("Result: Parcel(00000000    '....')"))
        // A negative value, and the ASCII column must not be read as numbers.
        assertEquals(Reply.Words(0, -10011), TyreHide.parseReply("Result: Parcel(00000000 ffffd8e5   'deadbeef')"))
        val dump = "Result: Parcel(\n  0x00000000: 00000000 00000004 00000001 00000002 '................'\n" +
            "  0x00000010: 00000003                            '....            ')"
        assertEquals(Reply.Words(0, 4), TyreHide.parseReply(dump))
        assertTrue((TyreHide.parseReply("Result: Parcel(ffffffff 00000000 '........')") as Reply.Words).accepted.not())
        assertEquals(Reply.NoService, TyreHide.parseReply("service: Service autoservice does not exist"))
        assertTrue(TyreHide.parseReply("Result: Parcel(NULL)") is Reply.Bad)
        assertTrue(TyreHide.parseReply("") is Reply.Bad)
    }

    @Test fun writeAndReadReplies() {
        // The Han answers 1 to a write that worked (seen on 2026-12-01), other firmware 0.
        assertTrue(Reply.Words(1, null).accepted)
        assertTrue(Reply.Words(0, 0).accepted)
        assertFalse(Reply.Words(-10011, null).accepted)
        // A read is good only with a zero first word.
        assertEquals(4, Reply.Words(0, 4).read)
        assertNull(Reply.Words(1, 4).read)
        assertNull(Reply.Words(0, null).read)
        assertEquals("принято (ответ 1)", TyreHide.describe(Reply.Words(1, null)))
        assertEquals("отказ (ответ -1 0)", TyreHide.describe(Reply.Words(-1, 0)))
    }

    @Test fun markerRoundTrip() {
        val list = listOf(
            TyreHide.Restore(TyreHide.KEY_NAVI, 1007, 1138753594, 4),
            TyreHide.Restore(TyreHide.KEY_SCREEN, 1023, -1276174357, 1),
        )
        assertEquals(list, TyreHide.decodeMarker(TyreHide.encodeMarker(list)))
        assertEquals(emptyList<TyreHide.Restore>(), TyreHide.decodeMarker(null))
        assertEquals(emptyList<TyreHide.Restore>(), TyreHide.decodeMarker("rubbish;1:2"))
    }

    @Test fun restoreValues() {
        assertEquals(4, TyreHide.restoreValue(TyreHide.NAVI, asFound = 2)) // always back to "closed"
        assertEquals(4, TyreHide.restoreValue(TyreHide.NAVI, asFound = null))
        assertEquals(1, TyreHide.restoreValue(TyreHide.SCREEN, asFound = 1))
        assertNull(TyreHide.restoreValue(TyreHide.SCREEN, asFound = null)) // unknown layout: do not touch it
        assertNull(TyreHide.restoreValue(TyreHide.SCREEN, asFound = 3)) // already ours: nothing known to go back to
        assertEquals(0, TyreHide.restoreValue(TyreHide.CAN_NAVI, asFound = null))
        assertEquals(0, TyreHide.restoreValue(TyreHide.ISA, asFound = 1))
    }

    @Test fun holdsTheStatusOpen() {
        fun step(want: Boolean, marker: Boolean, status: Int?, since: Long, refused: Int = 0) =
            TyreHide.step(want, marker, status, since, refused)
        assertEquals(Step.IDLE, step(want = false, marker = false, status = 4, since = 99_999))
        assertEquals(Step.OPEN, step(want = true, marker = false, status = 4, since = 99_999))
        assertEquals(Step.IDLE, step(want = true, marker = true, status = 2, since = 99_999))
        // The car dropped it: write again, but not in a tight loop.
        assertEquals(Step.IDLE, step(want = true, marker = true, status = 4, since = 300))
        assertEquals(Step.OPEN, step(want = true, marker = true, status = 4, since = 1_000))
        // Unreadable status: blind rewrite every few seconds.
        assertEquals(Step.IDLE, step(want = true, marker = true, status = null, since = 3_000))
        assertEquals(Step.OPEN, step(want = true, marker = true, status = null, since = 4_000))
    }

    @Test fun restoresAndGivesUp() {
        assertEquals(Step.RESTORE, TyreHide.step(false, true, 2, 99_999, 0))
        assertEquals(Step.IDLE, TyreHide.step(false, true, 2, 500, 0)) // a failed restore is retried, not hammered
        // The car keeps refusing: stop writing and put things back.
        assertEquals(Step.RESTORE, TyreHide.step(true, true, 4, 99_999, TyreHide.MAX_REFUSED))
        assertEquals(Step.IDLE, TyreHide.step(true, false, 4, 99_999, TyreHide.MAX_REFUSED))
        assertFalse(TyreHide.FLAGS.any { it.def.key == GearTracker.KEY })
    }
}
