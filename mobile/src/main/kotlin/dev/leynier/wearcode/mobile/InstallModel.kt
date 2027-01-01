package dev.leynier.wearcode.mobile

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.leynier.wearcode.mobile.adb.AdbConnection
import dev.leynier.wearcode.mobile.adb.AdbException
import dev.leynier.wearcode.mobile.adb.AdbKey
import dev.leynier.wearcode.mobile.adb.AdbPairing
import dev.leynier.wearcode.mobile.adb.InstallException
import dev.leynier.wearcode.mobile.adb.InstallProblem
import dev.leynier.wearcode.mobile.adb.NotPairedException
import dev.leynier.wearcode.mobile.adb.WatchInstaller
import dev.leynier.wearcode.mobile.adb.WrongCodeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

sealed interface InstallState {
    data object Idle : InstallState
    data class Working(val step: Int, val progress: Float? = null) : InstallState
    data object Done : InstallState

    /** [canReplace]: the user may remove the app that is in the way. */
    data class Failed(val message: Int, val detail: String? = null, val canReplace: Boolean = false) : InstallState
}

/** Typed by hand when the network does not let the phone find the watch. */
data class ManualAddress(val pairing: Endpoint?, val debuggingPort: Int?)

/** Runs the install from the code on the watch to the opened app, across rotations. */
class InstallModel(app: Application) : AndroidViewModel(app) {
    private val discovery = WatchDiscovery(app)
    private val prefs = app.getSharedPreferences("install", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<InstallState>(InstallState.Idle)
    val state: StateFlow<InstallState> = _state

    /** Watches with their pairing screen open, and watches with wireless debugging on. */
    val pairing = discovery.pairing
    val debugging = discovery.debugging

    /** The last watch this phone paired with. It is let in again without a code. */
    var lastHost: String? = prefs.getString(KEY_HOST, null)
        private set

    fun startSearching() = discovery.start()
    fun stopSearching() = discovery.stop()
    override fun onCleared() = discovery.stop()

    fun reset() {
        if (_state.value !is InstallState.Working) _state.value = InstallState.Idle
    }

    /** Without a [code] it uses an earlier pairing. */
    fun install(code: String?, manual: ManualAddress? = null, replace: Boolean = false) {
        if (_state.value is InstallState.Working) return
        _state.value = InstallState.Working(if (code != null) R.string.work_pairing else R.string.work_connecting)
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = try {
                run(code, manual, replace)
                InstallState.Done
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("InstallModel", "Install stopped", e)
                failure(e)
            }
        }
    }

    private suspend fun run(code: String?, manual: ManualAddress?, replace: Boolean) {
        val app = getApplication<Application>()
        val key = AdbKey.loadOrCreate(File(app.noBackupFilesDir, "adb-key"))
        if (code != null) {
            val target = manual?.pairing ?: pairing.value.values.firstOrNull() ?: throw NoWatchException()
            AdbPairing.pair(target.host, target.port, code, key)
            lastHost = target.host
            prefs.edit { putString(KEY_HOST, target.host) }
        }
        _state.value = InstallState.Working(R.string.work_connecting)
        val host = manual?.pairing?.host ?: lastHost
        val target = if (host != null && manual?.debuggingPort != null) {
            Endpoint(host, manual.debuggingPort)
        } else {
            withTimeoutOrNull(15_000) { debugging.first { found -> found.values.any { it.host == host } } }
                ?.values?.first { it.host == host } ?: throw if (code != null) NoPortException() else NoWatchException()
        }
        connect(target, key, attempts = if (code != null) 4 else 1).use { adb ->
            val installer = WatchInstaller(adb, app.packageName, "dev.leynier.wearcode.ui.MainActivity")
            val bundled = BundledWatchApp(app)
            _state.value = InstallState.Working(R.string.work_installing, 0f)
            installer.install(bundled.size, bundled::open, replace) { progress ->
                _state.value = InstallState.Working(R.string.work_installing, progress.takeIf { it < 1f })
            }
            _state.value = InstallState.Working(R.string.work_finishing)
            installer.open()
            installer.turnOffWirelessDebugging()
        }
    }

    /** Right after pairing the watch may need a moment before it accepts the new key. */
    private suspend fun connect(target: Endpoint, key: AdbKey, attempts: Int): AdbConnection {
        repeat(attempts - 1) {
            try {
                return AdbConnection.connect(target.host, target.port, key)
            } catch (e: IOException) {
                Log.i("InstallModel", "Not connected yet: ${e.message}")
            }
            delay(1_000)
        }
        return AdbConnection.connect(target.host, target.port, key)
    }

    private fun failure(e: Exception): InstallState.Failed = when (e) {
        is NoWatchException -> InstallState.Failed(R.string.fail_no_watch)
        is NoPortException -> InstallState.Failed(R.string.fail_no_port)
        is WrongCodeException -> InstallState.Failed(R.string.fail_code)
        is NotPairedException -> {
            lastHost = null
            prefs.edit { remove(KEY_HOST) }
            InstallState.Failed(R.string.fail_not_paired)
        }
        is InstallException -> when (e.problem) {
            InstallProblem.NotAWatch -> InstallState.Failed(R.string.fail_not_a_watch)
            InstallProblem.OtherSignature -> InstallState.Failed(R.string.fail_signature, canReplace = true)
            InstallProblem.NoSpace -> InstallState.Failed(R.string.fail_space)
            InstallProblem.Refused -> InstallState.Failed(R.string.fail_other, e.message)
        }
        is AdbException -> InstallState.Failed(R.string.fail_other, e.message)
        is IOException -> InstallState.Failed(R.string.fail_unreachable)
        else -> InstallState.Failed(R.string.fail_other, e.message ?: e::class.java.simpleName)
    }

    private class NoWatchException : IOException()
    private class NoPortException : IOException()

    private companion object {
        const val KEY_HOST = "lastHost"
    }
}
