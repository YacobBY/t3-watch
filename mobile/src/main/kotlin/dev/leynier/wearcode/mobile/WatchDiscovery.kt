package dev.leynier.wearcode.mobile

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface

/** Where a watch listens, e.g. 192.168.43.12:37251. */
data class Endpoint(val host: String, val port: Int)

/**
 * Finds watches with wireless debugging on the networks this phone is on, its own hotspot included.
 * A watch announces two services: one while its pairing screen is open, one while debugging is on.
 */
class WatchDiscovery(context: Context, private val ignoreThisPhone: Boolean = true) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val multicast = context.applicationContext.getSystemService(WifiManager::class.java)
        ?.createMulticastLock("t3watch")?.apply { setReferenceCounted(false) }

    private val _pairing = MutableStateFlow<Map<String, Endpoint>>(emptyMap())
    private val _debugging = MutableStateFlow<Map<String, Endpoint>>(emptyMap())
    val pairing: StateFlow<Map<String, Endpoint>> = _pairing
    val debugging: StateFlow<Map<String, Endpoint>> = _debugging

    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()

    // Older Android versions resolve one service at a time and refuse the rest.
    private val queue = ArrayDeque<Pair<NsdServiceInfo, MutableStateFlow<Map<String, Endpoint>>>>()
    private var resolving = false

    fun start() {
        if (listeners.isNotEmpty()) return
        runCatching { multicast?.acquire() }
        discover("_adb-tls-pairing._tcp", _pairing)
        discover("_adb-tls-connect._tcp", _debugging)
    }

    fun stop() {
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners.clear()
        runCatching { multicast?.release() }
        _pairing.value = emptyMap()
        _debugging.value = emptyMap()
    }

    private fun discover(type: String, into: MutableStateFlow<Map<String, Endpoint>>) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) = enqueue(info, into)
            override fun onServiceLost(info: NsdServiceInfo) = into.update { it - info.serviceName }
            override fun onStartDiscoveryFailed(type: String, error: Int) { Log.w(TAG, "Discovery of $type failed: $error") }
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
        }
        runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onSuccess { listeners += listener }
            .onFailure { Log.w(TAG, "Discovery of $type did not start", it) }
    }

    @Synchronized
    private fun enqueue(info: NsdServiceInfo, into: MutableStateFlow<Map<String, Endpoint>>) {
        queue += info to into
        next()
    }

    @Synchronized
    private fun next() {
        if (resolving) return
        val (info, into) = queue.removeFirstOrNull() ?: return
        resolving = true
        @Suppress("DEPRECATION")
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) = finished()
            override fun onServiceResolved(resolved: NsdServiceInfo) {
                // IPv4 only: the IPv6 address is link-local and useless without its interface.
                val addresses = if (Build.VERSION.SDK_INT >= 34) resolved.hostAddresses else listOfNotNull(resolved.host)
                val address = addresses.firstNotNullOfOrNull { it as? Inet4Address }
                // The phone's own wireless debugging answers too.
                if (address != null && !(ignoreThisPhone && isOwn(address))) {
                    into.update { it + (info.serviceName to Endpoint(address.hostAddress!!, resolved.port)) }
                }
                finished()
            }
        })
    }

    @Synchronized
    private fun finished() {
        resolving = false
        next()
    }

    private fun isOwn(address: Inet4Address): Boolean =
        address.isLoopbackAddress || runCatching { NetworkInterface.getByInetAddress(address) != null }.getOrDefault(false)

    private companion object {
        const val TAG = "WatchDiscovery"
    }
}
