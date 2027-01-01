package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.int
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.objects
import dev.leynier.wearcode.core.str
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import java.time.Instant

@Serializable
data class PendingRequestSummary(val id: String, val kind: String, val createdAt: String?) {
    val isUserInput: Boolean get() = kind == "user_input"
    /** Mirrors `hasPendingApprovals` in client-runtime: neither a question nor an auth refresh. */
    val isApproval: Boolean get() = kind != "user_input" && kind != "auth_refresh"
}

@Serializable
data class LatestMessage(val role: String, val text: String, val updatedAt: String?)

/**
 * The few shell fields the watch uses (see docs/02-diseno.md §4.2). Everything else in the row,
 * such as `pullRequests`, is dropped on decode.
 */
@Serializable
data class ThreadRow(
    val id: String,
    val projectId: String,
    val title: String,
    val status: String,
    val activityRunStatus: String?,
    val activeRunId: String?,
    val latestRunStopRequested: Boolean,
    val blockedOnThreadWait: Boolean,
    val lastErrorClass: String?,
    val latestRunCompletedAt: String?,
    val latestUserMessageAt: String?,
    val pendingRequest: PendingRequestSummary?,
    val pendingGuestMessageCount: Int,
    val latestMessage: LatestMessage?,
    val archivedAt: String?,
    val deletedAt: String?,
    val snoozedUntil: String?,
    val snoozedAt: String?,
    val settledAt: String?,
    val updatedAt: String,
    val parentThreadId: String?,
    val relationshipToParent: String?,
    val sideChat: Boolean,
    val workflowStep: Boolean,
    val modelSelection: JsonElement?,
    val runtimeMode: String?,
    val location: String = "active",
    val settledOverride: String? = null,
    val pinnedAt: String? = null,
    val interactionMode: String? = null,
    val hasActionableProposedPlan: Boolean = false,
    val latestRunId: String? = null,
    /** A title regeneration the server is running (`titleRegeneration`). */
    val titleRegenerating: Boolean = false,
    val branch: String? = null,
    /** The run ended, but the agent waits on work it left running and continues when that ends. */
    val heldByBackgroundWork: Boolean = false,
    /** The agent waits on work only the user can finish, such as a sign-in. */
    val waitsOnUserAction: Boolean = false,
    /** When it last asked for that. */
    val userActionAt: String? = null,
    /** When someone last had the thread open; null when nobody did. */
    val lastVisitedAt: String? = null,
    /** When the last answer worth reading came in. */
    val resultTime: String? = null,
) {
    val resultAt: Instant? get() = Snooze.parse(resultTime).takeUnless { status == "interrupted" || status == "cancelled" }
    /** `hasUnseenCompletion` in client-runtime/state/threadStatus.ts: an answer came in after the last visit. */
    val hasUnseenResult: Boolean get() {
        val visited = Snooze.parse(lastVisitedAt) ?: return false
        return resultAt?.isAfter(visited) == true
    }
    /** The "Settled" shelf in T3 Code: settled by the user or auto-settled by the server. */
    val isSettled: Boolean get() = settledOverride == "settled"
    /**
     * `shellRuntime` in client-runtime/state/models.ts. Null when nothing ever ran here: the server sends
     * such a thread (one imported from an older T3 Code, say) as "idle", which otherwise means waiting.
     */
    val runtimeStatus: String? get() = when {
        heldByBackgroundWork -> "idle"
        latestRunId == null && activityRunStatus == null -> null
        else -> activityRunStatus ?: status
    }
    val isSubagent: Boolean get() = relationshipToParent == "subagent"
    /** `isListedThreadLineage` in contracts: subagents, side chats and workflow steps live inside another view. */
    val isListed: Boolean get() = !isSubagent && !sideChat && !workflowStep

    companion object {
        fun parse(json: JsonObject, location: String = "active"): ThreadRow? {
            val id = json.str("id") ?: return null
            val lineage = json.obj("lineage")
            val pending = json.obj("pendingRuntimeRequest")?.let { request ->
                val requestId = request.str("id") ?: return@let null
                PendingRequestSummary(requestId, request.str("kind") ?: "unknown", request.str("createdAt"))
            }
            val latest = json.obj("latestVisibleMessage")?.let {
                LatestMessage(it.str("role") ?: "assistant", it.str("text").orEmpty(), it.str("updatedAt"))
            }
            val tasks = json.arr("pendingBackgroundTasks")?.objects().orEmpty()
            return ThreadRow(
                id = id,
                projectId = json.str("projectId").orEmpty(),
                title = json.str("title").orEmpty(),
                status = json.str("status") ?: "idle",
                activityRunStatus = json.str("activityRunStatus"),
                activeRunId = json.str("activeRunId"),
                latestRunStopRequested = json.bool("latestRunStopRequested") == true,
                blockedOnThreadWait = json.bool("blockedOnThreadWait") == true,
                lastErrorClass = json.str("lastErrorClass"),
                latestRunCompletedAt = json.str("latestRunCompletedAt"),
                latestUserMessageAt = json.str("latestUserMessageAt"),
                pendingRequest = pending,
                pendingGuestMessageCount = json.int("pendingGuestMessageCount") ?: 0,
                latestMessage = latest,
                archivedAt = json.str("archivedAt"),
                deletedAt = json.str("deletedAt"),
                snoozedUntil = json.str("snoozedUntil"),
                snoozedAt = json.str("snoozedAt"),
                settledAt = json.str("settledAt"),
                updatedAt = json.str("updatedAt").orEmpty(),
                parentThreadId = lineage?.str("parentThreadId"),
                relationshipToParent = lineage?.str("relationshipToParent"),
                sideChat = lineage?.bool("sideChat") == true,
                workflowStep = lineage?.bool("workflowStep") == true,
                modelSelection = json["modelSelection"]?.takeIf { it !is JsonNull },
                runtimeMode = json.str("runtimeMode"),
                location = location,
                settledOverride = json.str("settledOverride"),
                pinnedAt = json.str("pinnedAt"),
                interactionMode = json.str("interactionMode"),
                hasActionableProposedPlan = json.bool("hasActionableProposedPlan") == true,
                latestRunId = json.str("latestRunId"),
                titleRegenerating = json.obj("titleRegeneration") != null,
                branch = json.str("branch"),
                heldByBackgroundWork = tasks.any(::holdsCompletion) && json.str("status") != "failed" && !hasUnseenPermissionDenial(json),
                waitsOnUserAction = tasks.any { it.bool("needsUserAction") == true },
                userActionAt = tasks.filter { it.bool("needsUserAction") == true }.mapNotNull { it.str("needsUserActionAt") }.maxOrNull(),
                lastVisitedAt = json.str("lastVisitedAt"),
                // A scheduled check that said nothing is no result; the one before it may be.
                resultTime = json.str(if (json.bool("latestRunQuiet") == true) "lastResultAt" else "latestRunCompletedAt"),
            )
        }

        /** `backgroundWorkHoldsCompletion`: a command or monitor may be a dev server, so it counts only when awaited. */
        private fun holdsCompletion(task: JsonObject): Boolean =
            task.bool("awaited") == true || task.str("kind") !in setOf("command", "monitor")

        /** The last run ended on tool calls the provider blocked, and the user has not opened the thread since. */
        private fun hasUnseenPermissionDenial(json: JsonObject): Boolean {
            if (json.bool("latestRunPermissionDenied") != true) return false
            val endedAt = Snooze.parse(json.str("latestRunCompletedAt")) ?: return true
            val visitedAt = Snooze.parse(json.str("lastVisitedAt")) ?: return true
            return visitedAt.isBefore(endedAt)
        }
    }
}

