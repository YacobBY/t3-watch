package dev.leynier.wearcode.alerts

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.client.EnvironmentClient
import dev.leynier.wearcode.core.client.EnvironmentState
import dev.leynier.wearcode.core.domain.Alert
import dev.leynier.wearcode.core.domain.AlertKind
import dev.leynier.wearcode.core.domain.AlertLog
import dev.leynier.wearcode.core.domain.AlertMode
import dev.leynier.wearcode.core.domain.Alerts
import dev.leynier.wearcode.core.domain.PendingRequest
import dev.leynier.wearcode.core.domain.Requests
import dev.leynier.wearcode.core.domain.ThreadList
import dev.leynier.wearcode.core.domain.ThreadRow
import dev.leynier.wearcode.core.domain.TimelineEntry
import dev.leynier.wearcode.data.AlertStore
import dev.leynier.wearcode.ui.approvalKindRes
import dev.leynier.wearcode.ui.plainText
import dev.leynier.wearcode.widget.Launch
import java.time.Instant

/**
 * Alerts on the wrist that can be answered there: allow a command, answer a question, reply to a result.
 * They come from the watch's own look at the server, so nothing about a thread passes through the phone.
 */
object AlertCenter {
    private const val PREFS = "alerts"
    private const val KEY_MODE = "mode"
    private const val KEY_ASKED = "asked"
    private const val CHANNEL_NEEDED = "needed"
    private const val CHANNEL_FINISHED = "finished"
    private const val ID = 1

    /** As much as anyone reads before deciding. A longer request is only answered in the app, where all of it shows. */
    private const val MAX_TEXT = 500

    /** More options than this is a list to scroll, which the app does better. */
    private const val MAX_OPTIONS = 5

    private val lock = Any()

    fun mode(context: Context): AlertMode =
        prefs(context).getString(KEY_MODE, null)?.let { runCatching { AlertMode.valueOf(it) }.getOrNull() } ?: AlertMode.All

    fun setMode(context: Context, mode: AlertMode) {
        prefs(context).edit { putString(KEY_MODE, mode.name) }
        if (mode == AlertMode.Off) manager(context).cancelAll()
    }

