package dev.leynier.wearcode.mobile.adb

import java.io.IOException
import java.io.InputStream

/** Why an install stopped, in terms the user can act on. */
enum class InstallProblem { NotAWatch, OtherSignature, NoSpace, Refused }

class InstallException(val problem: InstallProblem, message: String) : AdbException(message)

/** Installs the watch app over a paired connection and leaves the watch ready to update itself. */
class WatchInstaller(private val adb: AdbConnection, private val packageName: String, private val activity: String) {

    fun install(size: Long, apk: () -> InputStream, replace: Boolean = false, onProgress: (Float) -> Unit = {}) {
        // Wireless debugging also exists on phones, tablets and TVs; this app belongs on a watch.
        if ("watch" !in adb.shell("getprop ro.build.characteristics").split(',')) {
            throw InstallException(InstallProblem.NotAWatch, "That device is not a watch")
        }
        if (replace) adb.shell("cmd package uninstall $packageName")
        val answer = apk().use { stream ->
            adb.run("exec:cmd package install -r -S $size", stream) { sent -> onProgress((sent.toFloat() / size).coerceAtMost(1f)) }
        }.decodeToString().trim()
        if (!answer.startsWith("Success")) throw failure(answer)
        // Wear OS has no screen for "install unknown apps", so an app cannot ask for it. With it,
        // the watch app may replace itself with the newer version this phone sends later.
        adb.shell("cmd appops set $packageName REQUEST_INSTALL_PACKAGES allow")
    }

    fun open() {
        adb.shell("cmd activity start-activity -n $packageName/$activity")
    }

    /** Wireless debugging drains the watch and is not needed again. This ends the connection. */
    fun turnOffWirelessDebugging() {
        try {
            adb.shell("cmd settings put global adb_wifi_enabled 0")
        } catch (_: IOException) {
        }
    }

    private fun failure(answer: String): InstallException {
        val problem = when {
            "UPDATE_INCOMPATIBLE" in answer -> InstallProblem.OtherSignature
            "INSUFFICIENT_STORAGE" in answer || "not enough space" in answer -> InstallProblem.NoSpace
            else -> InstallProblem.Refused
        }
        return InstallException(problem, answer.removePrefix("Failure").trim().trim('[', ']').ifEmpty { "No answer from the watch" })
    }
}
