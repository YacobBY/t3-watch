package dev.leynier.wearcode.core.domain

/** Just enough HTML to read a page an agent made: elements, attributes and text, without layout or scripts. */
internal class HtmlNode(val tag: String, val attributes: Map<String, String>, val parent: HtmlNode?) {
    /** Child elements and, as strings, the text between them. */
    val children = ArrayList<Any>()

    val classes: List<String> get() = attributes["class"]?.split(' ').orEmpty()

    fun elements(): Sequence<HtmlNode> = sequence {
        for (child in children) if (child is HtmlNode) {
            yield(child)
            yieldAll(child.elements())
        }
    }

    fun ancestors(): Sequence<HtmlNode> = generateSequence(parent) { it.parent }

    /** What a reader sees of it, on one line. */
    fun text(): String = buildString { collect(this) }.replace(Regex("\\s+"), " ").trim()

    private fun collect(out: StringBuilder) {
        for (child in children) when (child) {
            is String -> out.append(child)
            is HtmlNode -> {
                if (child.tag in Blocks) out.append(' ')
                child.collect(out)
                if (child.tag in Blocks) out.append(' ')
            }
        }
    }

    companion object {
        private val Blocks = setOf("div", "p", "section", "li", "ul", "ol", "tr", "td", "br", "h1", "h2", "h3", "h4", "h5", "h6")
        private val Void = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
        private val Raw = setOf("script", "style")
        private val Attribute = Regex("""([^\s=/"'<>]+)(?:\s*=\s*("[^"]*"|'[^']*'|[^\s"'>]+))?""")
        private val Entity = Regex("&(#x?[0-9A-Fa-f]+|[A-Za-z]+);")
        private val Named = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "middot" to "·", "hellip" to "…",
            "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "times" to "×", "rarr" to "→",
        )
        private const val MAX_NODES = 40_000

        /** The page's elements under one root, and the text of its scripts. */
        fun parse(html: String): Pair<HtmlNode, String> {
            val root = HtmlNode("", emptyMap(), null)
            val scripts = StringBuilder()
            var open = root
            var at = 0
            var nodes = 0
            while (at < html.length && nodes++ < MAX_NODES) {
                val start = html.indexOf('<', at)
                if (start != at) {
                    val text = html.substring(at, if (start < 0) html.length else start)
                    if (text.isNotBlank() || open.children.isNotEmpty()) open.children += decode(text)
                }
                if (start < 0) break
                if (html.startsWith("<!--", start)) {
                    at = html.indexOf("-->", start).let { if (it < 0) html.length else it + 3 }
                    continue
                }
                val end = endOfTag(html, start)
                val body = html.substring(start + 1, end)
                at = minOf(end + 1, html.length)
                val closing = body.startsWith("/")
                val name = body.removePrefix("/").takeWhile { it.isLetterOrDigit() }.lowercase()
                if (name.isEmpty()) continue
                if (closing) {
                    // A closing tag without its opening one is ignored.
                    (sequenceOf(open) + open.ancestors()).firstOrNull { it.tag == name }?.let { open = it.parent ?: root }
                    continue
                }
                if (name in Raw) {
                    val close = html.indexOf("</$name", at, ignoreCase = true).let { if (it < 0) html.length else it }
                    if (name == "script") scripts.append(html, at, close).append('\n')
                    at = html.indexOf('>', close).let { if (it < 0) html.length else it + 1 }
                    continue
                }
                val node = HtmlNode(name, attributes(body.substring(name.length)), open)
                open.children += node
                if (name !in Void && !body.endsWith("/")) open = node
            }
            return root to scripts.toString()
        }

        /** The `>` that ends a tag; one inside a quoted attribute does not. */
        private fun endOfTag(html: String, start: Int): Int {
            var quote = ' '
            for (i in start + 1 until html.length) {
                val c = html[i]
                if (quote != ' ') { if (c == quote) quote = ' ' } else if (c == '"' || c == '\'') quote = c else if (c == '>') return i
            }
            return html.length
        }

        private fun attributes(text: String): Map<String, String> =
            Attribute.findAll(text).associate { it.groupValues[1].lowercase() to decode(it.groupValues[2].let { v -> if (v.length > 1 && v[0] in "\"'") v.substring(1, v.length - 1) else v }) }

        private fun decode(text: String): String = if ('&' !in text) text else Entity.replace(text) { match ->
            val code = match.groupValues[1]
            when {
                code.startsWith("#x", true) -> code.drop(2).toIntOrNull(16)?.let(::character)
                code.startsWith("#") -> code.drop(1).toIntOrNull()?.let(::character)
                else -> Named[code]
            } ?: match.value
        }

        private fun character(code: Int): String? = if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else null
    }
}
