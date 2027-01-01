package dev.leynier.wearcode.mobile.adb

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What `adb pair host:port code` does: after it, the watch accepts [AdbKey] on its wireless debugging port. */
object AdbPairing {
    private const val VERSION: Byte = 1
    private const val TYPE_SPAKE2: Byte = 0
    private const val TYPE_PEER_INFO: Byte = 1
    private const val PEER_INFO_SIZE = 8192
    private const val EXPORT_LABEL = "adb-label\u0000"
    private const val EXPORT_SIZE = 64

    fun pair(host: String, port: Int, code: String, key: AdbKey, tls: AdbTls = AdbTls.Platform) {
        openSocket(host, port).use { plain ->
            plain.soTimeout = 15_000
            val socket = tls.wrap(plain, host, port, key)
            val input = DataInputStream(socket.inputStream)
            val output = socket.outputStream

            val spake = Spake2(Spake2.Role.CLIENT, code.encodeToByteArray() + tls.exportKey(socket, EXPORT_LABEL, EXPORT_SIZE))
            output.write(packet(TYPE_SPAKE2, spake.message))
            output.flush()
            val cipher = PairingCipher(spake.process(read(input, TYPE_SPAKE2)))

            // Type 0 (an RSA public key), then the key line, padded with zeros.
            val mine = ByteArray(PEER_INFO_SIZE)
            key.authorizedLine().encodeToByteArray().copyInto(mine, destinationOffset = 1)
            try {
                output.write(packet(TYPE_PEER_INFO, cipher.encrypt(mine)))
                output.flush()
                cipher.decrypt(read(input, TYPE_PEER_INFO))
            } catch (e: GeneralSecurityException) {
                throw WrongCodeException(e)
            } catch (e: EOFException) {
                // A watch that cannot decrypt our half hangs up.
                throw WrongCodeException(e)
            } catch (e: IOException) {
                if (e is AdbException || e is java.net.SocketTimeoutException) throw e
                throw WrongCodeException(e)
            }
        }
    }

    private fun packet(type: Byte, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(6 + payload.size).order(ByteOrder.BIG_ENDIAN).put(VERSION).put(type).putInt(payload.size).put(payload).array()

    private fun read(input: DataInputStream, expected: Byte): ByteArray {
        val version = input.readByte()
        val type = input.readByte()
        val size = input.readInt()
        if (version != VERSION || type != expected || size !in 1..PEER_INFO_SIZE * 2) throw AdbException("Unexpected pairing answer from the watch")
        return ByteArray(size).also(input::readFully)
    }
}

/** AES-128-GCM with a counter as the nonce, one per direction. */
internal class PairingCipher(sharedKey: ByteArray) {
    private val key = SecretKeySpec(hkdf(sharedKey, "adb pairing_auth aes-128-gcm key", 16), "AES")
    private var sent = 0L
    private var received = 0L

    fun encrypt(plain: ByteArray): ByteArray = run(Cipher.ENCRYPT_MODE, sent++, plain)
    fun decrypt(sealed: ByteArray): ByteArray = run(Cipher.DECRYPT_MODE, received++, sealed)

    private fun run(mode: Int, counter: Long, bytes: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(counter).array()
        init(mode, key, GCMParameterSpec(128, nonce))
        doFinal(bytes)
    }

    /** HKDF-SHA256 without a salt; one block is enough for [size] bytes. */
    private fun hkdf(secret: ByteArray, info: String, size: Int): ByteArray {
        fun hmac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }
        return hmac(hmac(ByteArray(32), secret), info.encodeToByteArray() + 1).copyOf(size)
    }
}
