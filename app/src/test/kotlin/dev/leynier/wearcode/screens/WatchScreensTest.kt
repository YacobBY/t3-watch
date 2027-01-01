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
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File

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
 * picture attached to a message, and a running one "Refactor the payment module".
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
            shot("09-new-task-empty")
            val key = Composer.drafts.entries.first { it.key.contains("new") || it.value.choice != null }.key
            Composer.drafts[key] = Composer.drafts.getValue(key).copy(runtimeMode = "approval-required")
            NewTaskDraft.text = "Run the shell command: touch approved.txt. Then reply with the word finished."
            compose.waitForIdle()
            shot("10-new-task")
            tap("Start")

            // "Ask first" mode: the command waits for the tap on the watch, and runs after it.
            waitForText("Allow once", 90_000)
            shot("11-approval")
            // An accidental double tap on the thread must not approve; a tap a moment later does.
            tap("Allow once")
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
