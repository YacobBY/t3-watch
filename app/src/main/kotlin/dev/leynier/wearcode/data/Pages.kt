package dev.leynier.wearcode.data

import android.content.Context
import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.domain.MediaSource
import dev.leynier.wearcode.core.domain.Questionnaire
import dev.leynier.wearcode.core.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

sealed interface PageResult {
    /** Null when the page asks nothing the watch can ask. */
    data class Read(val questionnaire: Questionnaire?) : PageResult

    /** Too much to fetch over Bluetooth without asking. */
    data class Large(val bytes: Long) : PageResult

    data object Failed : PageResult
}

/** The pages agents show with `html_render`, read for the questions on them. */
class Pages(private val pictures: Pictures) {
    /** One with sounds takes a megabyte or so. */
    private val memory = LruCache<String, PageResult.Read>(3)

    fun cached(pageId: String): PageResult? = memory.get(pageId)

    suspend fun load(environmentId: String, threadId: String, pageId: String, anySize: Boolean): PageResult {
        memory.get(pageId)?.let { return it }
        return try {
            when (val got = pictures.fetch(environmentId, threadId, MediaSource.Attachment(pageId), anySize)) {
                is Fetched.Large -> PageResult.Large(got.bytes)
                is Fetched.Done -> withContext(Dispatchers.Default) { PageResult.Read(Questionnaire.parse(got.file.readBytes())) }.also { memory.put(pageId, it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Pages", "Could not load a page: ${e.message}")
            PageResult.Failed
        }
    }
}

/** The answers so far to one page's questions. They are kept until they are sent, so leaving halfway loses nothing. */
class AnswerSheet(context: Context, private val pageId: String) {
    private val store = context.getSharedPreferences("answers", Context.MODE_PRIVATE)
    val answers = mutableStateMapOf<String, Questionnaire.Answer>()

    init {
        val saved = store.getString(pageId, null)?.let { runCatching { T3Json.parseToJsonElement(it) as JsonObject }.getOrNull() }
        saved?.forEach { (id, value) ->
            val answer = value as? JsonObject ?: return@forEach
            answers[id] = Questionnaire.Answer(texts(answer.arr("picks")), texts(answer.arr("marks")), answer.str("own").orEmpty())
        }
    }

    operator fun set(id: String, answer: Questionnaire.Answer) {
        if (answer.isEmpty) answers.remove(id) else answers[id] = answer
        val json = JsonObject(answers.mapValues { (_, value) ->
            buildJsonObject {
                put("picks", JsonArray(value.picks.map(::JsonPrimitive)))
                put("marks", JsonArray(value.marks.map(::JsonPrimitive)))
                put("own", value.own)
            }
        })
        store.edit {
            // Pages nobody finished should not pile up.
            if (pageId !in store.all && store.all.size >= MAX_PAGES) clear()
            putString(pageId, json.toString())
        }
    }

    fun clear() {
        answers.clear()
        store.edit { remove(pageId) }
    }

    private fun texts(array: JsonArray?): List<String> = array.orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private companion object {
        const val MAX_PAGES = 20
    }
}
