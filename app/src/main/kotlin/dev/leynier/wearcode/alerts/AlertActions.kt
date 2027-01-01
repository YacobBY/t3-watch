package dev.leynier.wearcode.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.RemoteInput
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.client.EnvironmentClient
import dev.leynier.wearcode.core.client.NotConnectedException
import dev.leynier.wearcode.core.domain.Commands
import dev.leynier.wearcode.core.domain.PendingRequest
import dev.leynier.wearcode.core.sync.WearSync
import dev.leynier.wearcode.repository
import dev.leynier.wearcode.work.RefreshWorker
import java.util.concurrent.TimeUnit

data class AlertTarget(val environmentId: String, val threadId: String, val title: String)

/** What a button on an alert does. */
sealed interface AlertAction {
    val target: AlertTarget

    data class Decide(override val target: AlertTarget, val requestThreadId: String, val requestId: String, val decision: String) : AlertAction
    /** [choice] is the option on the button; without it the answer is what the user says or types. */
    data class Answer(override val target: AlertTarget, val requestThreadId: String, val requestId: String, val choice: String? = null) : AlertAction
    data class Reply(override val target: AlertTarget) : AlertAction

    /** Different for every button of every alert: Android reuses one intent for all with the same id. */
    val id: String get() = when (this) {
        is Decide -> "decide/$requestId/$decision"
        is Answer -> "answer/$requestId" + choice?.let { "/$it" }.orEmpty()
        is Reply -> "reply/${target.environmentId}/${target.threadId}"
    }

    /** What is being answered; every button of one alert shares it. */
    val subject: String get() = when (this) {
        is Decide -> requestId
        is Answer -> requestId
        is Reply -> "${target.environmentId}/${target.threadId}"
    }

    fun values(): Map<String, String> = mapOf(ENVIRONMENT to target.environmentId, THREAD to target.threadId, TITLE to target.title) + when (this) {
        is Decide -> mapOf(TYPE to "decide", REQUEST_THREAD to requestThreadId, REQUEST to requestId, DECISION to decision)
        is Answer -> mapOf(TYPE to "answer", REQUEST_THREAD to requestThreadId, REQUEST to requestId) + choice?.let { mapOf(CHOICE to it) }.orEmpty()
        is Reply -> mapOf(TYPE to "reply")
    }

    fun writeTo(intent: Intent) = values().forEach { (key, value) -> intent.putExtra(key, value) }

    companion object {
        const val INPUT = "t3watch_input"
        private const val TYPE = "type"
        private const val ENVIRONMENT = "environment"
        private const val THREAD = "thread"
        private const val TITLE = "title"
        private const val REQUEST_THREAD = "requestThread"
        private const val REQUEST = "request"
        private const val DECISION = "decision"
        private const val CHOICE = "choice"

        fun read(get: (String) -> String?): AlertAction? {
            val target = AlertTarget(get(ENVIRONMENT) ?: return null, get(THREAD) ?: return null, get(TITLE).orEmpty())
            return when (get(TYPE)) {
                "decide" -> Decide(target, get(REQUEST_THREAD) ?: return null, get(REQUEST) ?: return null, get(DECISION) ?: return null)
                "answer" -> Answer(target, get(REQUEST_THREAD) ?: return null, get(REQUEST) ?: return null, get(CHOICE))
                "reply" -> Reply(target)
                else -> null
            }
        }
    }
}

