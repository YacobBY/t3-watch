package dev.leynier.wearcode.alerts

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.domain.Alerts
import dev.leynier.wearcode.core.domain.ApprovalOption
import dev.leynier.wearcode.core.domain.PendingRequest
import dev.leynier.wearcode.core.domain.Question
import dev.leynier.wearcode.core.domain.QuestionOption
import dev.leynier.wearcode.core.domain.ThreadItem
import dev.leynier.wearcode.core.domain.ThreadList
import dev.leynier.wearcode.core.domain.ThreadRow
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AlertCenterTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        // The workers wait: this checks what is queued, not the server.
        if (!WorkManager.isInitialized()) WorkManager.initialize(context, Configuration.Builder().setExecutor(Executor { }).build())
        shadowOf(context as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun row(status: String = "running", extra: String = ""): ThreadRow = ThreadRow.parse(
        T3Json.parseToJsonElement("""{"id":"t1","projectId":"p","title":"Fix the login","status":"$status","latestRunId":"r","updatedAt":"2027-01-01T12:00:00Z"$extra}""").jsonObject,
    )!!

    private val asking = ""","pendingRuntimeRequest":{"id":"q1","kind":"command","createdAt":"2027-01-01T12:00:00Z"}"""

    private fun build(row: ThreadRow, request: PendingRequest? = null, answer: String? = null): Notification =
        AlertCenter.build(context, "env", row, Alerts.of(ThreadItem(row, ThreadList.status(row), emptyList()))!!, request, answer)

    private fun approval(prompt: String?, options: List<ApprovalOption>? = null, canRespond: Boolean = true) =
        PendingRequest.Approval("t1", "q1", "command", prompt, null, options, canRespond)

    private fun Notification.titles() = actions.orEmpty().map { it.title.toString() }
    private fun Notification.body() = extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()

    @Test fun anApprovalShowsTheWholeCommand() {
        val alert = build(row(extra = asking), approval("rm -rf build && ./gradlew *all*"))
        assertEquals("Fix the login", alert.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Run a command\nrm -rf build && ./gradlew *all*", alert.body())
        assertEquals(listOf("Allow once", "Decline"), alert.titles())
        assertTrue(alert.actions[0].isAuthenticationRequired)
        assertFalse(alert.actions[1].isAuthenticationRequired)
    }

    @Test fun nothingIsAllowedUnseen() {
        assertEquals(listOf("Decline"), build(row(extra = asking), approval("x".repeat(501))).titles())
        assertEquals(listOf("Decline"), build(row(extra = asking), approval(null)).titles())
        val risky = listOf(ApprovalOption("accept", "Allow", "This deletes data"), ApprovalOption("decline", null, null))
        assertEquals(listOf("Decline"), build(row(extra = asking), approval("ls", risky)).titles())
        assertEquals(emptyList<String>(), build(row(extra = asking), approval("ls", canRespond = false)).titles())
        // Details that could not be read: the alert still comes, answering happens in the app.
        assertEquals(emptyList<String>(), build(row(extra = asking)).titles())
    }

    @Test fun aQuestionOffersItsOptions() {
        fun ask(vararg questions: Question) = build(row(extra = asking.replace("command", "user_input")), PendingRequest.UserInput("t1", "q1", questions.toList(), true))
        val options = listOf(QuestionOption("SQLite", "", null), QuestionOption("Postgres", "", "pg"))
        val question = Question("a", "", "Which **database**?", options, multiSelect = false, allowCustomAnswer = false, required = true)
        val alert = ask(question)
        assertEquals("Which database?", alert.body())
        // A button for each option, and room for other words only where the agent allows them.
        assertEquals(listOf("SQLite", "Postgres"), alert.titles())
        assertEquals(listOf("SQLite", "Postgres", "Answer"), ask(question.copy(allowCustomAnswer = true)).titles())
        assertEquals(listOf("Answer"), ask(question.copy(options = emptyList())).titles())
        assertEquals(emptyList<String>(), ask(question.copy(options = List(6) { options[0] })).titles())
        assertEquals(emptyList<String>(), ask(question, question.copy(id = "b")).titles())
        assertEquals(emptyList<String>(), ask(question.copy(multiSelect = true)).titles())
    }

    @Test fun aResultCanBeAnswered() {
        val done = ""","latestRunCompletedAt":"2027-01-01T12:00:00Z","lastVisitedAt":"2027-01-01T11:00:00Z""""
        val alert = build(row("completed", done), answer = "# Fixed\n\nAll **tests** pass.")
        assertEquals("Fixed\n\nAll tests pass.", alert.body())
        assertEquals("Done", build(row("completed", done)).body())
        assertEquals(listOf("Reply"), alert.titles())
        assertTrue(alert.actions[0].remoteInputs.single().allowFreeFormInput)
        assertEquals("Usage limit", build(row("failed", """$done,"lastErrorClass":"usage_limit"""")).body())
    }

    @Test fun aTapQueuesOneAnswerAndKeepsWhatWasSaid() {
        val reply = AlertAction.Reply(AlertTarget("env", "t1", "Fix the login"))
        val intent = Intent(context, AlertActionReceiver::class.java).also(reply::writeTo)
        RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder(AlertAction.INPUT).build()), intent, android.os.Bundle().apply { putCharSequence(AlertAction.INPUT, "Ship it") })
        repeat(2) { AlertActionReceiver().onReceive(context, intent) }
        val work = WorkManager.getInstance(context).getWorkInfosForUniqueWork("alert-${reply.subject}").get()
        assertEquals(1, work.count { it.state == WorkInfo.State.ENQUEUED })
        val shown = context.getSystemService(NotificationManager::class.java).activeNotifications.single()
        assertEquals("env/t1", shown.tag)
        assertTrue(shown.notification.body().endsWith("Ship it"))
    }

    @Test fun actionsSurviveTheTrip() {
        val target = AlertTarget("env", "t1", "Title")
        for (action in listOf(AlertAction.Reply(target), AlertAction.Answer(target, "sub", "q"), AlertAction.Answer(target, "sub", "q", "SQLite"), AlertAction.Decide(target, "sub", "q", "decline"))) {
            assertEquals(action, AlertAction.read(action.values()::get))
        }
        assertNull(AlertAction.read(mapOf("type" to "decide", "environment" to "e", "thread" to "t")::get))
        val buttons = listOf(AlertAction.Decide(target, "s", "q", "accept"), AlertAction.Decide(target, "s", "q", "decline"), AlertAction.Answer(target, "s", "q"), AlertAction.Answer(target, "s", "q", "A"))
        assertEquals(4, buttons.map { it.id }.toSet().size)
        assertEquals(1, buttons.map { it.subject }.toSet().size)
    }
}
