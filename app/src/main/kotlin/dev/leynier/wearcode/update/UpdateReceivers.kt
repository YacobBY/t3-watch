package dev.leynier.wearcode.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService
import dev.leynier.wearcode.WearCodeApp
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Wakes the app when a newer watch app arrives from the phone. Called on a background thread. */
class UpdateOfferService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) = runBlocking { SelfUpdate.check(applicationContext) }
}

/** The system installer's answer. After a successful update [ReplacedReceiver] runs in the new version. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i("SelfUpdate", "Installer: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> background(context) {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { SelfUpdate.askForTap(context, it) }
            }
            else -> background(context) {
                SelfUpdate.fail(context, intent.getStringExtra(EXTRA_OFFER), intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Installer: $status")
            }
        }
    }

    companion object {
        const val EXTRA_OFFER = "offer"
    }
}

/** First thing the new version does: tell the phone it is there. */
class ReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) background(context) { SelfUpdate.publish(context) }
    }
}

private fun BroadcastReceiver.background(context: Context, block: suspend () -> Unit) {
    val pending = goAsync()
    (context.applicationContext as WearCodeApp).scope.launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}
