package app.speedstrip.helper

import app.speedstrip.car.BlindSpotSignals
import app.speedstrip.car.TyreHide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Off a BYD head unit there is no firmware catalog, so every signal uses its fallback number. */
class SignalPollerTest {
    private val out = mutableListOf<String>()

    @Test fun definesEverySignalWithFallbacksOffTheCar() {
        SignalPoller { out += it }
        assertEquals(BlindSpotSignals.CORE.size, out.count { it.startsWith("SIGDEF ") })
        assertTrue(out.toString(), "SIGDEF LCA_L 1038 1098907664 fallback" in out)
        assertTrue(out.toString(), "SIGDEF TURN 1004 950009900 fallback" in out)
        assertTrue(out.toString(), out.any { it.startsWith("SIGINFO ") })
    }

    @Test fun printsOnlyChanges() {
        val poller = SignalPoller { out += it }
        out.clear()
        var lca = 0
        val read: (Int, Int, Int) -> RawReply = { tx, _, fid ->
            assertEquals(BlindSpotSignals.TX_GET_INT, tx)
            if (fid == 1098907664) RawReply(lca, "") else RawReply(null, "status=-1")
        }
        assertFalse(poller.poll(0, read))
        assertTrue(out.toString(), "SIG LCA_L 0" in out)
        assertTrue(out.toString(), "SIG LCA_R ?status=-1" in out)
        out.clear()
        poller.poll(1, read)
        assertEquals(emptyList<String>(), out)
        lca = 2
        poller.poll(2, read)
        assertEquals(listOf("SIG LCA_L 2"), out)
    }

    @Test fun bsdModeReadsOnlyTheTwoLcaSignals() {
        val poller = SignalPoller(SignalPoller.BSD_KEYS) { out += it }
        assertEquals(
            listOf("SIGDEF LCA_L 1038 1098907664 fallback", "SIGDEF LCA_R 1038 1098907666 fallback"),
            out.filter { it.startsWith("SIGDEF ") },
        )
        val fids = mutableListOf<Int>()
        poller.poll(5) { _, _, fid ->
            fids += fid
            RawReply(0, "")
        }
        assertEquals(listOf(1098907664, 1098907666), fids)
    }

    @Test fun gearAndNaviFlagsAreReadOnEveryTick() {
        val poller = SignalPoller(SignalPoller.BSD_KEYS + "GEAR", TyreHide.DEFS) { out += it }
        assertEquals(
            listOf(
                "SIGDEF LCA_L 1038 1098907664 fallback", "SIGDEF LCA_R 1038 1098907666 fallback",
                "SIGDEF GEAR 1011 555745336 fallback", "SIGDEF NAVI_ST 1007 1138753594 fallback",
                "SIGDEF NAVI_SCREEN 1023 1276174357 fallback", "SIGDEF CAN_NAVI 1014 1083203624 fallback",
                "SIGDEF ISA_MAP 1014 1262485592 fallback",
            ),
            out.filter { it.startsWith("SIGDEF ") },
        )
        out.clear()
        poller.poll(3) { _, device, _ -> RawReply(if (device == 1007) 4 else 1, "") }
        assertTrue(out.toString(), "SIG NAVI_ST 4" in out && "SIG GEAR 1" in out)
        // Only the navigation flags, no blind-spot signal at all.
        out.clear()
        SignalPoller(emptySet(), TyreHide.DEFS) { out += it }
        assertEquals(4, out.count { it.startsWith("SIGDEF ") })
    }

    @Test fun stopLinesClearEverySignal() {
        val poller = SignalPoller(SignalPoller.BSD_KEYS) { out += it }
        // Sent when the helper gives up reading signals mid-session, so no level stays lit.
        assertEquals(listOf("SIG LCA_L ?stopped", "SIG LCA_R ?stopped"), poller.stopLines())
    }

    @Test fun deadServiceStopsThePoll() {
        val poller = SignalPoller { out += it }
        var reads = 0
        val dead = poller.poll(0) { _, _, _ ->
            reads++
            RawReply(null, "remote", dead = true)
        }
        assertTrue(dead)
        assertEquals(1, reads)
    }

    @Test fun failingSignalIsReadLessOften() {
        val poller = SignalPoller { out += it }
        var reads = 0
        val read: (Int, Int, Int) -> RawReply = { _, _, fid ->
            if (fid == 1098907664) reads++
            RawReply(null, "status=-1")
        }
        for (tick in 0L until 100L) poller.poll(tick, read)
        // 25 failed reads in a row, then only on every 25th tick (25, 50, 75).
        assertEquals(SignalPoller.FAILURES_BEFORE_SLOW + 3, reads)
    }
}
