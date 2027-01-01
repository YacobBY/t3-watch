package dev.leynier.wearcode.core.domain

/** One run of text with its inline styles. */
data class InlineSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val link: Boolean = false,
    /** The target of a link span; null for plain text. */
    val url: String? = null,
)

/** The block structure agents use: paragraphs, headings, (nested) lists, code, quotes, rules and tables. */
sealed interface MarkdownBlock {
    data class Paragraph(val spans: List<InlineSpan>) : MarkdownBlock
    data class Heading(val level: Int, val spans: List<InlineSpan>) : MarkdownBlock
    data class ListItem(val depth: Int, val marker: String, val spans: List<InlineSpan>) : MarkdownBlock
    data class Quote(val spans: List<InlineSpan>) : MarkdownBlock
    data class Code(val text: String) : MarkdownBlock
    data class TableRow(val cells: List<List<InlineSpan>>, val header: Boolean) : MarkdownBlock
    data object Rule : MarkdownBlock
    /** An embedded picture or video, on its own line even when the text has it inside a sentence. */
    data class Picture(val label: String, val source: MediaSource, val video: Boolean) : MarkdownBlock
}

/**
 * A small CommonMark subset sized for a watch: enough to keep an agent's answer readable
 * (bold, code, lists with nesting, headings) without a full renderer. Soft line breaks inside a
 * paragraph become spaces, as in the apps.
 */
object Markdown {
    private val Fence = Regex("""^\s*(```|~~~)""")
    private val HeadingLine = Regex("""^\s{0,3}(#{1,6})\s+(.*?)\s*#*\s*$""")
    private val RuleLine = Regex("""^\s{0,3}([-*_])(\s*\1){2,}\s*$""")
    private val ListLine = Regex("""^(\s*)([-*+•]|\d{1,3}[.)])\s+(.*)$""")
    private val QuoteLine = Regex("""^\s{0,3}>\s?(.*)$""")
    private val TableSeparator = Regex("""^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$""")

