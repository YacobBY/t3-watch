package dev.leynier.wearcode.mobile.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLException

/**
 * A connection to a watch's wireless debugging port, for a phone that is already paired
 * ([AdbPairing]). Runs one service at a time, which is all an install needs.
 */
class AdbConnection private constructor(private val socket: Socket, private val input: DataInputStream, private val output: OutputStream, private val maxPayload: Int) : Closeable {
    private var lastId = 0

    /**
     * Runs an adb service such as `exec:getprop` and returns what it printed. [stdin] is sent to it
     * first; [onSent] reports how many of its bytes the watch has taken.
     */
    fun run(service: String, stdin: InputStream? = null, onSent: (Long) -> Unit = {}): ByteArray {
        val id = ++lastId
        val printed = ByteArrayOutputStream()
        write(output, OPEN, id, 0, service.encodeToByteArray() + 0)
        var remote = 0
        var open = true

        /** Handles packets until the watch confirms our last one, or closes the stream. */
        fun waitForReady() {
            while (open) {
                val packet = read(input)
                if (packet.arg1 != id) continue
                when (packet.command) {
                    OKAY -> { remote = packet.arg0; return }
                    WRTE -> { printed.write(packet.payload); write(output, OKAY, id, packet.arg0) }
                    CLSE -> open = false
                }
            }
        }

        waitForReady()
        if (!open && remote == 0) throw AdbException("The watch refused: ${service.substringBefore(' ')}")
        if (stdin != null) {
            val buffer = ByteArray(maxPayload)
            var sent = 0L
            while (open) {
                val count = stdin.read(buffer)
                if (count < 0) break
                write(output, WRTE, id, remote, buffer, count)
                waitForReady()
                sent += count
                onSent(sent)
            }
        }
        while (open) waitForReady()
        // The watch may already be gone, for example after switching wireless debugging off.
        runCatching { write(output, CLSE, id, remote) }
        return printed.toByteArray()
    }

    fun shell(command: String): String = run("exec:$command").decodeToString().trim()

    override fun close() = socket.close()

    private class Packet(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    companion object {
        private const val CNXN = 0x4e584e43
        private const val STLS = 0x534c5453
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val WRTE = 0x45545257
        private const val CLSE = 0x45534c43
        private const val VERSION = 0x01000001
        private const val STLS_VERSION = 0x01000000
        private const val MAX_PAYLOAD = 256 * 1024
        private val BANNER = "host::features=cmd,shell_v2\u0000".encodeToByteArray()

        fun connect(host: String, port: Int, key: AdbKey, tls: AdbTls = AdbTls.Platform): AdbConnection {
            val plain = openSocket(host, port)
            try {
                write(plain.outputStream, CNXN, VERSION, MAX_PAYLOAD, BANNER)
                if (read(DataInputStream(plain.inputStream)).command != STLS) throw AdbException("That port is not wireless debugging")
                write(plain.outputStream, STLS, STLS_VERSION, 0)
                val secure = tls.wrap(plain, host, port, key)
                val input = DataInputStream(secure.inputStream)
                // With TLS 1.3 the watch turns an unknown key down only after the handshake.
                val hello = try {
                    read(input)
                } catch (e: SSLException) {
                    throw NotPairedException(e)
                } catch (e: EOFException) {
                    throw NotPairedException(e)
                } catch (e: SocketException) {
                    throw NotPairedException(e)
                }
                if (hello.command != CNXN) throw NotPairedException()
                return AdbConnection(secure, input, secure.outputStream, minOf(MAX_PAYLOAD, hello.arg1))
            } catch (e: Exception) {
                runCatching { plain.close() }
                throw e
            }
        }

        private fun write(output: OutputStream, command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0), size: Int = payload.size) {
            val packet = ByteBuffer.allocate(24 + size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(command).putInt(arg0).putInt(arg1).putInt(size)
                .putInt(payload.sumOfBytes(size)).putInt(command.inv())
                .put(payload, 0, size)
            output.write(packet.array())
            output.flush()
        }

        private fun ByteArray.sumOfBytes(size: Int): Int {
            var sum = 0
            for (i in 0 until size) sum += this[i].toInt() and 0xFF
            return sum
        }

        private fun read(input: DataInputStream): Packet {
            val header = ByteBuffer.wrap(ByteArray(24).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            val command = header.getInt()
            val arg0 = header.getInt()
            val arg1 = header.getInt()
            val size = header.getInt()
            header.getInt()
            if (header.getInt() != command.inv() || size !in 0..16 * 1024 * 1024) throw IOException("Unexpected data from the watch")
            return Packet(command, arg0, arg1, ByteArray(size).also(input::readFully))
        }
    }
}
