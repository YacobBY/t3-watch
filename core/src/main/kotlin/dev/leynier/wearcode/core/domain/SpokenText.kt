package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.auth.VoiceRequest

/** A message spoken in one or more recordings, so the last one can be redone without losing the rest. */
data class SpokenText(val parts: List<String> = emptyList()) {
    val text: String get() = parts.fold("", ::join)

    /** The message after one more recording; [redo] puts it in place of the last one. */
    fun with(part: String, redo: Boolean): SpokenText = SpokenText((if (redo) parts.dropLast(1) else parts) + part)

    /** What stays in front of the next recording. */
    fun before(redo: Boolean): String = SpokenText(if (redo) parts.dropLast(1) else parts).text

    companion object {
        /** Scripts written without spaces between words, and their punctuation. */
        private val Spaceless = Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsThai}\\p{IsLao}\\p{IsKhmer}\\p{IsMyanmar}\\u3000-\\u303F\\uFF00-\\uFFEF]")
        private val Closing = Regex("[.,;:!?…)\\]}%]")

        fun of(text: String): SpokenText = SpokenText(listOf(text).filter { it.isNotBlank() })

        /** Spaces as T3 Code inserts dictation (`voice-input/controller.ts`): none around CJK or before closing punctuation. */
        private fun join(before: String, part: String): String {
            if (before.isEmpty() || part.isEmpty()) return before + part
            val spaced = !before.last().isWhitespace() && !part.first().isWhitespace() &&
                !Spaceless.matches(before.last().toString()) && !Spaceless.matches(part.first().toString()) && !Closing.matches(part.first().toString())
            return if (spaced) "$before $part" else before + part
        }

        /** The last words of [text], to show where a recording picks up. */
        fun ending(text: String, max: Int = 48): String {
            val line = text.replace(Regex("\\s+"), " ").trim()
            if (line.length <= max) return line
            val cut = line.takeLast(max)
            return "…" + cut.substring(cut.indexOf(' ').takeIf { it in 0..max / 2 }?.plus(1) ?: 0).trimStart { it.isLowSurrogate() }
        }
    }
}

/** The same field, with [before] as the text the next recording continues. */
fun VoiceRequest.continuing(before: String): VoiceRequest =
    if (before.isBlank()) this else copy(context = listOf(context, before).filter { it.isNotBlank() }.joinToString("\n"))
