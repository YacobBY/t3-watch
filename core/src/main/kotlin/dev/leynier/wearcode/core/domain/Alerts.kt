package dev.leynier.wearcode.core.domain

import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant

enum class AlertKind {
    Approval, Question, UserAction, Guest, Failed, Finished;

    val needsUser: Boolean get() = this != Finished
}

enum class AlertMode { All, Needed, Off }

/** What is worth a buzz about one thread. [key] changes with every new event, so each is announced once. */
data class Alert(
    val threadId: String,
    val kind: AlertKind,
    val key: String,
    val at: Instant?,
    /** The request to answer, and the thread that asked: a subagent's sits on its parent. */
    val requestId: String? = null,
    val requestThreadId: String? = null,
)

/** The last event known per thread, by environment. An environment that is missing was never looked at. */
@Serializable
data class AlertLog(val known: Map<String, Map<String, String>> = emptyMap())

object Alerts {
    /** News this old is not worth interrupting for, such as after a day with the watch off. */
    val MAX_AGE: Duration = Duration.ofHours(6)

    data class Plan(
        /** New since the last look, most urgent first. */
        val post: List<Alert>,
        /** Threads that still have something to say; an alert about any other thread is out of date. */
        val current: Map<String, Alert>,
        val log: AlertLog,
    )

    fun of(item: ThreadItem): Alert? {
        val row = item.row
        fun request(kind: AlertKind, wanted: (PendingRequestSummary) -> Boolean): Alert? =
            item.requests.firstOrNull { wanted(it.second) }?.let { (threadId, request) ->
                Alert(row.id, kind, "request:${request.id}", Snooze.parse(request.createdAt), request.id, threadId)
            }
        return when (item.status) {
            ThreadStatus.Approval -> request(AlertKind.Approval) { it.isApproval }
            ThreadStatus.Input -> request(AlertKind.Question) { it.isUserInput }
                ?: Alert(row.id, AlertKind.UserAction, "action:${row.userActionAt}", Snooze.parse(row.userActionAt))
            ThreadStatus.GuestRequest -> Alert(row.id, AlertKind.Guest, "guest:${row.pendingGuestMessageCount}", Snooze.parse(row.updatedAt))
            ThreadStatus.Failed, ThreadStatus.Limited -> result(row, AlertKind.Failed)
            ThreadStatus.Ready -> result(row, AlertKind.Finished)
            else -> null
        }
    }

    /** A thread nobody opened yet has no visit time; its result is news all the same. */
    private fun result(row: ThreadRow, kind: AlertKind): Alert? {
        val at = row.resultAt ?: return null
        val visited = Snooze.parse(row.lastVisitedAt)
        return Alert(row.id, kind, "result:$at", at).takeIf { visited == null || visited.isBefore(at) }
    }

    /**
     * Compares what the threads say now with what was known. The first look at an environment only takes
     * note, and so does [quiet] (the app is open, so the user already sees it).
     */
    fun plan(environmentId: String, items: List<ThreadItem>, log: AlertLog, now: Instant, mode: AlertMode, quiet: Boolean = false): Plan {
        val before = log.known[environmentId]
        val current = items.mapNotNull(::of).associateBy { it.threadId }
        val post = if (before == null || quiet) emptyList() else current.values
            .filter { it.key != before[it.threadId] }
            .filter { mode == AlertMode.All || (mode == AlertMode.Needed && it.kind.needsUser) }
            .filter { it.at == null || Duration.between(it.at, now) < MAX_AGE }
            .sortedBy { it.kind }
        // A thread without news keeps its last event, so marking it unread does not announce it again.
        val live = items.mapTo(HashSet()) { it.id }
        val known = before.orEmpty().filterKeys { it in live } + current.mapValues { it.value.key }
        return Plan(post, current, AlertLog(log.known + (environmentId to known)))
    }
}

/** When reading a thread here tells the server so (client-runtime/state/threadVisits.ts, without its streaming updates). */
object Visits {
    /** The time to mark as read up to, or null when there is nothing new to mark. */
    fun due(row: ThreadRow, opening: Boolean): String? =
        row.updatedAt.takeIf { it.isNotEmpty() && (opening || row.hasUnseenResult) }
}
