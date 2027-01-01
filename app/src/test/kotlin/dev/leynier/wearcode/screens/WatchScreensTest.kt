package dev.leynier.wearcode.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import dev.leynier.wearcode.WearCodeApp
import dev.leynier.wearcode.repository
import dev.leynier.wearcode.ui.Composer
import dev.leynier.wearcode.ui.MainActivity
import dev.leynier.wearcode.ui.NewTaskDraft
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ScreensTestApp : WearCodeApp() {
    override fun onCreate() {
        // Robolectric creates the application before the startup providers that do this on a watch.
        if (!WorkManager.isInitialized()) WorkManager.initialize(this, Configuration.Builder().build())
        super.onCreate()
    }
}

/**
 * Drives the real app against a throwaway T3 Code server on the screen of a 40 mm Galaxy Watch 8
 * (438 x 438 px, round) and saves a picture of every screen. Runs only when these are set:
 * `T3WATCH_IT_LINK` (a fresh pairing link; never use your own server, this starts agents) and
 * `T3WATCH_IT_SHOTS` (output folder); `T3WATCH_IT_FONT=1.24` adds larger system text. The server needs a
 * project "Demo project" with a finished thread "Summarise the README" and a thread "Pick a database…"
 * that waits on a question offering SQLite, Postgres and DuckDB. [readsAndStops] also needs an unread thread
 * "Speed up the order import" with a long answer that embeds a picture, one "Write the release notes" with a
 * picture attached to a message, and a running one "Refactor the payment module". [addsToAMessage] needs a server
 * that can transcribe and `T3WATCH_IT_SPEECH`, a folder with 1.wav "Please say hello in one short sentence.", 2.wav
 * "And also tell me which day comes after Monday." and 3.wav "Actually, tell me which month comes after March."
 * (16 kHz, mono, 16 bit). [answersAPage] needs a thread "Import service questions" whose last answer comes with a
 * page of three questions (docs/questionnaires.md): `db` with SQLite and Postgres, `checks` with "Row count" and
 * "Duplicate check" of which several apply, and a third; and a thread "Words to listen to" with sounds on its page.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreensTestApp::class, qualifiers = "en-w219dp-h219dp-small-notlong-round-watch-xhdpi")
class WatchScreensTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val link = System.getenv("T3WATCH_IT_LINK")
    private val shots = System.getenv("T3WATCH_IT_SHOTS")?.let(::File)
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        assumeTrue("T3WATCH_IT_LINK and T3WATCH_IT_SHOTS not set", link != null && shots != null)
        FakeAndroidKeyStore.install()
        ShadowLog.stream = System.out
        // Larger text, as set under Settings > Display on the watch.
        System.getenv("T3WATCH_IT_FONT")?.let { RuntimeEnvironment.setFontScale(it.toFloat()) }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        shots!!.mkdirs()
        File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitForText(text: String, timeoutMs: Long = 12_000, substring: Boolean = true) =
        try {
            compose.waitUntil("text '$text'", timeoutMs) { compose.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: ComposeTimeoutException) {
            shot("failure")
            throw AssertionError("'$text' never appeared; ${context.repository.environments.value.map { listOf(it.status, it.lastError, it.shell.threads.size) }}", e)
        }

    /** The vertical list on screen; on the home screen it sits inside the pager, which scrolls too. */
    private fun list(): SemanticsNodeInteraction {
        val nodes = compose.onAllNodes(hasScrollToNodeAction())
        return nodes[if (nodes.fetchSemanticsNodes().size > 1) 1 else 0]
    }

    /**
     * Waits for a row, then swipes down the list for it. Not `performScrollToNode`: on this list it
     * never ends when the row is missing.
     */
    private fun waitForRow(text: String) {
        repeat(24) { attempt ->
            if (compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()) return
            // Slowly: a fling runs past rows.
            if (attempt > 7) list().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.4f, durationMillis = 400) }
            SystemClock.sleep(250)
            compose.mainClock.advanceTimeBy(300)
            compose.waitForIdle()
        }
        shot("failure")
        throw AssertionError("no row '$text'")
    }

    /** Scrolls to a button and taps it; message text that happens to match is not a button. */
    private fun tap(text: String, substring: Boolean = false) {
        val button = hasText(text, substring = substring) and hasClickAction()
        list().performScrollToNode(button)
        compose.onNode(button).performClick()
        compose.waitForIdle()
    }

    private fun row(title: String) = context.repository.environments.value.single().shell.threads.values.filter { title in it.title }.maxBy { it.updatedAt }

    private fun waitFor(what: String, timeoutMs: Long, condition: () -> Boolean) = try {
        compose.waitUntil(what, timeoutMs, condition)
    } catch (e: ComposeTimeoutException) {
        shot("failure")
        throw e
    }

    @Test fun readsAndStops() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_PAIR)
            .putExtra(MainActivity.EXTRA_PAIRING_LINK, link)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            fun back() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            context.repository.onForeground()
            waitForText("Server address")
            compose.onNodeWithText("Pair").performClick()
            waitForText("Needs you")
            check(row("Speed up").hasUnseenResult) { "the finished thread should be unread" }
            shot("20-home-unread")
            waitForRow("Speed up the order import")

            // A long answer starts short, with the picture in it and the microphone at hand.
            tap("Speed up", substring = true)
            waitForText("The import is now")
            check(compose.onAllNodesWithText("One thing to decide", true).fetchSemanticsNodes().isEmpty()) { "the whole answer is on screen" }
            waitFor("unread mark gone", 10_000) { !row("Speed up").hasUnseenResult }
            if (System.getenv("T3WATCH_IT_NO_FILES") != null) {
                waitForText("Pair again to see it")
                shot("21b-picture-without-access")
                compose.onNode(hasText("Pair again to see it")).performClick()
                waitForText("may not open files")
                shot("21c-picture-explained")
                return
            }
            waitFor("picture", 10_000) { compose.onAllNodes(hasContentDescription("Import times")).fetchSemanticsNodes().isNotEmpty() }
            shot("21-long-answer")
            compose.onNode(hasContentDescription("Import times")).performClick()
            waitFor("full picture", 10_000) { compose.onAllNodes(hasContentDescription("Import times") and !hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            shot("22-picture")
            compose.onRoot().performTouchInput { doubleClick(center + Offset(-80f, -30f)) }
            shot("23-picture-zoomed")
            back()
            waitForText("The import is now")
            list().performScrollToNode(hasText("Read all") and hasClickAction())
            shot("24-read-all")
            tap("Read all")
            list().performScrollToNode(hasText("One thing to decide", substring = true))
            shot("25-whole-answer")
            back()

            waitForRow("Write the release notes")
            tap("Write the release", substring = true)
            waitForText("Agent")
            list().performScrollToNode(hasText("This is the old screen", substring = true))
            waitFor("attached picture", 10_000) { compose.onAllNodes(hasContentDescription("Picture")).fetchSemanticsNodes().isNotEmpty() }
            shot("26-attached-picture")
            back()

            // Stop asks first; Cancel leaves the agent alone.
            repeat(3) { list().performTouchInput { swipeDown() }; compose.waitForIdle() }
            waitForRow("Refactor the payment")
            tap("Refactor the payment", substring = true)
            waitForText("You")
            tap("Stop")
            waitForText("Stop the agent?")
            shot("27-stop-question")
            fun running() = context.repository.environments.value.single().shell.threads.values.count { "Refactor the payment" in it.title && it.activeRunId != null }
            val before = running()
            tap("Cancel")
            SystemClock.sleep(1_500)
            check(running() == before) { "stopped without confirmation" }
            tap("Stop")
            waitForText("Stop the agent?")
            tap("Stop")
            waitFor("stopped", 15_000) { running() == before - 1 }
            SystemClock.sleep(3_500)
            shot("28-stopped")
        }
    }

    /** The microphone hears [wav] from the next recording on, then silence; without one, only silence. */
    private fun listenTo(wav: File?) {
        // The samples are the file's last chunk.
        val bytes = wav?.readBytes() ?: ByteArray(0)
        val start = if (wav == null) 0 else String(bytes, Charsets.ISO_8859_1).indexOf("data") + 8
        val heard = ShortArray((bytes.size - start) / 2)
        ByteBuffer.wrap(bytes, start, bytes.size - start).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(heard)
        var at = 0
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInShortArray(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int, isBlocking: Boolean): Int {
                Thread.sleep(20)
                val some = minOf(sizeInShorts, heard.size - at)
                audioData.fill(0, offsetInShorts, offsetInShorts + sizeInShorts)
                heard.copyInto(audioData, offsetInShorts, at, at + some)
                at += some
                return sizeInShorts
            }
        })
    }

    @Test fun addsToAMessage() {
        val speech = System.getenv("T3WATCH_IT_SPEECH")?.let(::File)
        assumeTrue("T3WATCH_IT_SPEECH not set", speech != null)
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_PAIR)
            .putExtra(MainActivity.EXTRA_PAIRING_LINK, link)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            fun back() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            fun shown(text: String) = compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
            /** Whether the watch may not let its screen go dark. */
            fun staysOn(): Boolean {
                fun held(view: android.view.View): Boolean =
                    view.keepScreenOn || (view as? android.view.ViewGroup)?.let { group -> (0 until group.childCount).any { held(group.getChildAt(it)) } } == true
                compose.waitForIdle()
                var on = false
                scenario.onActivity { on = held(it.window.decorView) }
                return on
            }
            /** Stops when the recording has been heard. Not `SystemClock.sleep`, which takes no time here. */
            fun stop() {
                Thread.sleep(1_200)
                tap("Stop and transcribe")
            }
            context.repository.onForeground()
            waitForText("Server address")
            compose.onNodeWithText("Pair").performClick()
            waitForRow("Summarise the README")
            tap("Summarise the README")
            waitForText("Agent")
            list().performScrollToNode(hasContentDescription("Voice reply"))
            // Until the server has said it can transcribe, the button opens the watch's own dictation.
            val client = context.repository.client(context.repository.environments.value.single().environmentId)!!
            check(runBlocking { client.voiceDestination() } != null) { "this server cannot transcribe" }
            compose.waitForIdle()
            SystemClock.sleep(500)
            compose.waitForIdle()

            listenTo(null)
            compose.onNode(hasContentDescription("Voice reply")).performClick()
            waitForText("Stop and transcribe")
            check(!shown("Cancel")) { "nothing to go back to yet" }
            check(staysOn()) { "the screen goes dark while talking" }
            stop()
            waitForText("Nothing was heard", 15_000)
            listenTo(File(speech, "1.wav"))
            tap("Record again")
            waitForText("Stop and transcribe")
            stop()
            waitForText("Add more", 15_000)
            check(shown("hello") && shown("Record again") && !shown("Nothing was heard")) { "the first sentence is missing" }
            check(!staysOn()) { "the screen never goes dark after a recording" }
            shot("30-first-sentence")

            listenTo(File(speech, "2.wav"))
            tap("Add more")
            waitForText("Stop and transcribe")
            check(shown("hello")) { "the recording does not say what it continues" }
            shot("31-adding")
            stop()
            waitForText("Monday", 15_000)
            check(shown("hello") && shown("Add more")) { "not both sentences" }
            shot("32-two-sentences")
            list().performScrollToNode(hasText("Redo last part") and hasClickAction())
            shot("33-two-sentences-buttons")

            // Silence, leaving with a swipe, and Cancel all keep what was said.
            listenTo(null)
            tap("Add more")
            waitForText("Stop and transcribe")
            stop()
            waitForText("Nothing was heard", 15_000)
            check(shown("hello") && shown("Monday")) { "a silent recording lost the text" }
            shot("34-nothing-heard")
            tap("Add more")
            waitForText("Stop and transcribe")
            back()
            waitForText("Monday")
            check(shown("hello") && !shown("Nothing was heard")) { "going back lost the text" }
            check(!staysOn()) { "the screen never goes dark after going back" }
            tap("Redo last part")
            waitForText("Stop and transcribe")
            check(shown("hello") && !shown("Monday")) { "redoing should continue after the first sentence" }
            shot("35-redoing")
            tap("Cancel")
            waitForText("Monday")

            listenTo(File(speech, "3.wav"))
            tap("Redo last part")
            waitForText("Stop and transcribe")
            stop()
            waitForText("March", 15_000)
            check(shown("hello") && !shown("Monday")) { "redo should replace only the last sentence" }
            shot("36-redone")
            tap("Send")
            waitForText("Agent", 20_000)
            waitForText("March", 20_000)
            shot("37-sent")
            back()

            // A new thread: the text goes back to its screen, and can still be added to there.
            waitForRow("Summarise the README")
            repeat(4) { list().performTouchInput { swipeDown() }; compose.waitForIdle() }
            listenTo(File(speech, "1.wav"))
            compose.onNode(hasContentDescription("New thread")).performClick()
            waitForText("No project")
            tap("Demo project")
            waitForText("Stop and transcribe", 20_000)
            stop()
            waitForText("Use this text", 15_000)
            tap("Use this text")
            waitForText("Start")
            check("hello" in NewTaskDraft.text) { NewTaskDraft.text }
            list().performScrollToNode(hasText("Record again") and hasClickAction())
            shot("38-new-thread")
            listenTo(File(speech, "2.wav"))
            tap("Add more")
            waitForText("Stop and transcribe")
            tap("Cancel")
            waitForText("Start")
            check("hello" in NewTaskDraft.text) { "Cancel lost the task" }
            tap("Add more")
            waitForText("Stop and transcribe")
            stop()
            waitForText("Use this text", 15_000)
            tap("Use this text")
            waitForText("Start")
            check("hello" in NewTaskDraft.text && "Monday" in NewTaskDraft.text) { NewTaskDraft.text }
            shot("39-new-thread-added")
            println("TASK: ${NewTaskDraft.text}")
        }
    }

    /** Moves the page on screen up until a button shows, then taps it; a pager keeps more than one list around. */
    private fun press(text: String) {
        val button = hasText(text) and hasClickAction()
        repeat(8) {
            val node = compose.onAllNodes(button).fetchSemanticsNodes().firstOrNull()
            if (node != null && node.boundsInRoot.center.y < 380f) return@repeat
            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.45f, durationMillis = 400) }
            compose.waitForIdle()
        }
        compose.onNode(button).performClick()
        compose.waitForIdle()
    }

    private fun swipeTo(text: String, left: Boolean = true) {
        compose.onRoot().performTouchInput { if (left) swipeLeft(startX = width * 0.8f, endX = width * 0.2f) else swipeRight(startX = width * 0.3f, endX = width * 0.9f) }
        waitForText(text)
        compose.waitForIdle()
    }

    /** Questions on a page: one to a screen, by tapping and by swiping, then all answers in one message. */
    @Test fun answersAPage() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_PAIR)
            .putExtra(MainActivity.EXTRA_PAIRING_LINK, link)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            fun back() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            context.repository.onForeground()
            waitForText("Server address")
            compose.onNodeWithText("Pair").performClick()
            waitForRow("Import service questions")
            tap("Import service questions")
            waitForText("Answer the questions")
            shot("40-thread-with-questions")
            tap("Answer the questions")
            waitForText("Question 1 of 3")
            waitForText("Which database")
            shot("41-first-question")
            press("Postgres")

            // A choice goes on by itself; several choices wait for a swipe.
            waitForText("Question 2 of 3")
            compose.waitForIdle()
            press("Row count")
            press("Duplicate check")
            shot("42-several-choices")
            // The first question is still where it was left, with its answer.
            swipeTo("✓ Postgres", left = false)
            shot("43-back-to-the-first")
            swipeTo("Question 2 of 3")
            swipeTo("Question 3 of 3")
            swipeTo("Your answers")
            shot("44-answers")

            // Leaving halfway keeps the answers.
            back()
            waitForText("Answer the questions")
            tap("Answer the questions")
            waitForText("Question 1 of 3")
            swipeTo("Question 2 of 3")
            swipeTo("Question 3 of 3")
            swipeTo("Your answers")
            waitForText("Postgres")
            compose.onNode(hasText("Send") and hasClickAction()).performClick()
            waitForText("Answers: db=Postgres; checks=Row count + Duplicate check", 20_000)
            waitFor("button gone", 10_000) { compose.onAllNodesWithText("Answer the questions").fetchSemanticsNodes().isEmpty() }
            shot("45-sent")
            back()

            waitForRow("Words to listen to")
            tap("Words to listen to")
            waitForText("Answer the questions", 20_000)
            tap("Answer the questions")
            waitForText("Question 1 of")
            shot("46-sounds")
            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.3f, durationMillis = 500) }
            compose.waitForIdle()
            shot("47-sounds-scrolled")
        }
    }

    @Test fun walkThroughTheApp() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_PAIR)
            .putExtra(MainActivity.EXTRA_PAIRING_LINK, link)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            fun back() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

            // The installer's link fills the pairing screen but never pairs by itself, nor shows the code.
            // Robolectric does not run the process lifecycle that does this on a watch.
            context.repository.onForeground()
            waitForText("Server address")
            shot("01-pair")
            check(compose.onAllNodesWithText(link!!.substringAfter("token="), true).fetchSemanticsNodes().isEmpty()) { "the one-time code is on screen" }
            check(context.repository.environments.value.isEmpty()) { "paired without a tap" }
            compose.onNodeWithText("Pair").performClick()

            waitForText("Pick a database")
            waitForText("Needs you 1")
            shot("02-home")
            list().performTouchInput { swipeUp() }
            shot("02b-home-scrolled")

            tap("Pick a database", substring = true)
            waitForText("SQLite")
            shot("03-question")
            val option = { name: String -> hasText(name, substring = true) and hasClickAction() }
            list().performScrollToNode(option("DuckDB"))
            shot("04-question-options")
            tap("SQLite", substring = true)
            waitForRow("Summarise the README")

            tap("Summarise the README")
            waitForText("Agent")
            shot("05-thread-opens-at-answer")
            list().performScrollToNode(hasText("Reply") and hasClickAction())
            shot("06-thread-end")
            tap("Reply")
            waitForText("Dictate")
            shot("07-reply")
            back(); back()

            waitForRow("Summarise the README")
            repeat(4) { list().performTouchInput { swipeDown() }; compose.waitForIdle() }
            compose.onNode(hasContentDescription("New thread")).performClick()
            waitForText("No project")
            shot("08-projects")
            tap("Demo project")
            compose.waitUntil(30_000) { Composer.drafts.values.any { it.choice != null } }
            // A server that can transcribe starts listening at once; this walk types its task.
            val client = context.repository.client(context.repository.environments.value.single().environmentId)!!
            if (runBlocking { client.voiceDestination() } != null) {
                SystemClock.sleep(1_000)
                compose.waitForIdle()
                if (compose.onAllNodesWithText("Demo project").fetchSemanticsNodes().isEmpty()) back()
                compose.waitForIdle()
            }
            shot("09-new-task-empty")
            val key = Composer.drafts.entries.first { it.key.contains("new") || it.value.choice != null }.key
            Composer.drafts[key] = Composer.drafts.getValue(key).copy(runtimeMode = "approval-required")
            NewTaskDraft.text = "Run the shell command: touch approved.txt. Then reply with the word finished."
            compose.waitForIdle()
            shot("10-new-task")
            tap("Start")

            // "Ask first" mode: the command waits for the tap on the watch, and runs after it.
            waitForText("Allow once", 90_000)
            // An accidental double tap on the thread must not approve; a tap a moment later does. The clock stands
            // still for the first one: scrolling or a picture would take longer than an accident does.
            compose.mainClock.autoAdvance = false
            compose.onNode(hasText("Allow once") and hasClickAction()).performClick()
            compose.mainClock.autoAdvance = true
            shot("11-approval")
            Thread.sleep(1_500)
            check(context.repository.environments.value.single().shell.threads.values.any { it.pendingRequest?.isApproval == true }) { "approved by an accidental tap" }
            SystemClock.sleep(1_000)
            list().performScrollToNode(hasText("Decline") and hasClickAction())
            shot("12-approval-options")
            tap("Allow once")
            waitForRow("Summarise the README")
            shot("13-home-after")
            repeat(4) { list().performTouchInput { swipeDown() }; compose.waitForIdle() }
            compose.onNode(hasContentDescription("Settings")).performClick()
            waitForText("SERVERS")
            shot("14-settings")
        }
    }
}
