package dev.leynier.wearcode.core.domain

import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * The questions on a page an agent showed with T3 Code's `html_render`: option buttons per question, and a line
 * of answers to paste into the chat. The watch asks them one by one and sends the same line.
 *
 * A page qualifies through its buttons, whatever its layout: `data-n` names the question and `data-v` the choice
 * (`data-m="1"`: several apply), an `<input data-n>` takes free text, and `data-k` plays a sound ([sounds]).
 * `docs/questionnaires.md` describes it for whoever makes such pages.
 */
class Questionnaire(
    /** What the line of answers starts with. */
    val label: String,
    val intro: String,
    val questions: List<Question>,
    /** Sounds by the `data-k` of their button. */
    val sounds: Map<String, ByteArray>,
    /** The page also has pictures, or sounds outside its questions, that only the page itself shows. */
    val hasMore: Boolean,
) {
    data class Question(val id: String, val text: String, val note: String, val rows: List<Row>, val multi: Boolean, val own: Boolean) {
        /** A tap answers it, so the next question can follow by itself. */
        val single: Boolean get() = !multi && rows.none { it is Row.Mark }
    }

    sealed interface Row {
        val sound: String?

        data class Option(val value: String, val title: String, val detail: String, override val sound: String?) : Row

        /** An item that can be ticked with [mark], such as "odd", next to the others. */
        data class Mark(val value: String, val mark: String, override val sound: String?) : Row

        /** Only something to listen to. */
        data class Sound(val title: String, val detail: String, override val sound: String) : Row
    }

    data class Answer(val picks: List<String> = emptyList(), val marks: List<String> = emptyList(), val own: String = "") {
        val isEmpty: Boolean get() = picks.isEmpty() && marks.isEmpty() && own.isBlank()
    }

    /** The answer as a person would say it; null when the question is still open. */
    fun spoken(question: Question, answer: Answer?): String? = answer?.takeUnless { it.isEmpty }?.let {
        val mark = question.rows.firstNotNullOfOrNull { row -> (row as? Row.Mark)?.mark }
        (it.picks + listOfNotNull(it.marks.takeIf { marks -> marks.isNotEmpty() }?.joinToString(", ", prefix = "$mark: "), it.own.trim().takeIf { own -> own.isNotEmpty() })).joinToString(" + ")
    }

    /** `Answers: id=choice; id=choice`, as the page itself would have it; null when nothing is answered. */
    fun line(answers: Map<String, Answer>): String? =
        questions.mapNotNull { question -> spoken(question, answers[question.id])?.let { "${question.id}=$it" } }
            .takeIf { it.isNotEmpty() }?.joinToString("; ", prefix = "$label: ")

    companion object {
        private val Label = listOf(Regex("""\bL\s*=\s*"([^"\\]{1,40})"\s*,\s*P\b"""), Regex("""["']([^"'\n:]{1,40}):\s*["']\s*\+\s*\w+\.join"""))
        private val Titles = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        private val Pictures = setOf("img", "svg", "canvas", "video")
        private val Words = Regex("[\\p{L}\\p{N}]")
        private val DataUri = ";base64,".encodeToByteArray()

        /** Null when the page asks nothing. */
        fun parse(page: ByteArray): Questionnaire? {
            val (html, files) = split(page)
            val (root, scripts) = HtmlNode.parse(html)
            val all = root.elements().toList()
            val picks = all.filter { it.isPick }
            if (picks.isEmpty()) return null
            val ids = picks.map { it.attributes.getValue("data-n") }.distinct()
            // The page collects the answers in a text box of its own, which is no part of a question.
            val outputs = all.filter { it.tag == "textarea" && "data-n" !in it.attributes }
            val areas = ids.associateWith { id -> area(id, picks.filter { it.attributes["data-n"] == id }, all, outputs) }
            val questions = ids.map { question(it, areas.getValue(it)) }
            val sounds = HashMap<String, ByteArray>()
            files.forEach { sounds(it, sounds) }
            val inside = areas.values.flatMapTo(HashSet()) { it.elements() }
            val played = questions.flatMapTo(HashSet()) { it.rows.mapNotNull { row -> row.sound } }
            val firstArea = all.indexOfFirst { it in areas.values }
            return Questionnaire(
                label = Label.firstNotNullOfOrNull { it.find(scripts)?.groupValues?.get(1) } ?: "Answers",
                intro = all.take(maxOf(firstArea, 0)).filter { it !in inside && it.tag !in setOf("button", "title") && it.children.any { c -> c is String && c.isNotBlank() } }
                    .filter { node -> node.elements().none { it in areas.values } }.map { it.text() }.distinct().joinToString("\n"),
                questions = questions,
                sounds = sounds,
                hasMore = all.any { it.tag in Pictures && it.ancestors().none { a -> a.tag in Pictures } } || sounds.keys.any { it !in played },
            )
        }

        private val HtmlNode.isPick: Boolean get() = "data-n" in attributes && "data-v" in attributes
        private val HtmlNode.soundKey: String? get() = attributes["data-k"]?.takeIf { tag == "button" }

        /** The largest part of the page that belongs to one question only. */
        private fun area(id: String, picks: List<HtmlNode>, all: List<HtmlNode>, outputs: List<HtmlNode>): HtmlNode {
            val foreign = all.filterTo(HashSet()) { (it.attributes["data-n"] ?: id) != id }.apply { addAll(outputs) }
            fun own(node: HtmlNode) = node.tag !in setOf("", "html", "body") && node.elements().none { it in foreign }
            val common = picks.first().ancestors().first { node -> picks.all { node in it.ancestors() } }
            return (sequenceOf(common) + common.ancestors()).takeWhile(::own).lastOrNull() ?: common
        }

        private fun question(id: String, area: HtmlNode): Question {
            val inside = area.elements().toList()
            val picks = inside.filter { it.isPick && it.attributes["data-n"] == id }
            val rowOf = HashMap<HtmlNode, HtmlNode>()
            for (sound in inside.filter { it.soundKey != null }) rowOf[sound] = row(sound, area)
            val rows = rowOf.values.toSet()
            val labels = picks.groupingBy { it.text() }.eachCount()

            val result = ArrayList<Row>()
            val done = HashSet<HtmlNode>()
            for (node in inside) {
                val sound = node.soundKey
                if (sound != null) {
                    val row = rowOf.getValue(node)
                    val pick = (sequenceOf(row) + row.elements()).firstOrNull { it in picks }
                    val name = node.attributes["data-t"] ?: node.text().takeIf { Words.containsMatchIn(it) }
                    val texts = listOfNotNull(name) + if (row === node) emptyList() else texts(row)
                    if (pick != null) {
                        done += pick
                        result += choice(pick, labels, sound, texts)
                    } else result += Row.Sound(texts.firstOrNull() ?: node.attributes["aria-label"].orEmpty(), texts.drop(1).joinToString(" · "), sound)
                } else if (node in picks && node !in done && rows.none { it in node.ancestors() }) {
                    result += choice(node, labels, null, emptyList())
                }
            }

            val heading = inside.firstOrNull { it.tag in Titles || "t" in it.classes }
            val texts = texts(area, skip = rows).filter { it.isNotBlank() }
            val title = heading?.text()?.takeIf { it.isNotEmpty() } ?: texts.firstOrNull() ?: id
            return Question(
                id = id,
                text = title,
                note = texts.filter { it != title }.joinToString("\n"),
                rows = result,
                multi = picks.any { it.attributes["data-m"] == "1" },
                own = inside.any { (it.tag == "input" || it.tag == "textarea") && it.attributes["data-n"] == id },
            )
        }

        /** The largest part around a sound's button that has no other sound, at most one choice and no text field. */
        private fun row(sound: HtmlNode, area: HtmlNode): HtmlNode =
            (sequenceOf(sound) + sound.ancestors()).takeWhile { node ->
                node === sound || (node !== area && node.elements().count { it.soundKey != null } == 1 && node.elements().count { it.isPick } <= 1 && node.elements().none { it.tag == "input" || it.tag in Titles })
            }.last()

        private fun choice(pick: HtmlNode, labels: Map<String, Int>, sound: String?, texts: List<String>): Row {
            val value = pick.attributes.getValue("data-v")
            val text = pick.text()
            // Buttons that all say the same ("Pick", "odd") are named by what stands beside them.
            val shared = (labels[text] ?: 0) > 1 || (sound != null && text != value)
            if (shared && "pk" !in pick.classes) return Row.Mark(value, text, sound)
            return Row.Option(value, if (shared || text.isEmpty()) value else text, texts.filter { it != value && it != text }.joinToString(" · "), sound)
        }

        /** The pieces of text in [node] outside its buttons and the parts in [skip], in reading order. */
        private fun texts(node: HtmlNode, skip: Set<HtmlNode> = emptySet()): List<String> {
            val result = ArrayList<String>()
            fun visit(at: HtmlNode) {
                if (at.tag == "button" || at.tag == "textarea" || at.tag == "svg" || (at in skip && at !== node)) return
                // A sentence with a bold word in it is one piece.
                if (at.children.any { it is String && it.isNotBlank() }) result += at.text() else at.children.forEach { if (it is HtmlNode) visit(it) }
            }
            visit(node)
            return result.filter { it.isNotBlank() }
        }

        /** The page without the files written into it, which are most of its size, and those files. */
        internal fun split(page: ByteArray): Pair<String, List<ByteArray>> {
            val rest = ByteArrayOutputStream()
            val files = ArrayList<ByteArray>()
            var from = 0
            while (true) {
                val at = indexOf(page, DataUri, from)
                if (at < 0) break
                val start = at + DataUri.size
                var end = start
                while (end < page.size && page[end].toInt().toChar().let { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '=' }) end++
                rest.write(page, from, start - from)
                runCatching { Base64.getDecoder().decode(page.copyOfRange(start, end)) }.getOrNull()?.let { files += it }
                from = end
            }
            rest.write(page, from, page.size - from)
            return rest.toString(Charsets.UTF_8.name()) to files
        }

        private fun indexOf(data: ByteArray, part: ByteArray, from: Int): Int {
            outer@ for (i in from..data.size - part.size) {
                for (j in part.indices) if (data[i + j] != part[j]) continue@outer
                return i
            }
            return -1
        }

        /** T3 Code only embeds pictures, so a page brings its sounds in `auDi` chunks of a PNG: a name, a zero byte, the sound. */
        private fun sounds(png: ByteArray, into: MutableMap<String, ByteArray>) {
            if (png.size < 8 || png[1] != 'P'.code.toByte() || png[2] != 'N'.code.toByte()) return
            var at = 8
            while (at + 12 <= png.size) {
                val length = (0..3).fold(0L) { sum, i -> (sum shl 8) or (png[at + i].toLong() and 0xFF) }
                val end = at + 8 + length
                if (end + 4 > png.size) return
                if (String(png, at + 4, 4, Charsets.ISO_8859_1) == "auDi") {
                    val zero = (at + 8 until end.toInt()).firstOrNull { png[it] == 0.toByte() }
                    if (zero != null) into[String(png, at + 8, zero - at - 8, Charsets.UTF_8)] = png.copyOfRange(zero + 1, end.toInt())
                }
                at = (end + 4).toInt()
            }
        }
    }
}
