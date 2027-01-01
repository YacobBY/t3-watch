package dev.leynier.wearcode.mobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import dev.leynier.wearcode.core.sync.UpdateOffer
import dev.leynier.wearcode.core.sync.WatchApp
import dev.leynier.wearcode.core.sync.WearSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import java.util.UUID

/** The watch APK inside this app. Both are built together and carry the same version. */
class BundledWatchApp(private val context: Context) {
    private val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val versionCode: Long = info.longVersionCode
    val versionName: String = info.versionName.orEmpty()

    // Reading it to the end once is the only way to know the size: assets are stored compressed.
    val size: Long by lazy { open().use { input -> input.skipToEnd() } }

    fun open() = context.assets.open("watch.apk")

    private fun java.io.InputStream.skipToEnd(): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) return total
            total += count
        }
    }
}

/**
 * Brings watches up to date after this phone app was updated. The Data Layer carries the APK over
 * Bluetooth or Wi-Fi and waits for a watch that is away; the watch installs it by itself.
 */
class WatchUpdates(context: Context) {
    private val app = context.applicationContext
    private val data = Wearable.getDataClient(app)
    private val bundled = BundledWatchApp(app)

    /** What each watch last said about itself, by node id. */
    suspend fun watchApps(): Map<String, WatchApp> =
        items(WearSync.PATH_WATCH_APP) { item -> item.uri.host.orEmpty() to WearSync.decodeWatchApp(item.data!!) }.toMap()

    /** Offers the bundled watch app when a watch runs an older one, and cleans up when none does. */
    suspend fun sync(again: Boolean = false) {
        val here = Wearable.getCapabilityClient(app).getCapability(WearSync.CAPABILITY, CapabilityClient.FILTER_ALL).await().nodes.map { it.id }
        val outdated = watchApps().any { (node, watch) -> node in here && watch.versionCode < bundled.versionCode }
        val offered = items(WearSync.PATH_UPDATE) { WearSync.decodeOffer(it.data!!) }.maxOfOrNull { it.versionCode }
        when {
            !outdated -> if (offered != null) data.deleteDataItems(uri(WearSync.PATH_UPDATE)).await()
            again || offered != bundled.versionCode -> offer()
        }
    }

    private suspend fun offer() {
        val apk = bundled.open().use { it.readBytes() }
        val offer = UpdateOffer(UUID.randomUUID().toString(), bundled.versionCode, apk.size.toLong())
        val request = PutDataRequest.create(WearSync.PATH_UPDATE).setData(WearSync.encode(offer)).setUrgent()
        request.putAsset(WearSync.ASSET_APK, Asset.createFromBytes(apk))
        data.putDataItem(request).await()
    }

    private fun uri(path: String): Uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).authority("*").path(path).build()

    private suspend fun <T> items(path: String, read: (DataItem) -> T): List<T> {
        val buffer = data.getDataItems(uri(path)).await()
        return try {
            buffer.mapNotNull { runCatching { read(it) }.getOrNull() }
        } finally {
            buffer.release()
        }
    }

    companion object {
        fun syncInBackground(context: Context, done: () -> Unit = {}) {
            CoroutineScope(Dispatchers.Default).launch {
                runCatching { WatchUpdates(context).sync() }.onFailure { Log.w("WatchUpdates", "Could not offer the update", it) }
                done()
            }
        }
    }
}

/** This app was just updated, so the watch app inside it may be newer too. */
class PhoneAppReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        WatchUpdates.syncInBackground(context, pending::finish)
    }
}

/** A watch reported its version: after an update, after an install, or because it was opened. */
class WatchAppService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        runBlocking { runCatching { WatchUpdates(this@WatchAppService).sync() } }
    }
}
