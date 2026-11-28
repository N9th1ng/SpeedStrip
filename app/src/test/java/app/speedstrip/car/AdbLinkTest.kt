package app.speedstrip.car

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.DataInputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/** Talks to a small adbd stand-in over a real socket: handshake variants, commands and streams. */
class AdbLinkTest {
    private val keys = AdbKeys.loadOrCreate(Files.createTempDirectory("adbkeys").toFile())
    private var adbd: FakeAdbd? = null

    @After fun tearDown() {
        adbd?.stop()
    }

    @Test fun unknownKeyPromptsThenRunsCommand() {
        var receivedKey: ByteArray? = null
        val d = FakeAdbd(trusted = null, onPublicKey = { receivedKey = it; PromptAnswer.ACCEPT }).also { adbd = it }
        val steps = mutableListOf<String>()
        val link = AdbLink.connect(keys, "127.0.0.1", d.port, promptTimeoutMs = 5_000) { steps += it }
        assertEquals(1, steps.size) // the "allow debugging" step was reported
        assertEquals("device::fake", link.banner)
        assertEquals("hi\n", link.exec("echo hi"))
        assertEquals("second\n", link.exec("echo second")) // one link, several commands
        link.close()
        checkPublicKeyPayload(receivedKey!!, keys.publicKey)
    }

    @Test fun trustedKeyConnectsWithoutPrompt() {
        val d = FakeAdbd(trusted = keys.publicKey).also { adbd = it }
        val steps = mutableListOf<String>()
        val link = AdbLink.connect(keys, "127.0.0.1", d.port, promptTimeoutMs = 5_000) { steps += it }
        assertTrue(steps.isEmpty())
        assertEquals("hi\n", link.exec("echo hi"))
        link.close()
    }

    @Test fun streamReadsLinesSplitAcrossPackets() {
        val d = FakeAdbd(
            trusted = keys.publicKey,
            output = { listOf("SPEED 1.5\nSPE", "ED 2\r\nNODA", "TA 0x0000FFFF\n") },
        ).also { adbd = it }
        val stream = AdbLink.connect(keys, "127.0.0.1", d.port, 5_000).openStream("helper", 5_000)
        assertEquals("SPEED 1.5", stream.readLine())
        assertEquals("SPEED 2", stream.readLine())
        assertEquals("NODATA 0x0000FFFF", stream.readLine())
        assertNull(stream.readLine()) // command ended
        stream.close()
    }

    @Test fun silentPortIsNoHello() {
        val d = FakeAdbd(hello = Hello.SILENT).also { adbd = it }
        expectFailure(AdbFailure.Kind.NO_HELLO) {
            AdbLink.connect(keys, "127.0.0.1", d.port, promptTimeoutMs = 5_000, helloTimeoutMs = 300)
        }
    }

    @Test fun tlsRequestIsReported() {
        val d = FakeAdbd(hello = Hello.STLS).also { adbd = it }
        expectFailure(AdbFailure.Kind.TLS_REQUIRED) { AdbLink.connect(keys, "127.0.0.1", d.port, 5_000) }
    }

    @Test fun unansweredPromptTimesOut() {
        val d = FakeAdbd(trusted = null, onPublicKey = { PromptAnswer.SILENT }).also { adbd = it }
        expectFailure(AdbFailure.Kind.PROMPT_TIMEOUT) { AdbLink.connect(keys, "127.0.0.1", d.port, 300) }
    }

    @Test fun extraLinkNeverAsksAgain() {
        // An untrusted key on a link that may not prompt fails at once, without sending the key.
        var asked = false
        val d = FakeAdbd(trusted = null, onPublicKey = { asked = true; PromptAnswer.ACCEPT }).also { adbd = it }
        expectFailure(AdbFailure.Kind.NOT_TRUSTED) {
            AdbLink.connect(keys, "127.0.0.1", d.port, 5_000, allowPrompt = false)
        }
        assertTrue(!asked)
    }

    @Test fun linkRunsNextStreamAfterPreviousEnded() {
        val d = FakeAdbd(trusted = keys.publicKey, output = { cmd -> listOf("$cmd done\n") }).also { adbd = it }
        val link = AdbLink.connect(keys, "127.0.0.1", d.port, 5_000)
        val first = link.openStream("one", 5_000)
        assertEquals("one done", first.readLine())
        assertNull(first.readLine())
        first.close() // ended stream: the link stays usable
        val second = link.openStream("two", 5_000)
        assertEquals("two done", second.readLine())
        second.close()
        link.close()
    }

    @Test fun deniedPromptIsRejected() {
        val d = FakeAdbd(trusted = null, onPublicKey = { PromptAnswer.CLOSE }).also { adbd = it }
        expectFailure(AdbFailure.Kind.REJECTED) { AdbLink.connect(keys, "127.0.0.1", d.port, 5_000) }
    }

    @Test fun closedPortIsPortClosed() {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        expectFailure(AdbFailure.Kind.PORT_CLOSED) { AdbLink.connect(keys, "127.0.0.1", port, 5_000) }
    }

    @Test fun keyFileIsReusedAcrossLoads() {
        val dir = Files.createTempDirectory("adbkeys2").toFile()
        val a = AdbKeys.loadOrCreate(dir)
        val b = AdbKeys.loadOrCreate(dir)
        assertEquals(a.publicKey.modulus, b.publicKey.modulus)
    }

    private fun expectFailure(kind: AdbFailure.Kind, block: () -> Unit) {
        try {
            block()
            fail("expected $kind")
        } catch (e: AdbFailure) {
            assertEquals(e.message, kind, e.kind)
        }
    }

