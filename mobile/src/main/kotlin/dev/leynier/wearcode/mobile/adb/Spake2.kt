package dev.leynier.wearcode.mobile.adb

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * SPAKE2 over edwards25519 as BoringSSL implements it, which is what `adb pair` speaks: both sides
 * prove they know the six-digit code without sending it. Every value here is used for one pairing.
 */
internal class Spake2(private val role: Role, password: ByteArray, random: SecureRandom = SecureRandom()) {
    enum class Role(val label: String) { CLIENT("adb pair client\u0000"), SERVER("adb pair server\u0000") }

    private val passwordHash = sha512(password)
    private val passwordScalar = clearCofactor(littleEndian(passwordHash).mod(ORDER))
    private val secret = littleEndian(ByteArray(64).also(random::nextBytes)).mod(ORDER).shiftLeft(3)

    /** Sent to the other side. */
    val message: ByteArray = (BASE * secret + mask(role) * passwordScalar).encode()

    /** The 64-byte shared key; both sides only get the same one when the codes match. */
    fun process(theirMessage: ByteArray): ByteArray {
        val peer = Point.decode(theirMessage) ?: throw AdbException("The watch sent an invalid pairing message")
        val other = if (role == Role.CLIENT) Role.SERVER else Role.CLIENT
        val shared = ((peer + (mask(other) * passwordScalar).negated()) * secret).encode()
        val client = role == Role.CLIENT
        val sha = MessageDigest.getInstance("SHA-512")
        listOf(
            Role.CLIENT.label.encodeToByteArray(),
            Role.SERVER.label.encodeToByteArray(),
            if (client) message else theirMessage,
            if (client) theirMessage else message,
            shared,
            passwordHash,
        ).forEach { part ->
            sha.update(ByteArray(8) { i -> (part.size.toLong() ushr (8 * i)).toByte() })
            sha.update(part)
        }
        return sha.digest()
    }

    private fun mask(of: Role) = if (of == Role.CLIENT) M else N

    /** A point in extended coordinates (x = X/Z, y = Y/Z, xy = T/Z). */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
        operator fun plus(o: Point): Point {
            val a = ((y - x) * (o.y - o.x)).mod(P)
            val b = ((y + x) * (o.y + o.x)).mod(P)
            val c = (t * TWO_D).mod(P).multiply(o.t).mod(P)
            val d = (z * o.z).shiftLeft(1).mod(P)
            val e = b - a
            val f = d - c
            val g = d + c
            val h = b + a
            return Point((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
        }

        operator fun times(scalar: BigInteger): Point {
            var result = IDENTITY
            for (bit in scalar.bitLength() - 1 downTo 0) {
                result += result
                if (scalar.testBit(bit)) result += this
            }
            return result
        }

        fun negated() = Point(P - x, y, z, P - t)

        fun encode(): ByteArray {
            val inverse = z.modInverse(P)
            val affineX = (x * inverse).mod(P)
            val affineY = (y * inverse).mod(P)
            return toLittleEndian(if (affineX.testBit(0)) affineY.setBit(255) else affineY, 32)
        }

        companion object {
            val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

            fun decode(bytes: ByteArray): Point? {
                if (bytes.size != 32) return null
                val raw = littleEndian(bytes)
                val y = raw.clearBit(255)
                if (y >= P) return null
                val y2 = (y * y).mod(P)
                val x2 = ((y2 - BigInteger.ONE) * (D * y2 + BigInteger.ONE).modInverse(P)).mod(P)
                var x = x2.modPow((P + BigInteger.valueOf(3)).shiftRight(3), P)
                if ((x * x - x2).mod(P).signum() != 0) x = (x * SQRT_MINUS_ONE).mod(P)
                if ((x * x - x2).mod(P).signum() != 0) return null
                if (x.signum() == 0 && raw.testBit(255)) return null
                if (x.testBit(0) != raw.testBit(255)) x = P - x
                return Point(x, y, BigInteger.ONE, (x * y).mod(P))
            }
        }
    }

    private companion object {
        val P: BigInteger = BigInteger.valueOf(2).pow(255) - BigInteger.valueOf(19)
        val ORDER: BigInteger = BigInteger.valueOf(2).pow(252) + BigInteger("27742317777372353535851937790883648493")
        val D: BigInteger = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
        val TWO_D: BigInteger = D.shiftLeft(1).mod(P)
        val SQRT_MINUS_ONE: BigInteger = BigInteger.valueOf(2).modPow((P - BigInteger.ONE).shiftRight(2), P)

        val BASE = Point.decode(hex("5866666666666666666666666666666666666666666666666666666666666666"))!!

        // SHA-256 of "edwards25519 point generation seed (M)" and "(N)", read as points.
        val M = Point.decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))!!
        val N = Point.decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))!!

        /** BoringSSL adds multiples of the group order until the scalar is a multiple of eight. */
        fun clearCofactor(scalar: BigInteger): BigInteger {
            var result = scalar
            for (bit in 0..2) if (result.testBit(bit)) result += ORDER.shiftLeft(bit)
            return result
        }

        fun sha512(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512").digest(bytes)
        fun littleEndian(bytes: ByteArray) = BigInteger(1, bytes.reversedArray())
        fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}

/** [value] as exactly [size] bytes, least significant first. */
internal fun toLittleEndian(value: BigInteger, size: Int): ByteArray {
    val big = value.toByteArray()
    return ByteArray(size) { i -> if (i < big.size) big[big.size - 1 - i] else 0 }
}
