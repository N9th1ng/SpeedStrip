package app.speedstrip.car

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** An ADB failure with a cause the app can explain to the user. */
class AdbFailure(val kind: Kind, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Kind {
        /** Nothing listens on the port (ADB switched off). */
        PORT_CLOSED,
        /** The port accepted the connection but never answered the ADB greeting. */
        NO_HELLO,
        /** adbd asked for TLS (wireless-debugging mode), which this client does not speak. */
        TLS_REQUIRED,
        /** The key is unknown and nobody confirmed "Allow USB debugging" in time. */
        PROMPT_TIMEOUT,
        /** The key is not trusted for good and this connection may not ask (see `allowPrompt`). */
        NOT_TRUSTED,
        /** The user (or adbd) refused the key. */
        REJECTED,
        /** Anything else unexpected in the protocol. */
        PROTOCOL,
    }
}

/**
 * Minimal ADB client over TCP, written from the AOSP protocol (system/core/adb/protocol.txt) with the
 * parameters BYDMate uses successfully on DiLink 5: protocol version 0x01000001, 256 KiB packets,
 * RSA token signature, and only the plain `shell:` service (no shell v2).
 *
 * One link runs one thing at a time: [exec] calls are serialized; a link given to [openStream]
 * belongs to that stream until closed.
 */
class AdbLink private constructor(private val socket: Socket) : Closeable {
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output = BufferedOutputStream(socket.getOutputStream())
    private var nextLocalId = 1

    /** adbd's CNXN banner, e.g. "device::ro.product.name=...;features=...". */
    var banner: String = ""
        private set

    val isClosed: Boolean get() = socket.isClosed

