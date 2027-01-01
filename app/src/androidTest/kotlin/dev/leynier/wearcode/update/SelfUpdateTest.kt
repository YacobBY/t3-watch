package dev.leynier.wearcode.update

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import dev.leynier.wearcode.core.sync.UpdateOffer
import dev.leynier.wearcode.core.sync.WearSync
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Offers this app a newer version of itself, the way the phone does. A success replaces the app and
 * so ends the test run; `tools/self-update-test.sh` checks the version afterwards.
 */
@RunWith(AndroidJUnit4::class)
class SelfUpdateTest {
    @Test
    fun offer() {
        val version = InstrumentationRegistry.getArguments().getString("offerVersion")
        assumeNotNull(version)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val shell = instrumentation.uiAutomation.executeShellCommand("cat /data/local/tmp/t3watch-update.apk")
        val apk = ParcelFileDescriptor.AutoCloseInputStream(shell).use { it.readBytes() }
        val offer = UpdateOffer(id = "test-$version-${System.currentTimeMillis()}", versionCode = version!!.toLong(), size = apk.size.toLong())
        val request = PutDataRequest.create(WearSync.PATH_UPDATE).setData(WearSync.encode(offer)).setUrgent()
        request.putAsset(WearSync.ASSET_APK, Asset.createFromBytes(apk))
        Tasks.await(Wearable.getDataClient(instrumentation.targetContext).putDataItem(request))
        // From a phone this wakes UpdateOfferService; a change made on the watch itself does not.
        runBlocking { SelfUpdate.check(instrumentation.targetContext.applicationContext) }
        Thread.sleep(15_000)
    }
}