    /** The key must decode to Android's 524-byte mincrypt struct of exactly our public key. */
    private fun checkPublicKeyPayload(payload: ByteArray, key: RSAPublicKey) {
        assertEquals(0, payload.last().toInt()) // NUL-terminated
        val text = String(payload, 0, payload.size - 1, Charsets.UTF_8)
        val blob = Base64.getDecoder().decode(text.substringBefore(' '))
        assertEquals(524, blob.size)
        val b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, b.int)
        val n0inv = b.int.toLong() and 0xFFFFFFFFL
        var n = BigInteger.ZERO
        val words = LongArray(64) { b.int.toLong() and 0xFFFFFFFFL }
        for (i in 63 downTo 0) n = n.shiftLeft(32).add(BigInteger.valueOf(words[i]))
        assertEquals(key.modulus, n)
        assertEquals(0xFFFFFFFFL, (n0inv * words[0]) and 0xFFFFFFFFL) // n0inv * n[0] = -1 mod 2^32
        repeat(64) { b.int } // rr
        assertEquals(65537, b.int)
    }

    private enum class Hello { NORMAL, SILENT, STLS }
    private enum class PromptAnswer { ACCEPT, CLOSE, SILENT }

    /** One-connection adbd stand-in on a random local port. */
    private class FakeAdbd(
        private val trusted: RSAPublicKey? = null,
        private val hello: Hello = Hello.NORMAL,
        private val onPublicKey: (ByteArray) -> PromptAnswer = { PromptAnswer.ACCEPT },
        private val output: (String) -> List<String> = { cmd -> listOf(cmd.removePrefix("echo ") + "\n") },
    ) {
        private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port: Int get() = server.localPort
        @Volatile private var socket: Socket? = null
        private val thread = Thread { runCatching { serve() } }.apply { isDaemon = true; start() }

        fun stop() {
            runCatching { socket?.close() }
            runCatching { server.close() }
            thread.join(2_000)
        }

        private fun serve() {
            val s = server.accept().also { socket = it }
            val input = DataInputStream(s.getInputStream())
            val out = s.getOutputStream()
            val cnxn = read(input)
            check(cnxn.command == AdbLink.A_CNXN && cnxn.arg0 == AdbLink.VERSION && cnxn.arg1 == AdbLink.MAX_PAYLOAD)
            check(String(cnxn.payload) == "host::\u0000")
            when (hello) {
                Hello.SILENT -> { Thread.sleep(10_000); return }
                Hello.STLS -> { write(out, AdbLink.A_STLS, 0x01000000, 0, ByteArray(0)); Thread.sleep(2_000); return }
                Hello.NORMAL -> Unit
            }
            val token = ByteArray(20).also { SecureRandom().nextBytes(it) }
            write(out, AdbLink.A_AUTH, AdbLink.AUTH_TOKEN, 0, token)
            val sig = read(input)
            check(sig.command == AdbLink.A_AUTH && sig.arg0 == AdbLink.AUTH_SIGNATURE)
            if (trusted == null || !verify(trusted, token, sig.payload)) {
                write(out, AdbLink.A_AUTH, AdbLink.AUTH_TOKEN, 0, ByteArray(20).also { SecureRandom().nextBytes(it) })
                val pub = read(input)
                check(pub.command == AdbLink.A_AUTH && pub.arg0 == AdbLink.AUTH_RSAPUBLICKEY)
                when (onPublicKey(pub.payload)) {
                    PromptAnswer.CLOSE -> { s.close(); return }
                    PromptAnswer.SILENT -> { Thread.sleep(10_000); return }
                    PromptAnswer.ACCEPT -> Unit
                }
            }
            write(out, AdbLink.A_CNXN, 0x01000001, 256 * 1024, "device::fake\u0000".toByteArray())
            var nextRemote = 100
            while (true) {
                val p = read(input)
                if (p.command != AdbLink.A_OPEN) continue
                val service = String(p.payload).trimEnd('\u0000')
                check(service.startsWith("shell:")) { "only plain shell: is allowed, got $service" }
                val local = p.arg0
                val remote = nextRemote++
                write(out, AdbLink.A_OKAY, remote, local, ByteArray(0))
                for (chunk in output(service.removePrefix("shell:"))) {
                    write(out, AdbLink.A_WRTE, remote, local, chunk.toByteArray())
                    val ack = read(input)
                    check(ack.command == AdbLink.A_OKAY && ack.arg0 == local && ack.arg1 == remote)
                }
                write(out, AdbLink.A_CLSE, remote, local, ByteArray(0))
            }
        }

        private fun verify(key: RSAPublicKey, token: ByteArray, signature: ByteArray): Boolean {
            val v = Signature.getInstance("NONEwithRSA")
            v.initVerify(key)
            v.update(byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14))
            v.update(token)
            return v.verify(signature)
        }

        private class Pkt(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

        private fun read(input: DataInputStream): Pkt {
            val h = ByteArray(24).also { input.readFully(it) }
            val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = b.int
            val a0 = b.int
            val a1 = b.int
            val len = b.int
            val sum = b.int
            val magic = b.int
            check(magic == cmd.inv()) { "bad magic" }
            val payload = ByteArray(len).also { input.readFully(it) }
            check(sum == AdbLink.checksum(payload)) { "bad checksum" }
            return Pkt(cmd, a0, a1, payload)
        }

        private fun write(out: OutputStream, cmd: Int, a0: Int, a1: Int, payload: ByteArray) {
            val h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(cmd).putInt(a0).putInt(a1).putInt(payload.size)
                .putInt(AdbLink.checksum(payload)).putInt(cmd.inv())
            out.write(h.array())
            out.write(payload)
            out.flush()
        }
    }
}