    private class Packet(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    /** Runs `shell:<command>` and returns its output (stdout+stderr, '\r' removed). */
    @Synchronized
    fun exec(command: String, timeoutMs: Int = EXEC_TIMEOUT_MS): String {
        val localId = nextLocalId++
        socket.soTimeout = timeoutMs
        try {
            write(A_OPEN, localId, 0, "shell:$command\u0000".toByteArray(Charsets.UTF_8))
            val out = ByteArrayOutputStream()
            var remoteId = 0
            while (true) {
                val p = readPacket()
                when (p.command) {
                    A_OKAY -> if (p.arg1 == localId && remoteId == 0) remoteId = p.arg0
                    A_WRTE -> {
                        if (p.arg1 == localId) out.write(p.payload)
                        write(A_OKAY, p.arg1, p.arg0, EMPTY)
                    }
                    A_CLSE -> if (p.arg1 == localId) {
                        if (remoteId == 0) throw AdbFailure(AdbFailure.Kind.PROTOCOL, "adbd отказал в запуске shell")
                        return out.toString("UTF-8").replace("\r", "")
                    }
                }
            }
        } finally {
            if (!socket.isClosed) runCatching { socket.soTimeout = IDLE_TIMEOUT_MS }
        }
    }

    /** Starts `shell:<command>` and hands this link over to the returned line reader. */
    @Synchronized
    fun openStream(command: String, readTimeoutMs: Int): ShellStream {
        val localId = nextLocalId++
        socket.soTimeout = readTimeoutMs
        write(A_OPEN, localId, 0, "shell:$command\u0000".toByteArray(Charsets.UTF_8))
        while (true) {
            val p = readPacket()
            if (p.command == A_OKAY && p.arg1 == localId) return ShellStream(localId)
            if (p.command == A_CLSE && p.arg1 == localId) {
                throw AdbFailure(AdbFailure.Kind.PROTOCOL, "adbd отказал в запуске shell")
            }
        }
    }

    /**
     * Line reader over one shell stream. After the command has ended the link can run the next
     * stream; closing a stream that is still running closes the whole link (the only way to
     * interrupt a blocked read).
     */
    inner class ShellStream internal constructor(private val localId: Int) : Closeable {
        private val pending = StringBuilder()
        private var eof = false

        /** Next line without the line break, or null when the command has ended. */
        fun readLine(): String? {
            while (true) {
                val nl = pending.indexOf("\n")
                if (nl >= 0) {
                    val line = pending.substring(0, nl).trimEnd('\r')
                    pending.delete(0, nl + 1)
                    return line
                }
                if (eof) {
                    if (pending.isEmpty()) return null
                    return pending.toString().also { pending.setLength(0) }
                }
                val p = readPacket()
                when (p.command) {
                    A_WRTE -> {
                        if (p.arg1 == localId) pending.append(String(p.payload, Charsets.UTF_8))
                        write(A_OKAY, p.arg1, p.arg0, EMPTY)
                    }
                    A_CLSE -> if (p.arg1 == localId) eof = true
                }
            }
        }

        override fun close() {
            if (!eof) this@AdbLink.close()
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }

    @Synchronized
    private fun write(command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(arg0).putInt(arg1)
            .putInt(payload.size).putInt(checksum(payload)).putInt(command.inv())
        output.write(header.array())
        output.write(payload)
        output.flush()
    }

    private fun readPacket(): Packet {
        val header = ByteArray(HEADER_SIZE)
        input.readFully(header)
        val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = b.int
        val arg0 = b.int
        val arg1 = b.int
        val length = b.int
        b.int // checksum: not needed on read
        val magic = b.int
        if (magic != command.inv()) throw AdbFailure(AdbFailure.Kind.PROTOCOL, "повреждённый пакет от adbd")
        if (length < 0 || length > MAX_READ_PAYLOAD) {
            throw AdbFailure(AdbFailure.Kind.PROTOCOL, "слишком большой пакет от adbd: $length байт")
        }
        val payload = ByteArray(length)
        input.readFully(payload)
        return Packet(command, arg0, arg1, payload)
    }

    companion object {
        const val A_CNXN = 0x4E584E43
        const val A_AUTH = 0x48545541
        const val A_OPEN = 0x4E45504F
        const val A_OKAY = 0x59414B4F
        const val A_CLSE = 0x45534C43
        const val A_WRTE = 0x45545257
        const val A_STLS = 0x534C5453
        const val VERSION = 0x01000001
        const val MAX_PAYLOAD = 256 * 1024
        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3

        const val CONNECT_TIMEOUT_MS = 3_000
        const val HELLO_TIMEOUT_MS = 10_000
        const val EXEC_TIMEOUT_MS = 30_000
        const val IDLE_TIMEOUT_MS = 60_000
        private const val HEADER_SIZE = 24
        private const val MAX_READ_PAYLOAD = 1024 * 1024
        private val EMPTY = ByteArray(0)

        fun checksum(payload: ByteArray): Int = payload.sumOf { it.toInt() and 0xFF }

        /**
         * Connects and authenticates. [onStep] reports each stage (shown in the app's journal), so a
         * failure on the car says exactly where it stopped. With [allowPrompt] false an untrusted key
         * fails at once with [AdbFailure.Kind.NOT_TRUSTED] instead of raising another "Allow" dialog.
         */
        fun connect(
            keys: AdbKeys,
            host: String,
            port: Int,
            promptTimeoutMs: Int,
            helloTimeoutMs: Int = HELLO_TIMEOUT_MS,
            allowPrompt: Boolean = true,
            onStep: (String) -> Unit = {},
        ): AdbLink {
            val socket = Socket()
            try {
                try {
                    socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                } catch (e: IOException) {
                    throw AdbFailure(AdbFailure.Kind.PORT_CLOSED, "порт $port закрыт: ${e.message}", e)
                }
                socket.tcpNoDelay = true
                socket.soTimeout = helloTimeoutMs
                val link = AdbLink(socket)
                link.write(A_CNXN, VERSION, MAX_PAYLOAD, "host::\u0000".toByteArray(Charsets.UTF_8))
                var p = try {
                    link.readPacket()
                } catch (e: SocketTimeoutException) {
                    throw AdbFailure(
                        AdbFailure.Kind.NO_HELLO,
                        "порт $port открыт, но не ответил на приветствие ADB за ${helloTimeoutMs / 1000} с", e,
                    )
                } catch (e: EOFException) {
                    throw AdbFailure(AdbFailure.Kind.NO_HELLO, "порт $port закрыл соединение сразу после приветствия", e)
                }
                if (p.command == A_STLS) {
                    throw AdbFailure(AdbFailure.Kind.TLS_REQUIRED, "adbd требует TLS (режим «беспроводная отладка»)")
                }
                if (p.command == A_AUTH && p.arg0 == AUTH_TOKEN) {
                    link.write(A_AUTH, AUTH_SIGNATURE, 0, keys.sign(p.payload))
                    p = link.readPacket()
                    if (p.command == A_AUTH && p.arg0 == AUTH_TOKEN) {
                        if (!allowPrompt) {
                            throw AdbFailure(AdbFailure.Kind.NOT_TRUSTED, "ключ приложения не разрешён «всегда»")
                        }
                        onStep("ключ приложения ещё не разрешён — на экране должен появиться запрос «Разрешить отладку»")
                        link.write(A_AUTH, AUTH_RSAPUBLICKEY, 0, keys.publicKeyPayload)
                        socket.soTimeout = promptTimeoutMs
                        p = try {
                            link.readPacket()
                        } catch (e: SocketTimeoutException) {
                            throw AdbFailure(
                                AdbFailure.Kind.PROMPT_TIMEOUT,
                                "запрос «Разрешить отладку» не подтверждён за ${promptTimeoutMs / 1000} с", e,
                            )
                        } catch (e: EOFException) {
                            throw AdbFailure(AdbFailure.Kind.REJECTED, "отладка отклонена (adbd закрыл соединение)", e)
                        }
                        if (p.command == A_AUTH) throw AdbFailure(AdbFailure.Kind.REJECTED, "ключ приложения отклонён")
                    }
                }
                if (p.command != A_CNXN) {
                    throw AdbFailure(AdbFailure.Kind.PROTOCOL, "неожиданный ответ adbd: 0x${Integer.toHexString(p.command)}")
                }
                link.banner = String(p.payload, Charsets.UTF_8).trimEnd('\u0000')
                socket.soTimeout = IDLE_TIMEOUT_MS
                return link
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw if (e is IOException) e else AdbFailure(AdbFailure.Kind.PROTOCOL, "${e.javaClass.simpleName}: ${e.message}", e)
            }
        }
    }
}
