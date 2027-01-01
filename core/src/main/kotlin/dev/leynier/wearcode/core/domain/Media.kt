package dev.leynier.wearcode.core.domain

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI

/** A picture or video a message shows. */
sealed interface MediaSource {
    /** Sent along with a message. */
    data class Attachment(val id: String) : MediaSource

    /** A file on the server's computer, as an agent embeds it; a relative path starts at the thread's folder. */
    data class HostFile(val path: String) : MediaSource

    data class Web(val url: String) : MediaSource

    /** One string for navigation and cache keys. */
    fun encode(): String = when (this) {
        is Attachment -> "a:$id"
        is HostFile -> "f:$path"
        is Web -> "w:$url"
    }

    /** What `assets.createUrl` signs a link for; null when the address already is one. */
    fun resource(threadId: String): JsonObject? = when (this) {
        is Attachment -> buildJsonObject { put("_tag", "attachment"); put("attachmentId", id) }
        is HostFile -> buildJsonObject { put("_tag", "media-file"); put("threadId", threadId); put("path", path) }
        is Web -> null
    }

    companion object {
        fun decode(value: String): MediaSource? {
            val rest = value.drop(2)
            return when (value.take(2)) {
                "a:" -> Attachment(rest)
                "f:" -> HostFile(rest)
                "w:" -> Web(rest)
                else -> null
            }
        }
    }
}

object Media {
    private val Images = setOf("apng", "avif", "bmp", "heic", "heif", "gif", "ico", "jfif", "jpeg", "jpg", "png", "svg", "tif", "tiff", "webp")
    private val Videos = setOf("mp4", "m4v", "mov", "webm", "mkv", "avi", "ogv")
    private val Scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]+:")

    fun isVideo(path: String): Boolean = extension(path) in Videos
    fun isImage(path: String): Boolean = extension(path) in Images

    /**
     * Where an embed or link leads (`classifyMarkdownImageSource` in client-runtime/markdownImages.ts), or
     * null when it is no picture or video. A web address needs no extension in an embed ([embedded]).
     * Network shares are left out: showing a picture must not make the computer contact another one.
     */
    fun source(destination: String, embedded: Boolean): MediaSource? {
        val target = destination.trim().removeSurrounding("<", ">")
        if (target.isEmpty() || target.startsWith("//") || target.startsWith("\\\\") || target[0] == '#' || target[0] == '?') return null
        if (target.startsWith("https://", true) || target.startsWith("http://", true)) {
            val known = isImage(webPath(target)) || isVideo(webPath(target))
            return MediaSource.Web(target).takeIf { known || (embedded && extension(webPath(target)).isEmpty()) }
        }
        val path = when {
            target.startsWith("file:", true) -> runCatching { URI(target.replace(" ", "%20")) }.getOrNull()?.takeIf { it.host.isNullOrEmpty() }?.path
            Scheme.containsMatchIn(target) -> null
            else -> decodePercent(target.substringBefore('#').substringBefore('?'))
        } ?: return null
        return MediaSource.HostFile(path).takeIf { isImage(path) || isVideo(path) }
    }

    fun isVideo(source: MediaSource): Boolean = when (source) {
        is MediaSource.Attachment -> false
        is MediaSource.HostFile -> isVideo(source.path)
        is MediaSource.Web -> isVideo(webPath(source.url))
    }

    /** What to call it on screen: its description, else its file name. */
    fun label(alt: String, source: MediaSource): String = alt.trim().ifEmpty {
        when (source) {
            is MediaSource.Attachment -> ""
            is MediaSource.HostFile -> source.path.substringAfterLast('/').substringAfterLast('\\')
            is MediaSource.Web -> webPath(source.url).substringAfterLast('/')
        }
    }

    private fun webPath(url: String) = url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "")

    private fun extension(path: String) = path.substringAfterLast('/').substringAfterLast('\\').substringAfterLast('.', "").lowercase()

    /** `%20` and friends; text that only looks like an escape stays as it is. */
    private fun decodePercent(path: String): String {
        if ('%' !in path) return path
        return runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), Charsets.UTF_8) }.getOrDefault(path)
    }
}
