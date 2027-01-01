package dev.leynier.wearcode.mobile.adb

import org.conscrypt.Conscrypt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

class AdbTest {
    private object TestTls : AdbTls {
        private val provider = Conscrypt.newProvider()
        override fun context(): SSLContext = SSLContext.getInstance("TLSv1.3", provider)
        override fun exportKey(socket: SSLSocket, label: String, length: Int): ByteArray = Conscrypt.exportKeyingMaterial(socket, label, null, length)
    }

    @Test
    fun `the same code gives both sides the same key`() {
        repeat(20) { round ->
            val code = "%06d".format(round * 48_611).encodeToByteArray()
            val phone = Spake2(Spake2.Role.CLIENT, code)
            val watch = Spake2(Spake2.Role.SERVER, code)
            assertArrayEquals(phone.process(watch.message), watch.process(phone.message))
        }
    }

    @Test
    fun `another code gives another key, which cannot open the other side's message`() {
        val phone = Spake2(Spake2.Role.CLIENT, "123456".encodeToByteArray())
        val watch = Spake2(Spake2.Role.SERVER, "123457".encodeToByteArray())
        val phoneKey = phone.process(watch.message)
        val watchKey = watch.process(phone.message)
        assertFalse(phoneKey.contentEquals(watchKey))
        val sealed = PairingCipher(watchKey).encrypt("hello".encodeToByteArray())
        assertThrows(AEADBadTagException::class.java) { PairingCipher(phoneKey).decrypt(sealed) }
    }

    @Test
    fun `a message that is not a point on the curve is refused`() {
        val phone = Spake2(Spake2.Role.CLIENT, "123456".encodeToByteArray())
        assertThrows(AdbException::class.java) { phone.process(ByteArray(32) { 0xFF.toByte() }) }
        assertThrows(AdbException::class.java) { phone.process(ByteArray(31)) }
    }

    @Test
    fun `the key line holds Android's RSA struct`() {
        val key = AdbKey.generate("me@phone")
        val (base64, name) = key.authorizedLine().split(' ')
        val struct = ByteBuffer.wrap(Base64.getDecoder().decode(base64)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("me@phone", name)
        assertEquals(524, struct.capacity())
        assertEquals(64, struct.getInt())
        val inverse = struct.getInt()
        val modulus = BigInteger(1, ByteArray(256).also(struct::get).reversedArray())
        assertEquals(key.privateKey.modulus, modulus)
        assertEquals(-1, inverse * modulus.toInt())
        assertEquals(BigInteger.ONE.shiftLeft(4096).mod(modulus), BigInteger(1, ByteArray(256).also(struct::get).reversedArray()))
        assertEquals(65537, struct.getInt())
    }

    @Test
    fun `the certificate is signed by its own key, and the key survives a restart`() {
        val file = File.createTempFile("adb", "key").also { it.delete() }
        val key = AdbKey.loadOrCreate(file)
        key.certificate.verify(key.certificate.publicKey)
        key.certificate.checkValidity()
        assertEquals(key.authorizedLine(), AdbKey.loadOrCreate(file).authorizedLine())
        file.writeText("damaged")
        assertTrue(AdbKey.loadOrCreate(file).authorizedLine() != key.authorizedLine())
        file.delete()
    }

    /**
     * Against a real `adbd` (a Wear OS emulator with wireless debugging and a pairing open). Set by
     * `tools/watch-install-test.sh`: ports on localhost, the code, and the APK to install.
     */
    @Test
    fun `pairs with and installs on a real watch`() {
        val ports = System.getenv("T3WATCH_ADB_PORTS")
        assumeNotNull(ports)
        val (pairPort, connectPort) = ports!!.split(',').map(String::toInt)
        val apk = File(System.getenv("T3WATCH_ADB_APK"))
        val key = AdbKey.generate()

        assertThrows(NotPairedException::class.java) { AdbConnection.connect("127.0.0.1", connectPort, key, TestTls) }
        assertThrows(WrongCodeException::class.java) { AdbPairing.pair("127.0.0.1", pairPort, "000000", key, TestTls) }
        AdbPairing.pair("127.0.0.1", pairPort, System.getenv("T3WATCH_ADB_CODE"), key, TestTls)
        AdbConnection.connect("127.0.0.1", connectPort, key, TestTls).use { adb ->
            println("connected to " + adb.shell("getprop ro.product.model"))
            val progress = mutableListOf<Float>()
            val installer = WatchInstaller(adb, "io.github.yacobby.t3watch", "dev.leynier.wearcode.ui.MainActivity")
            installer.install(apk.length(), apk::inputStream) { progress += it }
            assertEquals(1f, progress.last())
            assertTrue(adb.shell("cmd package list packages io.github.yacobby.t3watch").contains("t3watch"))
            assertTrue(adb.shell("cmd appops get io.github.yacobby.t3watch REQUEST_INSTALL_PACKAGES").contains("allow"))
            val refused = assertThrows(InstallException::class.java) { installer.install(5, { "nope!".byteInputStream() }) }
            println("refused: ${refused.problem} ${refused.message}")
            // Still usable after a refused install.
            assertEquals("ok", adb.shell("echo ok"))
        }
    }
}
