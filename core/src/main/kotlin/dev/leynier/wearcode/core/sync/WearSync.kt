package dev.leynier.wearcode.core.sync

import dev.leynier.wearcode.core.T3Json
import kotlinx.serialization.Serializable

/**
 * Phone ↔ watch pairing over the Wearable Data Layer. Only apps with the same applicationId and
 * signing key can talk, so the phone companion and the watch app share both. The phone only relays
 * the pairing link: the watch redeems the one-time code itself, so its DPoP key never leaves it.
 */
object WearSync {
    /** Declared by the watch app (`android_wear_capabilities`) so the phone can find watches that have it. */
    const val CAPABILITY = "wearcode_pairing"
    const val PATH_PAIR = "/wearcode/pair"
    const val PATH_PAIR_RESULT = "/wearcode/pair-result"

    /** From the phone, without content: T3 Code alerted there, so the watch looks for itself what is new. */
    const val PATH_CHANGED = "/t3watch/changed"

    /** Data item of the watch: the version it runs, as [WatchApp]. */
    const val PATH_WATCH_APP = "/wearcode/app"

    /** Data item of the phone: a newer watch app, as [UpdateOffer] with the APK as [ASSET_APK]. */
    const val PATH_UPDATE = "/wearcode/update"
    const val ASSET_APK = "apk"

    fun encode(request: PairRequest): ByteArray = T3Json.encodeToString(PairRequest.serializer(), request).encodeToByteArray()
    fun decodeRequest(bytes: ByteArray): PairRequest = T3Json.decodeFromString(PairRequest.serializer(), bytes.decodeToString())
    fun encode(result: PairResult): ByteArray = T3Json.encodeToString(PairResult.serializer(), result).encodeToByteArray()
    fun decodeResult(bytes: ByteArray): PairResult = T3Json.decodeFromString(PairResult.serializer(), bytes.decodeToString())
    fun encode(app: WatchApp): ByteArray = T3Json.encodeToString(WatchApp.serializer(), app).encodeToByteArray()
    fun decodeWatchApp(bytes: ByteArray): WatchApp = T3Json.decodeFromString(WatchApp.serializer(), bytes.decodeToString())
    fun encode(offer: UpdateOffer): ByteArray = T3Json.encodeToString(UpdateOffer.serializer(), offer).encodeToByteArray()
    fun decodeOffer(bytes: ByteArray): UpdateOffer = T3Json.decodeFromString(UpdateOffer.serializer(), bytes.decodeToString())
}

/** A pairing link (or address) and an optional separately typed code. */
@Serializable
data class PairRequest(val requestId: String, val link: String, val code: String? = null)

@Serializable
data class PairResult(
    val requestId: String,
    val ok: Boolean,
    /** The environment's label when [ok]. */
    val label: String? = null,
    /** An [dev.leynier.wearcode.core.auth.AuthFailure] name, or `InvalidAddress` / `MissingCode`, when not [ok]. */
    val error: String? = null,
    val message: String? = null,
)

/** What the watch tells the phone about itself. [problem] says why the last update did not install. */
@Serializable
data class WatchApp(val versionCode: Long, val versionName: String, val problem: String? = null) {
    companion object {
        /** The watch app may not install updates; only an install over wireless debugging grants that. */
        const val PROBLEM_PERMISSION = "Permission"

        /** Wear OS wants a tap first; the watch app shows the question when it is opened. */
        const val PROBLEM_CONFIRM = "Confirm"
    }
}

/** A watch app the phone has ready. Another [id] for the same version means "try again". */
@Serializable
data class UpdateOffer(val id: String, val versionCode: Long, val size: Long)
