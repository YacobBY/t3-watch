package dev.leynier.wearcode.mobile

import android.graphics.Bitmap
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Run by `tools/phone-install-test.sh`, with a watch emulator behind 10.0.2.2 (the computer). */
@RunWith(AndroidJUnit4::class)
class InstallScreenTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val arguments = InstrumentationRegistry.getArguments()

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun allowLocalNetwork() {
        if (Build.VERSION.SDK_INT >= 37) {
            instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, "android.permission.ACCESS_LOCAL_NETWORK")
        }
    }

    /** The emulators share a virtual Wi-Fi, so the phone finds the watch as it would in real life. */
    @Test
    fun installsOnTheWatchItFinds() {
        assumeTrue(arguments.getString("mode") == "found")
        waitFor("Install on watch")
        shot("1-home")
        rule.onNodeWithText("Install on watch").performScrollTo().performClick()
        waitFor("Watch found at", substring = true)
        shot("2-guide")
        rule.onNodeWithText("Six-digit code").performScrollTo().performTextInput("000000")
        rule.onNodeWithText("Install on watch").performScrollTo().performClick()
        waitFor("That code does not match. Type the six digits the watch shows now.")
        shot("3-wrong-code")
        rule.onNodeWithText("Six-digit code").performScrollTo().performTextReplacement(arguments.getString("code")!!)
        shot("4-filled")
        installAndWait("5-done")
    }

    @Test
    fun installsAtATypedAddress() {
        assumeTrue(arguments.getString("mode") == "typed")
        val (pairing, debugging) = arguments.getString("ports")!!.split(',')
        waitFor("Install on watch")
        rule.onNodeWithText("Install on watch").performScrollTo().performClick()
        waitFor("Watch not found? Type its address")
        rule.onNodeWithText("Watch not found? Type its address").performScrollTo().performClick()
        waitFor("Port on the Wireless debugging screen")
        rule.onNodeWithText("Address on the Pair new device screen").performScrollTo().performTextInput("10.0.2.2:$pairing")
        rule.onNodeWithText("Port on the Wireless debugging screen").performScrollTo().performTextInput(debugging)
        rule.onNodeWithText("Six-digit code").performScrollTo().performTextInput(arguments.getString("code")!!)
        shot("6-typed")
        installAndWait("7-typed-done")
    }

    private fun installAndWait(name: String) {
        rule.onNodeWithText("Install on watch").performScrollTo().performClick()
        waitFor("T3 Watch is on your watch", timeout = 60_000)
        shot(name)
    }

    /** Announces what a watch announces, from this device, and expects the search to find it. */
    @Test
    fun findsAWatchOnTheNetwork() {
        val nsd = instrumentation.targetContext.getSystemService(NsdManager::class.java)
        val registered = CountDownLatch(1)
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = registered.countDown()
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        val service = NsdServiceInfo().apply {
            serviceName = "adb-TEST-watch"
            serviceType = "_adb-tls-pairing._tcp"
            port = 40123
        }
        nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, listener)
        check(registered.await(10, TimeUnit.SECONDS)) { "The service was not announced" }
        val discovery = WatchDiscovery(instrumentation.targetContext, ignoreThisPhone = false)
        try {
            discovery.start()
            val found = runBlocking { withTimeout(15_000) { discovery.pairing.first { "adb-TEST-watch" in it } } }
            assertEquals(40123, found.getValue("adb-TEST-watch").port)
        } finally {
            discovery.stop()
            nsd.unregisterService(listener)
        }
    }

    private fun waitFor(text: String, substring: Boolean = false, timeout: Long = 20_000) =
        rule.waitUntil(timeout) { rule.onAllNodes(hasText(text, substring)).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(400) // Until the frame is on the screen.
        val file = File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png")
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