/** A button on an alert was tapped. Sending takes longer than a receiver may run, so a worker does it. */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = AlertAction.read(intent::getStringExtra) ?: return
        val text = (action as? AlertAction.Answer)?.choice
            ?: RemoteInput.getResultsFromIntent(intent)?.getCharSequence(AlertAction.INPUT)?.toString()?.trim()
        if (action !is AlertAction.Decide && text.isNullOrEmpty()) return
        AlertCenter.showSending(context, action.target, text)
        val data = Data.Builder()
        action.values().forEach { (key, value) -> data.putString(key, value.take(2_000)) }
        data.putString(AlertActionWorker.TEXT, text?.take(MAX_INPUT))
            .putString(AlertActionWorker.COMMAND, Commands.newId())
            .putString(AlertActionWorker.MESSAGE, Commands.newId())
            .putLong(AlertActionWorker.AT, System.currentTimeMillis())
        val request = OneTimeWorkRequestBuilder<AlertActionWorker>().setInputData(data.build()).apply { expedite() }.build()
        // The first answer counts: a second tap on the same alert, on any of its buttons, adds nothing.
        WorkManager.getInstance(context).enqueueUniqueWork("alert-${action.subject}", ExistingWorkPolicy.KEEP, request)
    }

    private companion object {
        /** WorkManager takes 10 kB with everything in it. */
        const val MAX_INPUT = 2_500
    }
}

/**
 * Sends one answer. It never sends twice: WorkManager may run this again when the watch stopped it, and the
 * server ignores a command whose id it has already handled.
 */
class AlertActionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val action = AlertAction.read(inputData::getString) ?: return Result.success()
        val text = inputData.getString(TEXT)
        try {
            // An answer that had to wait long may no longer be what the user means.
            if (System.currentTimeMillis() - inputData.getLong(AT, 0) > MAX_WAIT_MS) throw NotConnectedException()
            context.repository.withConnection(action.target.environmentId) { send(it, action, text.orEmpty()) }
            AlertCenter.cancel(context, action.target.environmentId, action.target.threadId)
        } catch (e: NotConnectedException) {
            AlertCenter.showFailure(context, action.target, context.getString(R.string.not_connected), text)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AlertCenter.showFailure(context, action.target, e.message ?: e::class.simpleName.orEmpty(), text)
        }
        return Result.success()
    }

    private suspend fun send(client: EnvironmentClient, action: AlertAction, text: String) {
        val command = inputData.getString(COMMAND)!!
        suspend fun request(threadId: String, requestId: String): PendingRequest =
            client.pendingRequests(threadId).firstOrNull { it.requestId == requestId && it.canRespond }
                ?: throw IllegalStateException(applicationContext.getString(R.string.already_resolved))
        when (action) {
            is AlertAction.Decide -> {
                val request = request(action.requestThreadId, action.requestId)
                check(request is PendingRequest.Approval && AlertCenter.allows(request, action.decision)) { applicationContext.getString(R.string.already_resolved) }
                client.dispatch(Commands.respondApproval(action.requestThreadId, action.requestId, action.decision, command))
            }
            is AlertAction.Answer -> {
                val question = (request(action.requestThreadId, action.requestId) as? PendingRequest.UserInput)?.questions?.singleOrNull()
                    ?: throw IllegalStateException(applicationContext.getString(R.string.already_resolved))
                val answer = question.options.firstOrNull { it.label == text }?.answer ?: text
                client.dispatch(Commands.answerQuestions(action.requestThreadId, action.requestId, mapOf(question.id to listOf(answer)), emptySet(), command))
            }
            is AlertAction.Reply -> {
                // The thread may have started again since the alert; then the reply waits its turn, as in the app.
                val running = client.state.value.shell.threads[action.target.threadId]?.activeRunId != null
                client.dispatch(Commands.sendMessage(action.target.threadId, text, command, inputData.getString(MESSAGE)!!, mode = if (running) "queue" else "auto"))
            }
        }
    }

    companion object {
        const val TEXT = "text"
        const val COMMAND = "command"
        const val MESSAGE = "message"
        const val AT = "at"
        private const val MAX_WAIT_MS = 3 * 60_000L
    }
}

/** T3 Code alerted on the phone, so something changed: look now instead of at the next half hour. */
class PhoneChangedService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WearSync.PATH_CHANGED) lookNow(this)
    }

    companion object {
        fun lookNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>().setInputData(Data.Builder().putBoolean(RefreshWorker.URGENT, true).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS).apply { expedite() }.build()
            WorkManager.getInstance(context).enqueueUniqueWork("phone-changed", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}

/** Runs at once, with network, also while the watch dozes. Before Android 12 that would need a foreground service. */
private fun OneTimeWorkRequest.Builder.expedite() {
    if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
}
