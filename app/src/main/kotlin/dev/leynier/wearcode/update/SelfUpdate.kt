package dev.leynier.wearcode.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import dev.leynier.wearcode.WearCodeApp
import dev.leynier.wearcode.core.sync.UpdateOffer
import dev.leynier.wearcode.core.sync.WatchApp
import dev.leynier.wearcode.core.sync.WearSync
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Keeps the watch app current without a store: the phone app carries the matching watch APK and
 * puts it in the Data Layer, which brings it here (also later, when the watch was away). An app may
 * replace itself without a tap; Android checks that the new one has the same signing key.
 */
object SelfUpdate {
    private const val TAG = "SelfUpdate"
    private const val PREFS = "self-update"
    private const val KEY_TRIED = "triedOffer"

    /** Installing ends the app, so not while it is open, nor just after: dictation covers it for a while. */
    private const val QUIET_MS = 2 * 60_000L

    private val lock = Mutex()

    @Volatile private var foreground = false

    @Volatile private var leftAt: Long? = null

    @Volatile private var confirmation: Intent? = null

    fun onForeground(app: WearCodeApp) {
        foreground = true
        app.scope.launch {
            publish(app)
            runCatching { check(app) }
        }
    }

    fun onBackground() {
        foreground = false
        leftAt = SystemClock.elapsedRealtime()
    }

    fun takeConfirmation(): Intent? = confirmation.also { confirmation = null }

    /** Tells the phone which version runs here. The Data Layer ignores it when nothing changed. */
    suspend fun publish(context: Context, problem: String? = null) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val state = WatchApp(info.longVersionCode, info.versionName.orEmpty(), problem)
            val request = PutDataRequest.create(WearSync.PATH_WATCH_APP).setData(WearSync.encode(state)).setUrgent()
            Wearable.getDataClient(context).putDataItem(request).await()
        }.onFailure { Log.w(TAG, "Could not report the version", it) }
    }

    /** Installs the newest offer from the phone, or plans it for when the app is not in use. */
    suspend fun check(context: Context) {
        if (!installOrWait(context)) later(context)
    }

    /** False when there is something to install but the app is in use. */
    suspend fun installOrWait(context: Context): Boolean = lock.withLock {
        val (offer, item) = newestOffer(context) ?: return@withLock true
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        if (offer.versionCode <= installed || offer.id == prefs(context).getString(KEY_TRIED, null)) return@withLock true
        if (!context.packageManager.canRequestPackageInstalls()) {
            publish(context, WatchApp.PROBLEM_PERMISSION)
            return@withLock true
        }
        if (inUse()) return@withLock false
        val asset = item.assets[WearSync.ASSET_APK] ?: return@withLock true
        try {
            val stream = Wearable.getDataClient(context).getFdForAsset(asset).await().inputStream ?: error("The APK did not arrive")
            stream.use { install(context, offer, it) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not start the update", e)
            fail(context, offer.id, e.message ?: e::class.java.simpleName)
        }
        true
    }

    /** The phone shows [problem] and can send the same version again as a new offer. */
    suspend fun fail(context: Context, offerId: String?, problem: String) {
        tried(context, offerId)
        publish(context, problem)
    }

    suspend fun askForTap(context: Context, confirm: Intent) {
        confirmation = confirm
        tried(context, null)
        publish(context, WatchApp.PROBLEM_CONFIRM)
    }

    /** Every offer gets one attempt, so a bad one cannot keep the watch busy. */
    private fun tried(context: Context, offerId: String?) = prefs(context).edit(commit = true) { putString(KEY_TRIED, offerId) }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun inUse(): Boolean = foreground || leftAt?.let { SystemClock.elapsedRealtime() - it < QUIET_MS } == true

    private suspend fun newestOffer(context: Context): Pair<UpdateOffer, DataItem>? {
        val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).authority("*").path(WearSync.PATH_UPDATE).build()
        val buffer = Wearable.getDataClient(context).getDataItems(uri).await()
        return try {
            buffer.map { it.freeze() }
                .mapNotNull { item -> runCatching { WearSync.decodeOffer(item.data!!) to item }.getOrNull() }
                .maxByOrNull { (offer) -> offer.versionCode }
        } finally {
            buffer.release()
        }
    }

    private fun install(context: Context, offer: UpdateOffer, apk: InputStream) {
        val installer = context.packageManager.packageInstaller
        // Leftovers of an attempt that was cut off.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(offer.size)
            // Wear OS 3 has no such choice and asks for a tap.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("watch.apk", 0, offer.size).use { output ->
                    val copied = apk.copyTo(output)
                    check(copied == offer.size) { "Only $copied of ${offer.size} bytes arrived" }
                    session.fsync(output)
                }
                val result = Intent(context, InstallResultReceiver::class.java).putExtra(InstallResultReceiver.EXTRA_OFFER, offer.id)
                tried(context, offer.id)
                val flags = PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun later(context: Context) {
        val request = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setInitialDelay(QUIET_MS, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, QUIET_MS, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("self-update", ExistingWorkPolicy.KEEP, request)
    }
}

/** Looks again once the app has been closed for a while. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (SelfUpdate.installOrWait(applicationContext)) Result.success() else Result.retry()
}
