package dev.leynier.wearcode.mobile

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import dev.leynier.wearcode.core.sync.NudgePlan
import dev.leynier.wearcode.core.sync.WearSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Notices that the T3 Code app posted or took back a notification, and tells the watch to look at the server
 * itself. Android only lets an app hear about notifications when it may hear about all of them; this looks at
 * the sender's package name and whether it is the lasting kind, never at the text, and keeps nothing.
 */
class T3CodeAlerts : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val plan = NudgePlan()
    private var job: Job? = null

    override fun onNotificationPosted(notification: StatusBarNotification) {
        if (!fromT3Code(notification)) return
        // A bundle's own entry comes along with the alerts in it.
        if (notification.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        nudge(if (notification.isOngoing) NudgePlan.Event.Progress else NudgePlan.Event.Alert)
    }

    /** Read or answered on the phone: the alert on the watch goes too. */
    override fun onNotificationRemoved(notification: StatusBarNotification) {
        if (fromT3Code(notification) && !notification.isOngoing) nudge(NudgePlan.Event.Removed)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun fromT3Code(notification: StatusBarNotification) =
        notification.packageName == PACKAGE || notification.packageName.startsWith("$PACKAGE.")

    private fun nudge(event: NudgePlan.Event) {
        scope.launch {
            val now = System.currentTimeMillis()
            val at = plan.next(event, now) ?: return@launch
            job?.cancel()
            job = scope.launch {
                delay(at - now)
                plan.sent(System.currentTimeMillis())
                runCatching { send(applicationContext) }.onFailure { Log.w("T3CodeAlerts", "Could not reach the watch: ${it.message}") }
            }
        }
    }

    companion object {
        private const val PACKAGE = "com.t3tools.t3code"

        fun enabled(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))

        /** Android's page with the switch for this app. */
        fun settings(context: Context): Intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString())

        private fun component(context: Context) = ComponentName(context, T3CodeAlerts::class.java)

        private suspend fun send(context: Context) {
            val watches = Wearable.getCapabilityClient(context).getCapability(WearSync.CAPABILITY, CapabilityClient.FILTER_REACHABLE).await().nodes
            Log.i("T3CodeAlerts", "T3 Code alerted; telling ${watches.size} watch(es)")
            for (watch in watches) Wearable.getMessageClient(context).sendMessage(watch.id, WearSync.PATH_CHANGED, ByteArray(0)).await()
        }
    }
}
