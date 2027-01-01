package dev.leynier.wearcode.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Does what a message from the phone does. */
class LookNowReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = PhoneChangedService.lookNow(context)
}