@Serializable
data class ProjectRow(
    val id: String,
    val title: String,
    val defaultModelSelection: JsonElement?,
    val defaultThreadEnvMode: String?,
    val archivedAt: String?,
    val updatedAt: String,
    val workspaceRoot: String? = null,
) {
    companion object {
        fun parse(json: JsonObject): ProjectRow? {
            val id = json.str("id") ?: return null
            return ProjectRow(
                id = id,
                title = json.str("title") ?: id,
                defaultModelSelection = json["defaultModelSelection"]?.takeIf { it !is JsonNull },
                defaultThreadEnvMode = json.str("defaultThreadEnvMode"),
                archivedAt = json.str("archivedAt"),
                updatedAt = json.str("updatedAt").orEmpty(),
                workspaceRoot = json.str("workspaceRoot"),
            )
        }
    }
}

/** The parts of `server.subscribeServerConfig` the watch needs. */
data class ServerSettingsView(
    val fallbackModelSelection: JsonElement?,
    val snoozePresets: List<SnoozePreset>,
    val threadStop: Boolean,
    val shellThreadFamilies: Boolean,
    val shellOlderSettled: Boolean,
    /** Folder for threads without a project (`projects.ensureScratch`); null when the server has none. */
    val scratchWorkspaceRoot: String? = null,
    /** `config.providers` and `config.settings`, kept raw for [ModelCatalog]. */
    val catalog: JsonObject? = null,
    val defaultRuntimeMode: String? = null,
) {
    companion object {
        val Default = ServerSettingsView(null, SnoozePreset.Defaults, threadStop = false, shellThreadFamilies = false, shellOlderSettled = false)
    }
}
