package dev.leynier.wearcode.mobile

import android.content.ComponentName
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The panel that turns the quick alerts on; on the real screen it only shows with a watch connected. */
@RunWith(AndroidJUnit4::class)
class AlertsPanelTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val listener = ComponentName(context, T3CodeAlerts::class.java).flattenToString()

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    /** Reads to the end: closing earlier stops the command. */
    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun shot(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun show() = rule.activityRule.scenario.onActivity { activity: ComponentActivity ->
        activity.setContent { MaterialTheme(colorScheme = wearCodeColors(dark = true)) { Surface { AlertsPanel() } } }
    }

    @After fun turnOff() = shell("cmd notification disallow_listener $listener")

    @Test
    fun leadsToTheSwitchAndNoticesIt() {
        show()
        rule.onNodeWithText("Allow notification access").assertExists()
        shot("alerts-off")
        shell("cmd notification allow_listener $listener")
        // As when the user comes back from Android's settings.
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED).moveToState(Lifecycle.State.RESUMED)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("On. When T3 Code", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, rule.onAllNodesWithText("Allow notification access").fetchSemanticsNodes().size)
        shot("alerts-on")
        // Some test images have no settings app at all; that must not end this one.
        rule.onNodeWithText("Notification access").performClick()
        rule.waitForIdle()
    }
}