    fun parse(text: String): List<MarkdownBlock> {
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraph = StringBuilder()
        var listItem: Triple<Int, String, StringBuilder>? = null
        var quote: StringBuilder? = null
        var tableRows = 0

        fun flush() {
            if (paragraph.isNotBlank()) blocks += withPictures(paragraph.toString()) { MarkdownBlock.Paragraph(it) }
            paragraph.clear()
            listItem?.let { (depth, marker, body) -> blocks += withPictures(body.toString()) { MarkdownBlock.ListItem(depth, marker, it) } }
            listItem = null
            quote?.let { if (it.isNotBlank()) blocks += MarkdownBlock.Quote(inline(it.toString().trim())) }
            quote = null
        }

        val lines = text.replace("\r\n", "\n").split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (Fence.containsMatchIn(line)) {
                flush()
                tableRows = 0
                val fence = Fence.find(line)!!.groupValues[1]
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith(fence)) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                blocks += MarkdownBlock.Code(code.toString().trimEnd())
                i++
                continue
            }
            if (line.isBlank()) {
                flush()
                tableRows = 0
                i++
                continue
            }
            val trimmed = line.trim()
            if (trimmed.startsWith("|") || (tableRows > 0 && trimmed.contains('|'))) {
                flush()
                if (!TableSeparator.matches(line)) {
                    val cells = trimmed.trim('|').split('|').map { inline(it.trim()) }
                    blocks += MarkdownBlock.TableRow(cells, header = tableRows == 0 && i + 1 < lines.size && TableSeparator.matches(lines[i + 1]))
                }
                tableRows++
                i++
                continue
            }
            tableRows = 0
            val heading = HeadingLine.matchEntire(line)
            if (heading != null) {
                flush()
                blocks += MarkdownBlock.Heading(heading.groupValues[1].length, inline(heading.groupValues[2]))
                i++
                continue
            }
            if (RuleLine.matches(line)) {
                flush()
                blocks += MarkdownBlock.Rule
                i++
                continue
            }
            val listMatch = ListLine.matchEntire(line)
            if (listMatch != null) {
                flush()
                val indent = listMatch.groupValues[1].replace("\t", "    ").length
                val raw = listMatch.groupValues[2]
                val marker = if (raw.first().isDigit()) raw.dropLast(1) + "." else "•"
                listItem = Triple((indent / 2).coerceAtMost(3), marker, StringBuilder(listMatch.groupValues[3]))
                i++
                continue
            }
            val quoteMatch = QuoteLine.matchEntire(line)
            if (quoteMatch != null) {
                if (quote == null) flush()
                val q = quote ?: StringBuilder().also { quote = it }
                if (q.isNotEmpty()) q.append(' ')
                q.append(quoteMatch.groupValues[1])
                i++
                continue
            }
            // A continuation line: belongs to the open list item or quote, else to the paragraph.
            val open = listItem
            when {
                open != null -> open.third.append(' ').append(trimmed)
                quote != null -> quote!!.append(' ').append(trimmed)
                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append(' ')
                    paragraph.append(trimmed)
                }
            }
            i++
        }
        flush()
        return blocks
    }

    // While emphasis is read, each code span and link stands in the text as one private-use character,
    // so `**bold with `code` inside**` is bold as a whole and markers inside code stay literal.
    private const val FIRST_HELD = '\uE000'
    private const val LAST_HELD = '\uF8FF'
    private val InlineCode = Regex("`+([^`]+?)`+")
    private val Link = Regex("""!?\[([^\]]*)]\(([^)\s]*)(?:\s+"[^"]*")?\)""")

    /** Bare `https://…` addresses in plain text become links, as GitHub-flavoured Markdown does. */
    private val BareUrl = Regex("""https?://[^\s<>()`\uE000-\uF8FF]+[^\s<>()`.,;:!?'"*\uE000-\uF8FF]""")

    /** `![alt](target)`, alone or as the face of a link; the target may be `<in brackets>` to hold spaces. */
    private const val TARGET = """\(\s*(<[^>\n]+>|[^)\s]+)(?:\s+"[^"]*")?\s*\)"""
    private val Embed = Regex("""\[!\[([^\]]*)]$TARGET]\([^)]*\)|!\[([^\]]*)]$TARGET""")

    /** Splits [text] around the pictures in it. */
    private fun withPictures(text: String, block: (List<InlineSpan>) -> MarkdownBlock): List<MarkdownBlock> {
        val code = InlineCode.findAll(text).map { it.range }.toList()
        val out = mutableListOf<MarkdownBlock>()
        var last = 0
        fun text(until: Int) {
            val part = text.substring(last, until).trim()
            if (part.isNotEmpty()) out += block(inline(part))
        }
        for (match in Embed.findAll(text)) {
            if (code.any { match.range.first in it }) continue
            val (linkedAlt, linkedTarget, alt, target) = match.destructured
            val source = Media.source(linkedTarget.ifEmpty { target }, embedded = true) ?: continue
            text(match.range.first)
            out += MarkdownBlock.Picture(Media.label(linkedAlt.ifEmpty { alt }, source), source, Media.isVideo(source))
            last = match.range.last + 1
        }
        text(text.length)
        return out
    }

    /**
     * The start of a long answer, about [limit] characters cut at a word, or null when the whole answer is
     * short enough to show. A watch screen holds some 190 characters.
     */
    fun preview(blocks: List<MarkdownBlock>, limit: Int = 260): List<MarkdownBlock>? {
        if (blocks.sumOf(::length) <= limit * 2) return null
        val out = mutableListOf<MarkdownBlock>()
        var used = 0
        for (block in blocks) {
            val size = length(block)
            if (used + size > limit) {
                if (limit - used >= 60) shorten(block, limit - used)?.let { out += it }
                break
            }
            out += block
            used += size
        }
        while (out.lastOrNull().let { it is MarkdownBlock.Heading || it is MarkdownBlock.Rule }) out.removeLast()
        return out.ifEmpty { null }
    }

    /** A picture takes the room of a few lines. */
    private fun length(block: MarkdownBlock): Int = when (block) {
        is MarkdownBlock.Paragraph -> plain(block.spans).length
        is MarkdownBlock.Heading -> plain(block.spans).length
        is MarkdownBlock.ListItem -> plain(block.spans).length
        is MarkdownBlock.Quote -> plain(block.spans).length
        is MarkdownBlock.Code -> block.text.length
        is MarkdownBlock.TableRow -> block.cells.sumOf { plain(it).length }
        is MarkdownBlock.Picture -> 120
        MarkdownBlock.Rule -> 0
    }

    private fun shorten(block: MarkdownBlock, room: Int): MarkdownBlock? = when (block) {
        is MarkdownBlock.Paragraph -> MarkdownBlock.Paragraph(shorten(block.spans, room))
        is MarkdownBlock.ListItem -> block.copy(spans = shorten(block.spans, room))
        is MarkdownBlock.Quote -> MarkdownBlock.Quote(shorten(block.spans, room))
        else -> null
    }

    private fun shorten(spans: List<InlineSpan>, room: Int): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        var left = room
        for (span in spans) {
            if (span.text.length <= left) {
                out += span
                left -= span.text.length
                continue
            }
            val cut = span.text.take(left)
            out += span.copy(text = if (' ' in cut) cut.substringBeforeLast(' ') else if (out.isEmpty()) cut else "")
            break
        }
        while (out.size > 1 && out.last().text.isBlank()) out.removeLast()
        return out.dropLast(1) + out.takeLast(1).map { it.copy(text = it.text.trimEnd() + "…") }
    }

    fun inline(text: String): List<InlineSpan> {
        val held = mutableListOf<InlineSpan>()
        fun Regex.hold(source: String, span: (MatchResult) -> InlineSpan) = replace(source) { match ->
            if (FIRST_HELD + held.size > LAST_HELD) return@replace match.value
            held += span(match)
            (FIRST_HELD + held.lastIndex).toString()
        }
        fun release(span: InlineSpan): List<InlineSpan> {
            val out = mutableListOf<InlineSpan>()
            var last = 0
            span.text.forEachIndexed { i, char ->
                val inner = if (char in FIRST_HELD..LAST_HELD) held[char - FIRST_HELD] else return@forEachIndexed
                out += span.copy(text = span.text.substring(last, i))
                val parts = if (inner.code) listOf(inner) else emphasis(listOf(InlineSpan(inner.text))).flatMap(::release)
                parts.mapTo(out) {
                    it.copy(
                        bold = it.bold || span.bold,
                        italic = it.italic || span.italic,
                        strike = it.strike || span.strike,
                        link = it.link || inner.link || span.link,
                        url = it.url ?: inner.url ?: span.url,
                    )
                }
                last = i + 1
            }
            return out + span.copy(text = span.text.substring(last))
        }

        var rest = text.filterNot { it in FIRST_HELD..LAST_HELD }
        rest = InlineCode.hold(rest) { InlineSpan(it.groupValues[1], code = true) }
        rest = Link.hold(rest) { InlineSpan(it.groupValues[1].ifEmpty { it.groupValues[2] }, link = true, url = it.groupValues[2].ifEmpty { null }) }
        rest = BareUrl.hold(rest) { InlineSpan(it.value, link = true, url = it.value) }
        return merge(emphasis(listOf(InlineSpan(rest))).flatMap(::release).filter { it.text.isNotEmpty() })
    }

    private val Emphasis = listOf(
        Regex("""\*\*(?=\S)(.+?)(?<=\S)\*\*""") to { s: InlineSpan -> s.copy(bold = true) },
        Regex("""(?<![\w])__(?=\S)(.+?)(?<=\S)__(?![\w])""") to { s: InlineSpan -> s.copy(bold = true) },
        Regex("""~~(?=\S)(.+?)(?<=\S)~~""") to { s: InlineSpan -> s.copy(strike = true) },
        Regex("""(?<![*\w])\*(?=[^\s*])(.+?)(?<=[^\s*])\*(?![*\w])""") to { s: InlineSpan -> s.copy(italic = true) },
        Regex("""(?<![\w])_(?=\S)(.+?)(?<=\S)_(?![\w])""") to { s: InlineSpan -> s.copy(italic = true) },
    )

    private fun emphasis(spans: List<InlineSpan>): List<InlineSpan> = Emphasis.fold(spans) { acc, (regex, style) ->
        acc.flatMap { span ->
            val parts = mutableListOf<InlineSpan>()
            var last = 0
            for (m in regex.findAll(span.text)) {
                if (m.range.first > last) parts += span.copy(text = span.text.substring(last, m.range.first))
                parts += style(span.copy(text = m.groupValues[1]))
                last = m.range.last + 1
            }
            if (last < span.text.length) parts += span.copy(text = span.text.substring(last))
            parts
        }
    }

    private fun merge(spans: List<InlineSpan>): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        for (span in spans) {
            val prev = out.lastOrNull()
            if (prev != null && prev.copy(text = "") == span.copy(text = "")) out[out.lastIndex] = prev.copy(text = prev.text + span.text)
            else out += span
        }
        return out
    }

    /** Plain text of a span list, for previews and accessibility. */
    fun plain(spans: List<InlineSpan>): String = spans.joinToString("") { it.text }
}
