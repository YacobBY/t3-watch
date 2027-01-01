package dev.leynier.wearcode.mobile.adb

import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** This phone's identity towards `adbd`: an RSA key the watch remembers once the code was right. */
class AdbKey private constructor(val privateKey: RSAPrivateCrtKey, private val name: String) {
    private val publicKey = KeyFactory.getInstance("RSA")
        .generatePublic(RSAPublicKeySpec(privateKey.modulus, privateKey.publicExponent)) as RSAPublicKey

    val certificate: X509Certificate by lazy(::selfSigned)

    /** The line `adbd` stores in its key file: Android's own RSA struct in Base64, then a name. */
    fun authorizedLine(): String {
        val words = BITS / 32
        val word = BigInteger.ONE.shiftLeft(32)
        val modulus = privateKey.modulus
        val struct = ByteBuffer.allocate(4 + 4 + BITS / 8 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(words)
            .putInt((word - modulus.mod(word).modInverse(word)).toInt())
            .put(toLittleEndian(modulus, BITS / 8))
            .put(toLittleEndian(BigInteger.ONE.shiftLeft(BITS * 2).mod(modulus), BITS / 8))
            .putInt(privateKey.publicExponent.toInt())
        return Base64.getEncoder().encodeToString(struct.array()) + " " + name
    }

    /** TLS needs a certificate around the key; `adbd` only looks at the key inside. */
    private fun selfSigned(): X509Certificate {
        val algorithm = der(0x30, SHA256_WITH_RSA, der(0x05))
        val subject = der(0x30, der(0x31, der(0x30, COMMON_NAME, der(0x0C, "T3 Watch".encodeToByteArray()))))
        val body = der(
            0x30,
            der(0xA0, der(0x02, byteArrayOf(2))),
            der(0x02, byteArrayOf(1)),
            algorithm,
            subject,
            der(0x30, der(0x17, "200101000000Z".encodeToByteArray()), der(0x17, "491231235959Z".encodeToByteArray())),
            subject,
            publicKey.encoded,
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(body)
            sign()
        }
        val certificate = der(0x30, body, algorithm, der(0x03, byteArrayOf(0), signature))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certificate)) as X509Certificate
    }

    companion object {
        private const val BITS = 2048
        private val SHA256_WITH_RSA = der(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B))
        private val COMMON_NAME = der(0x06, byteArrayOf(0x55, 0x04, 0x03))

        fun generate(name: String = "T3-Watch@phone"): AdbKey {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(BITS) }.generateKeyPair()
            return AdbKey(pair.private as RSAPrivateCrtKey, name)
        }

        /** Reads the key from [file], or makes one there. Keep [file] in storage only this app can read. */
        fun loadOrCreate(file: File): AdbKey {
            runCatching {
                val spec = PKCS8EncodedKeySpec(file.readBytes())
                return AdbKey(KeyFactory.getInstance("RSA").generatePrivate(spec) as RSAPrivateCrtKey, "T3-Watch@phone")
            }
            return generate().also { key ->
                val fresh = File(file.path + ".new")
                fresh.writeBytes(key.privateKey.encoded)
                check(fresh.renameTo(file)) { "Could not save the key" }
            }
        }

        private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val size = parts.sumOf { it.size }
            val length = when {
                size < 0x80 -> byteArrayOf(size.toByte())
                size < 0x100 -> byteArrayOf(0x81.toByte(), size.toByte())
                else -> byteArrayOf(0x82.toByte(), (size shr 8).toByte(), size.toByte())
            }
            return parts.fold(byteArrayOf(tag.toByte()) + length) { all, part -> all + part }
        }
    }
}
