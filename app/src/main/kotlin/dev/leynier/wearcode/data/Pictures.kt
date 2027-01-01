package dev.leynier.wearcode.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.LruCache
import dev.leynier.wearcode.core.client.MediaLink
import dev.leynier.wearcode.core.client.NotConnectedException
import dev.leynier.wearcode.core.domain.MediaSource
import dev.leynier.wearcode.core.rpc.RpcFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.max

sealed interface PictureResult {
    data class Shown(val bitmap: Bitmap) : PictureResult

    /** Too much to fetch over Bluetooth without asking. */
    data class Large(val bytes: Long) : PictureResult

    /** This pairing may not read files on the computer; pairing again fixes that. */
    data object NoAccess : PictureResult

    data object Failed : PictureResult
}

sealed interface Fetched {
    data class Done(val file: File) : Fetched
    data class Large(val bytes: Long) : Fetched
}

/**
 * Loads pictures in messages, shrunk while decoding: a phone screenshot of 2 MB needs 10 MB of memory at
 * full size and the watch shows 438 pixels of it. The server has no smaller copies to offer.
 */
class Pictures(private val context: Context, private val repository: Repository) {
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val folder get() = File(context.cacheDir, "pictures").apply { mkdirs() }

    /** Bluetooth carries one download at a time best, and decoding several at once costs memory. */
    private val turn = Semaphore(1)
    private val http by lazy { repository.http.newBuilder().callTimeout(90, TimeUnit.SECONDS).build() }

    /** The picture when it is at hand, so scrolling back does not flash a placeholder. */
    fun cached(environmentId: String, threadId: String, source: MediaSource, maxPx: Int): Bitmap? = memory.get(key(environmentId, threadId, source, maxPx))

    /** [anySize] is the user asking for it; otherwise a large file waits for a tap unless the watch has Wi-Fi. */
    suspend fun load(environmentId: String, threadId: String, source: MediaSource, maxPx: Int, anySize: Boolean): PictureResult {
        val key = key(environmentId, threadId, source, maxPx)
        memory.get(key)?.let { return PictureResult.Shown(it) }
        return try {
            turn.withPermit {
                memory.get(key)?.let { return PictureResult.Shown(it) }
                when (val got = fetchNow(environmentId, threadId, source, key, anySize)) {
                    is Fetched.Done -> show(key, got.file, maxPx)
                    is Fetched.Large -> PictureResult.Large(got.bytes)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RpcFailure) {
            if (e.tag == "EnvironmentAuthorizationError") PictureResult.NoAccess else PictureResult.Failed
        } catch (e: Exception) {
            android.util.Log.w("Pictures", "Could not load a picture: ${e.message}")
            PictureResult.Failed
        }
    }

    /** The file as it is, for pages that are no picture. Throws when it cannot be had. */
    suspend fun fetch(environmentId: String, threadId: String, source: MediaSource, anySize: Boolean): Fetched =
        turn.withPermit { fetchNow(environmentId, threadId, source, key(environmentId, threadId, source, 0), anySize) }

    private suspend fun fetchNow(environmentId: String, threadId: String, source: MediaSource, key: String, anySize: Boolean): Fetched {
        // An attachment never changes, so its copy here works without a connection.
        if (source is MediaSource.Attachment) stored(key, null)?.let { return Fetched.Done(it) }
        val client = repository.client(environmentId) ?: throw NotConnectedException()
        val link = client.mediaLink(threadId, source)
        return stored(key, link)?.let { Fetched.Done(it) } ?: download(link, key, anySize)
    }

    private suspend fun show(key: String, file: File, maxPx: Int): PictureResult = withContext(Dispatchers.Default) {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val factor = max(info.size.width, info.size.height).toFloat() / maxPx
                if (factor > 1) decoder.setTargetSize(max(1, (info.size.width / factor).toInt()), max(1, (info.size.height / factor).toInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: IOException) {
            file.delete()
            throw e
        }
        file.setLastModified(System.currentTimeMillis())
        memory.put(key, bitmap)
        PictureResult.Shown(bitmap)
    }

    private suspend fun download(link: MediaLink, key: String, anySize: Boolean): Fetched = runInterruptible(Dispatchers.IO) {
        http.newCall(Request.Builder().url(link.url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val length = response.body.contentLength()
            if (!anySize && length > ASK_ABOVE && !onWifi()) return@use Fetched.Large(length)
            val part = File.createTempFile("part", null, folder)
            try {
                part.outputStream().use { out ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    val input = response.body.byteStream()
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_BYTES) throw IOException("Too large")
                        out.write(buffer, 0, count)
                    }
                }
                val file = file(key, link.revision)
                if (!part.renameTo(file)) throw IOException("Could not keep the picture")
                trim(file)
                Fetched.Done(file)
            } finally {
                part.delete()
            }
        }
    }

    private fun stored(key: String, link: MediaLink?): File? = file(key, link?.revision).takeIf { it.isFile }

    /** The size does not matter here: one download serves the thumbnail and the full screen. */
    private fun file(key: String, revision: String?) = File(folder, hash(key.substringBeforeLast('|') + "|" + revision.orEmpty()))

    private fun trim(keep: File) {
        var total = 0L
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEach { file ->
            total += file.length()
            if (total > DISK_BYTES && file != keep) file.delete()
        }
    }

    private fun onWifi(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private fun key(environmentId: String, threadId: String, source: MediaSource, maxPx: Int) = "$environmentId|$threadId|${source.encode()}|$maxPx"

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        /** About ten seconds over Bluetooth. */
        const val ASK_ABOVE = 1_000_000L
        const val MAX_BYTES = 40L * 1024 * 1024
        const val DISK_BYTES = 40L * 1024 * 1024
    }
}