    fun allowed(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** True once, when alerts are on but Android still needs the user's permission for them. */
    fun askFirstTime(context: Context): Boolean {
        if (allowed(context) || mode(context) == AlertMode.Off || prefs(context).getBoolean(KEY_ASKED, false)) return false
        prefs(context).edit { putBoolean(KEY_ASKED, true) }
        return true
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun manager(context: Context) = NotificationManagerCompat.from(context)

    /** Compares a freshly read server with the last look and announces what is new. */
    suspend fun update(context: Context, client: EnvironmentClient) {
        val state = client.state.value
        val plan = take(context, state, quiet = false) ?: return
        for (alert in plan.post) {
            val row = state.shell.threads[alert.threadId] ?: continue
            // Without the details the alert still comes, only shorter.
            val thread = runCatching { client.threadSnapshot(alert.requestThreadId ?: alert.threadId) }.getOrNull()
            val request = thread?.requests?.firstOrNull { it.requestId == alert.requestId }
            val answer = thread?.timeline?.filterIsInstance<TimelineEntry.AgentMessage>()?.lastOrNull()?.text?.takeIf { it.isNotBlank() }
            show(context, state.environmentId, row.id, build(context, state.environmentId, row, alert, request, answer))
        }
    }

    /** The app is open: what its list shows now is known and gets no alert. */
    fun seen(context: Context, states: List<EnvironmentState>) {
        for (state in states) take(context, state, quiet = true)
    }

    fun forget(context: Context, environmentId: String) = synchronized(lock) {
        val store = AlertStore(context)
        store.save(AlertLog(store.load().known - environmentId))
        cancelExcept(context, environmentId, emptySet())
    }

    fun cancel(context: Context, environmentId: String, threadId: String) = manager(context).cancel(tag(environmentId, threadId), ID)

    private fun take(context: Context, state: EnvironmentState, quiet: Boolean): Alerts.Plan? = synchronized(lock) {
        // Rows from the cache may be old news; only a synchronized list counts.
        if (!state.shell.hasSnapshot || state.status != dev.leynier.wearcode.core.client.ConnectionStatus.Live) return null
        val store = AlertStore(context)
        val log = store.load()
        val now = Instant.now()
        val plan = Alerts.plan(state.environmentId, ThreadList.build(state.shell, now), log, now, mode(context), quiet)
        if (plan.log != log) store.save(plan.log)
        cancelExcept(context, state.environmentId, plan.current.keys)
        plan
    }

    /** Takes back alerts about threads that were answered, read, snoozed or removed elsewhere. */
    private fun cancelExcept(context: Context, environmentId: String, threads: Set<String>) {
        val prefix = tag(environmentId, "")
        for (active in context.getSystemService(NotificationManager::class.java).activeNotifications) {
            val tag = active.tag ?: continue
            if (tag.startsWith(prefix) && tag.removePrefix(prefix) !in threads) manager(context).cancel(tag, active.id)
        }
    }

    private fun tag(environmentId: String, threadId: String) = "$environmentId/$threadId"

    private fun createChannels(context: Context) = manager(context).createNotificationChannelsCompat(
        listOf(
            NotificationChannelCompat.Builder(CHANNEL_NEEDED, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(context.getString(R.string.section_needs)).setVibrationEnabled(true).build(),
            NotificationChannelCompat.Builder(CHANNEL_FINISHED, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.alerts_finished)).setVibrationEnabled(true).build(),
        ),
    )

    private fun base(context: Context, environmentId: String, threadId: String, title: String, text: String, kind: AlertKind) =
        NotificationCompat.Builder(context, if (kind == AlertKind.Finished) CHANNEL_FINISHED else CHANNEL_NEEDED)
            .setSmallIcon(R.drawable.ic_wearcode_mono)
            .setColor(if (kind.needsUser) 0xFFFFB74D.toInt() else 0xFFA8C7FA.toInt())
            .setContentTitle(title.ifBlank { context.getString(R.string.app_name) })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setContentIntent(Launch.pending(context, tag(environmentId, threadId).hashCode(), environmentId = environmentId, threadId = threadId))

    private fun show(context: Context, environmentId: String, threadId: String, notification: Notification) {
        if (!allowed(context)) return
        createChannels(context)
        @SuppressLint("MissingPermission")
        manager(context).notify(tag(environmentId, threadId), ID, notification)
    }

    /** [answer] is the last thing the agent said. */
    internal fun build(context: Context, environmentId: String, row: ThreadRow, alert: Alert, request: PendingRequest?, answer: String?): Notification {
        val target = AlertTarget(environmentId, row.id, row.title)
        val details = request?.let(::detailsOf).orEmpty()
        val (text, whole) = when (alert.kind) {
            AlertKind.Approval -> plainText(details.ifEmpty { context.getString(R.string.status_approval) }, MAX_TEXT)
            AlertKind.Question -> plainText(details.ifEmpty { context.getString(R.string.status_input) }, MAX_TEXT)
            AlertKind.UserAction -> plainText(answer ?: context.getString(R.string.status_input), MAX_TEXT)
            AlertKind.Guest -> context.getString(R.string.status_guest) to false
            AlertKind.Failed -> context.getString(if (row.lastErrorClass == "usage_limit") R.string.status_limited else R.string.status_failed) to false
            AlertKind.Finished -> plainText(answer ?: context.getString(R.string.status_ready), MAX_TEXT)
        }.let { (text, cut) -> text to !cut }
        val builder = base(context, environmentId, row.id, row.title, text, alert.kind)
        alert.at?.let { builder.setWhen(it.toEpochMilli()).setShowWhen(true) }
        when {
            request is PendingRequest.Approval && request.canRespond -> {
                // Command text is shown exactly as it will run, never as formatted text.
                val exact = request.prompt ?: request.reason
                val shown = exact != null && exact.length <= MAX_TEXT
                val lines = listOfNotNull(context.getString(approvalKindRes(request.requestKind)), exact?.let { if (shown) it else it.take(MAX_TEXT) + "…" }).joinToString("\n")
                builder.setContentText(lines).setStyle(NotificationCompat.BigTextStyle().bigText(lines))
                val options = request.options
                val plain = options == null || options.any { it.decision == "accept" && it.warning == null }
                if (shown && plain) builder.addAction(decision(context, target, request, "accept", R.string.decision_accept))
                if (options == null || options.any { it.decision == "decline" }) builder.addAction(decision(context, target, request, "decline", R.string.decision_decline))
            }
            request is PendingRequest.UserInput && request.canRespond && whole -> {
                val question = request.questions.singleOrNull()?.takeIf { !it.multiSelect }
                // Wear OS shows no choices beside its voice and keyboard buttons, so every option is a button of its own.
                if (question != null && question.options.size <= MAX_OPTIONS) {
                    val answer = AlertAction.Answer(target, request.threadId, request.requestId)
                    for (option in question.options) builder.addAction(
                        NotificationCompat.Action.Builder(0, option.label, pending(context, answer.copy(choice = option.label), mutable = false)).setShowsUserInterface(false).build(),
                    )
                    if (question.allowCustomAnswer || question.options.isEmpty()) builder.addAction(spoken(context, answer, R.string.alert_answer, emptyList()))
                }
            }
            alert.kind == AlertKind.Finished -> builder.addAction(
                spoken(context, AlertAction.Reply(target), R.string.reply, listOf(context.getString(R.string.quick_continue), context.getString(R.string.quick_yes))),
            )
        }
        return builder.build()
    }

    private fun detailsOf(request: PendingRequest): String = when (request) {
        is PendingRequest.Approval -> request.prompt ?: request.reason.orEmpty()
        is PendingRequest.UserInput -> request.questions.firstOrNull()?.question.orEmpty()
        is PendingRequest.Other -> ""
    }

    private fun decision(context: Context, target: AlertTarget, request: PendingRequest.Approval, decision: String, label: Int): NotificationCompat.Action {
        val action = AlertAction.Decide(target, request.threadId, request.requestId, decision)
        return NotificationCompat.Action.Builder(if (decision == "accept") R.drawable.ic_action_settle else R.drawable.ic_action_stop, context.getString(label), pending(context, action, mutable = false))
            // On a locked watch, off the wrist, this asks for its PIN first.
            .setAuthenticationRequired(decision == "accept")
            .setShowsUserInterface(false)
            .build()
    }

    private fun spoken(context: Context, action: AlertAction, label: Int, choices: List<String>) =
        NotificationCompat.Action.Builder(R.drawable.ic_action_reply, context.getString(label), pending(context, action, mutable = true))
            .addRemoteInput(
                RemoteInput.Builder(AlertAction.INPUT).setLabel(context.getString(label))
                    .setChoices(choices.toTypedArray<CharSequence>()).build(),
            )
            .setAllowGeneratedReplies(false)
            .setShowsUserInterface(false)
            .build()

    /** Mutable only where the system has to put the spoken text in. */
    private fun pending(context: Context, action: AlertAction, mutable: Boolean): PendingIntent {
        val intent = Intent(context, AlertActionReceiver::class.java).setData(Uri.fromParts("t3watch", action.id, null))
        action.writeTo(intent)
        val flag = if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (mutable) 0 else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, 0, intent, flag or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** While an answer is on its way; [text] is what the user said, so it is not lost if sending fails. */
    fun showSending(context: Context, target: AlertTarget, text: String?) = showStatus(context, target, listOfNotNull(context.getString(R.string.sending), text).joinToString("\n"), silent = true)

    fun showFailure(context: Context, target: AlertTarget, reason: String, text: String?) =
        showStatus(context, target, listOfNotNull(context.getString(R.string.action_failed, reason), text).joinToString("\n"), silent = false)

    private fun showStatus(context: Context, target: AlertTarget, text: String, silent: Boolean) =
        show(context, target.environmentId, target.threadId, base(context, target.environmentId, target.threadId, target.title, text, AlertKind.Failed).setSilent(silent).setOngoing(false).build())

    /** Approvals the phone's defaults allow when the provider lists none. */
    fun allows(request: PendingRequest.Approval, decision: String): Boolean =
        request.options?.any { it.decision == decision } ?: (decision in Requests.DefaultApprovalDecisions)
}
