package dev.leynier.wearcode

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.leynier.wearcode.data.Pages
import dev.leynier.wearcode.data.Pictures
import dev.leynier.wearcode.data.Repository
import dev.leynier.wearcode.update.SelfUpdate
import dev.leynier.wearcode.work.RefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.TimeUnit

open class WearCodeApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val repository by lazy { Repository(this, scope) }
    val pictures by lazy { Pictures(this, repository) }
    val pages by lazy { Pages(pictures) }

    override fun onCreate() {
        super.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                repository.onForeground()
                SelfUpdate.onForeground(this@WearCodeApp)
            }

            override fun onStop(owner: LifecycleOwner) {
                repository.onBackground()
                SelfUpdate.onBackground()
            }
        })
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "refresh",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RefreshWorker>(30, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }
}

val Context.repository: Repository get() = (applicationContext as WearCodeApp).repository
val Context.pictures: Pictures get() = (applicationContext as WearCodeApp).pictures
val Context.pages: Pages get() = (applicationContext as WearCodeApp).pages
