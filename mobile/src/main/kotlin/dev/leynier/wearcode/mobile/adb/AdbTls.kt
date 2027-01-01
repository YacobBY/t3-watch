package dev.leynier.wearcode.mobile.adb

import android.net.ssl.SSLSockets
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/** Anything that goes wrong while talking to the watch's `adbd`. */
open class AdbException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The six digits were not the ones on the watch. */
class WrongCodeException(cause: Throwable? = null) : AdbException("The code does not match", cause)

/** The watch does not know this phone's key (never paired, or the pairing was removed). */
class NotPairedException(cause: Throwable? = null) : AdbException("This phone is not paired with the watch", cause)

/** The two TLS features `adb` needs. Android's own by default; the unit tests bring another provider. */
interface AdbTls {
    fun context(): SSLContext
    fun exportKey(socket: SSLSocket, label: String, length: Int): ByteArray

    object Platform : AdbTls {
        override fun context(): SSLContext = SSLContext.getInstance("TLSv1.3")
        override fun exportKey(socket: SSLSocket, label: String, length: Int): ByteArray =
            SSLSockets.exportKeyingMaterial(socket, label, null, length) ?: throw AdbException("TLS gave no key")
    }
}

internal fun openSocket(host: String, port: Int, timeoutMs: Int = 10_000): Socket = Socket().apply {
    try {
        connect(InetSocketAddress(host, port), timeoutMs)
        tcpNoDelay = true
        soTimeout = 60_000
    } catch (e: IOException) {
        close()
        throw e
    }
}

/**
 * Starts TLS 1.3 on [socket] with [key] as the client certificate. The server certificate is not
 * checked, as in `adb` itself: pairing proves the watch by the code, and that code is bound to this
 * very TLS session through [AdbTls.exportKey].
 */
internal fun AdbTls.wrap(socket: Socket, host: String, port: Int, key: AdbKey): SSLSocket {
    val context = context()
    context.init(arrayOf(SingleKeyManager(key)), arrayOf(AcceptAll), null)
    val tls = context.socketFactory.createSocket(socket, host, port, true) as SSLSocket
    tls.enabledProtocols = arrayOf("TLSv1.3")
    tls.useClientMode = true
    tls.startHandshake()
    return tls
}

private class SingleKeyManager(private val key: AdbKey) : X509ExtendedKeyManager() {
    override fun chooseClientAlias(keyType: Array<String>?, issuers: Array<Principal>?, socket: Socket?) = ALIAS
    override fun chooseEngineClientAlias(keyType: Array<String>?, issuers: Array<Principal>?, engine: SSLEngine?) = ALIAS
    override fun getClientAliases(keyType: String?, issuers: Array<Principal>?) = arrayOf(ALIAS)
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(key.certificate)
    override fun getPrivateKey(alias: String?): PrivateKey = key.privateKey
    override fun chooseServerAlias(keyType: String?, issuers: Array<Principal>?, socket: Socket?): String? = null
    override fun getServerAliases(keyType: String?, issuers: Array<Principal>?): Array<String>? = null

    private companion object {
        const val ALIAS = "adb"
    }
}

@Suppress("CustomX509TrustManager", "TrustAllX509TrustManager")
private object AcceptAll : X509TrustManager {
    override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
    override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
