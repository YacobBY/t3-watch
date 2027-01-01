package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.domain.Questionnaire.Answer
import dev.leynier.wearcode.core.domain.Questionnaire.Row
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuestionnaireTest {
    private fun parse(html: String) = Questionnaire.parse(html.encodeToByteArray())

    /** A PNG with sounds in it, as such pages carry them. */
    private fun png(vararg sounds: Pair<String, String>): String {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        fun chunk(type: String, data: ByteArray) {
            out.write(ByteBuffer.allocate(4).putInt(data.size).array()); out.write(type.encodeToByteArray()); out.write(data); out.write(ByteArray(4))
        }
        chunk("IHDR", ByteArray(13))
        for ((name, data) in sounds) chunk("auDi", name.encodeToByteArray() + 0 + data.encodeToByteArray())
        chunk("IEND", ByteArray(0))
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray())
    }

    private val simple = """<!doctype html><html><head><title>x</title><style>.q{color:red}</style><script>var L="elsewhere";</script></head><body><div class='sx'>
        <h4>Import</h4><div class='nt'>Two things first.</div>
        <div class='q'><div class='t'>1. Which database &amp; why?</div><div class='nt'>SQLite needs <b>no</b> server.</div><div class='p'>
        <button class='pk' data-n='db' data-v='SQLite' data-m='0'>SQLite</button><button class='pk' data-n='db' data-v='It&#x27;s Postgres' data-m='0'>It&#x27;s Postgres</button>
        <input class='own' data-n='db' placeholder='or write your own'></div></div>
        <div class='q'><div class='t'>2. What runs first?</div><div class='p'>
        <button class='pk' data-n='checks' data-v='Backup' data-m='1'>Backup</button><button class='pk' data-n='checks' data-v='Row count' data-m='1'>Row count</button></div></div>
        <div class='ab'>Copy this into the chat.</div><textarea id='out' readonly></textarea><button id='cp'>Copy</button></div>
        <script>(function(){var L="Choices",P={},W={};o.value=parts.length?L+': '+parts.join('; '):'(nothing)';})();</script></body></html>"""

    @Test fun readsQuestionsChoicesAndNotes() {
        val page = assertNotNull(parse(simple))
        assertEquals("Choices", page.label)
        assertEquals("Import\nTwo things first.", page.intro)
        assertFalse(page.hasMore)
        val (db, checks) = page.questions
        assertEquals("1. Which database & why?", db.text)
        assertEquals("SQLite needs no server.", db.note)
        assertEquals(listOf("SQLite", "It's Postgres"), db.rows.map { (it as Row.Option).value })
        assertTrue(db.single && db.own)
        assertEquals("2. What runs first?", checks.text)
        assertTrue(checks.multi && !checks.single && !checks.own)
    }

    @Test fun answersBecomeTheLineThePageWouldCopy() {
        val page = assertNotNull(parse(simple))
        assertNull(page.line(emptyMap()))
        assertNull(page.line(mapOf("db" to Answer(own = " "))))
        assertEquals("Choices: db=SQLite", page.line(mapOf("db" to Answer(listOf("SQLite")))))
        assertEquals(
            "Choices: db=SQLite + but only for now; checks=Backup + Row count",
            page.line(mapOf("checks" to Answer(listOf("Backup", "Row count")), "db" to Answer(listOf("SQLite"), own = " but only for now "))),
        )
    }

    private val sounds = """<body><section><h3>1. Do the letters sound right?</h3><p>Tap a letter to hear it.</p>
        <div class='bord'><div class='let'><button class='sp' data-t='a' data-k='0' aria-label='Play a'>a</button><button class='odd' data-n='letters' data-v='a'>odd</button></div>
        <div class='let'><button class='sp' data-t='two words' data-k='1'>two words</button><button class='odd' data-n='letters' data-v='two words'>odd</button></div></div>
        <div class='p'><button class='pk' data-n='letters' data-v='All good'>All good</button><input data-n='letters' placeholder='or write'></div></section>
        <section><h3>2. Which voice?</h3>
        <div class='r'><button class='sp' data-k='2' aria-label='Play'>▶</button><div class='w'><b>Voice 1</b><span>low and slow</span></div><button class='pk' data-n='voice' data-v='Voice 1'>Pick</button></div>
        <div class='r'><button class='sp' data-k='3' aria-label='Play'>▶</button><div class='w'><b>Voice 2</b><span>bright</span></div><button class='pk' data-n='voice' data-v='Voice 2'>Pick</button></div>
        <div class='r'><button class='sp' data-k='4' aria-label='Play'>▶</button><div class='w'><b>Now</b><span>for comparison</span></div></div>
        <div class='p'><button class='pk' data-n='voice' data-v='Neither'>Neither</button></div></section>
        <section><h3>Your choice</h3><textarea id='uit' readonly></textarea><button id='kop'>Copy</button></section>
        <script>var u="@PNG@",o=x.length?'Voices: '+x.join('; '):'';</script></body>"""
        .replace("@PNG@", png("0" to "OggS-a", "1" to "OggS-b", "2" to "OggS-c", "3" to "OggS-d", "4" to "OggS-e"))

    @Test fun readsSoundsAndMarks() {
        val page = assertNotNull(parse(sounds))
        assertEquals("Voices", page.label)
        assertEquals("OggS-d", page.sounds.getValue("3").decodeToString())
        assertFalse(page.hasMore)
        val (letters, voice) = page.questions
        assertEquals(listOf(Row.Mark("a", "odd", "0"), Row.Mark("two words", "odd", "1"), Row.Option("All good", "All good", "", null)), letters.rows)
        assertEquals("Tap a letter to hear it.", letters.note)
        assertFalse(letters.single)
        assertEquals("2. Which voice?", voice.text)
        assertEquals("", voice.note)
        assertEquals(
            listOf(Row.Option("Voice 1", "Voice 1", "low and slow", "2"), Row.Option("Voice 2", "Voice 2", "bright", "3"), Row.Sound("Now", "for comparison", "4"), Row.Option("Neither", "Neither", "", null)),
            voice.rows,
        )
        assertEquals("Voices: letters=odd: a, two words; voice=Voice 2", page.line(mapOf("letters" to Answer(marks = listOf("a", "two words")), "voice" to Answer(listOf("Voice 2")))))
    }

    @Test fun saysWhenAPageHoldsMore() {
        assertTrue(assertNotNull(parse("<div class='q'><div class='t'>Which one?</div><img src='${png()}'><button data-n='a' data-v='1'>1</button></div>")).hasMore)
        // A sound that no question plays.
        assertTrue(assertNotNull(parse("<div class='q'><div class='t'>Which?</div><button data-n='a' data-v='1'>1</button></div><script>var u='${png("x" to "ID3")}'</script>")).hasMore)
    }

    @Test fun otherPagesAskNothing() {
        assertNull(parse(""))
        assertNull(parse("<h1>Report</h1><p>Done < 5 minutes</p><button onclick='x()'>More</button>"))
        assertNull(Questionnaire.parse(ByteArray(2_000) { (it * 7).toByte() }))
    }

    @Test fun brokenPagesDoNotFail() {
        assertEquals("Q", assertNotNull(parse("<div><h3>Q</h3><p>open <b>tags<button data-n=a data-v=1>1</button></i></section><button data-n='a' data-v='2")).questions.single().text)
        assertEquals("a", assertNotNull(parse("<button data-n='a' data-v='yes'>yes</button>")).questions.single().text)
        for (cut in 0..sounds.length) parse(sounds.take(cut))
    }

    @Test fun anOptionShowsItsTextAndAnswersItsValue() {
        val option = assertNotNull(parse("<div class='q'><div class='t'>Go?</div><button data-n='go' data-v='yes'>Yes, go on</button><button data-n='go' data-v='no'>No</button></div>")).questions.single().rows.first()
        assertEquals(Row.Option("yes", "Yes, go on", "", null), option)
    }

    private fun timeline(vararg items: String) = Timeline.fromProjection(
        T3Json.parseToJsonElement("""{"visibleTurnItems":[${items.withIndex().joinToString(",") { (i, item) -> """{"position":$i,"item":$item}""" }}]}""") as JsonObject,
    )

    private fun page(id: String) = """{"id":"$id","type":"dynamic_tool","status":"completed","toolName":"mcp__t3-code__html_render","output":{"htmlRender":{"attachmentId":"$id-html","title":" Import ","height":800}},"outputOmitted":true}"""
    private val user = """{"id":"u","type":"user_message","text":"Go on"}"""
    private val agent = """{"id":"a","type":"assistant_message","text":"Answer these."}"""

    @Test fun aThreadShowsItsPagesUntilTheyAreAnswered() {
        val shown = timeline(user, page("p1"), agent)
        assertEquals(TimelineEntry.Page("p1", "Import", "p1-html"), shown[1])
        assertEquals(listOf("p1"), Timeline.openPages(shown).map { it.id })
        assertEquals(listOf("p2"), Timeline.openPages(timeline(page("p1"), user, page("p2"), agent)).map { it.id })
        assertEquals(emptyList(), Timeline.openPages(timeline(page("p1"), agent, user)))
        // A page is something said, not one of a run of tool calls.
        assertEquals(3, Timeline.blocks(shown).size)
    }

    @Test fun wordsAToolShowedReadAsTheAgents() {
        val shown = timeline("""{"id":"s","type":"dynamic_tool","status":"completed","toolName":"mcp__t3-code__send_to_user","output":{"sentMessage":"**Ready** to install."}}""", """{"id":"t","type":"dynamic_tool","status":"completed","toolName":"ToolSearch","outputOmitted":true}""")
        assertEquals("**Ready** to install.", (shown[0] as TimelineEntry.AgentMessage).text)
        assertTrue(shown[1] is TimelineEntry.Activity)
    }
}
