package dev.leynier.wearcode.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.leynier.wearcode.repository
import dev.leynier.wearcode.update.SelfUpdate
import kotlinx.coroutines.withTimeoutOrNull

/** Looks at the servers while the app is closed: posts alerts and keeps the tiles and complications fresh. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val reached = withTimeoutOrNull(45_000) { applicationContext.repository.refreshInBackground() } == true
        runCatching { SelfUpdate.check(applicationContext) }
        // Something is waiting and Bluetooth may just have dropped: worth two more tries.
        return if (!reached && inputData.getBoolean(URGENT, false) && runAttemptCount < 2) Result.retry() else Result.success()
    }

    companion object {
        const val URGENT = "urgent"
    }
}
