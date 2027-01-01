package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaTest {
    private fun embed(target: String) = Media.source(target, embedded = true)

    @Test fun destinations() {
        assertEquals(MediaSource.HostFile("/home/x/a b.png"), embed("</home/x/a b.png>"))
        assertEquals(MediaSource.HostFile("/home/x/a b.png"), embed("/home/x/a%20b.png"))
        assertEquals(MediaSource.HostFile("/home/x/a b.png"), embed("file:///home/x/a%20b.png"))
        assertEquals(MediaSource.HostFile("out/100%.png"), embed("out/100%.png"))
        assertEquals(MediaSource.HostFile("C:\\shots\\a.PNG"), embed("C:\\shots\\a.PNG"))
        assertEquals(MediaSource.Web("https://x.dev/a.png?s=1"), embed("https://x.dev/a.png?s=1"))
        assertEquals(MediaSource.Web("https://x.dev/badge"), embed("https://x.dev/badge"))
        // A plain link to a page is no picture, nor is an embedded document.
        assertNull(Media.source("https://x.dev/badge", embedded = false))
        assertNull(embed("/home/x/report.pdf"))
        assertNull(embed("data:image/png;base64,AAAA"))
        assertNull(embed("//server/share/a.png"))
        assertNull(embed("\\\\server\\share\\a.png"))
        assertNull(embed("file://server/share/a.png"))
        assertNull(embed(""))
    }

    @Test fun sourcesSurviveNavigation() {
        for (source in listOf(MediaSource.Attachment("att-1"), MediaSource.HostFile("/a/b:c.png"), MediaSource.Web("https://x.dev/a.png"))) {
            assertEquals(source, MediaSource.decode(source.encode()))
        }
        assertNull(MediaSource.decode("nonsense"))
        assertEquals("media-file", MediaSource.HostFile("/a.png").resource("t1")!!.str("_tag"))
        assertEquals("att-1", MediaSource.Attachment("att-1").resource("t1")!!.str("attachmentId"))
    }

    @Test fun picturesGetTheirOwnLine() {
        val blocks = Markdown.parse("Before ![The chart](/w/chart.png) after\n\n- item ![](clip.mp4)\n\n`![not](/a/picture.png)`")
        assertEquals("Before", Markdown.plain((blocks[0] as MarkdownBlock.Paragraph).spans))
        assertEquals(MarkdownBlock.Picture("The chart", MediaSource.HostFile("/w/chart.png"), video = false), blocks[1])
        assertEquals("after", Markdown.plain((blocks[2] as MarkdownBlock.Paragraph).spans))
        assertIs<MarkdownBlock.ListItem>(blocks[3])
        assertEquals(MarkdownBlock.Picture("clip.mp4", MediaSource.HostFile("clip.mp4"), video = true), blocks[4])
        assertEquals("![not](/a/picture.png)", Markdown.plain((blocks[5] as MarkdownBlock.Paragraph).spans))
        assertEquals(6, blocks.size)
    }

    @Test fun linkedPictureLeavesNoBrackets() {
        val blocks = Markdown.parse("[![Build](https://x.dev/b.png)](https://x.dev/ci) ok")
        assertEquals(MarkdownBlock.Picture("Build", MediaSource.Web("https://x.dev/b.png"), video = false), blocks[0])
        assertEquals("ok", Markdown.plain((blocks[1] as MarkdownBlock.Paragraph).spans))
    }

    @Test fun embeddedDocumentStaysALink() {
        val spans = (Markdown.parse("![Report](/w/report.pdf)").single() as MarkdownBlock.Paragraph).spans
        assertEquals("Report", spans.single().text)
        assertEquals("/w/report.pdf", spans.single().url)
    }

    @Test fun shortAnswersAreShownWhole() {
        assertNull(Markdown.preview(Markdown.parse("word ".repeat(60)), limit = 200))
    }

    @Test fun longAnswerIsCutAtAWord() {
        val preview = assertNotNull(Markdown.preview(Markdown.parse("First part.\n\n" + "**word** and ".repeat(80)), limit = 200))
        assertEquals("First part.", Markdown.plain((preview[0] as MarkdownBlock.Paragraph).spans))
        val cut = Markdown.plain((preview[1] as MarkdownBlock.Paragraph).spans)
        assertTrue(cut.endsWith("word…") || cut.endsWith("and…"), cut)
        assertTrue(cut.length in 150..195, "${cut.length}")
    }

    @Test fun previewDoesNotEndOnAHeadingOrCutCode() {
        val preview = assertNotNull(Markdown.preview(Markdown.parse("Intro text here.\n\n## Details\n\n```\n" + "x = 1\n".repeat(200) + "```"), limit = 200))
        assertEquals(1, preview.size)
        // Nothing that can be cut: then the whole answer is shown.
        assertNull(Markdown.preview(Markdown.parse("```\n" + "x = 1\n".repeat(200) + "```"), limit = 200))
    }

    @Test fun messagesKeepTheirAttachments() {
        val projection = T3Json.parseToJsonElement(
            """{"visibleTurnItems":[
              {"position":1,"item":{"id":"u1","type":"user_message","text":"","attachments":[{"type":"image","id":"att1","name":"a.png","mimeType":"image/png","sizeBytes":10}]}},
              {"position":2,"item":{"id":"u2","type":"user_message","text":"see","attachments":[{"type":"file","id":"att2","name":"a.pdf","mimeType":"application/pdf","sizeBytes":10}]}},
              {"position":3,"item":{"id":"u3","type":"user_message","text":" ","attachments":[]}},
              {"position":4,"item":{"id":"m1","type":"assistant_message","text":"done"}}]}""",
        ).jsonObject
        assertEquals(
            listOf(
                TimelineEntry.UserMessage("u1", "", listOf(MediaSource.Attachment("att1"))),
                TimelineEntry.UserMessage("u2", "see", files = listOf("a.pdf")),
                TimelineEntry.AgentMessage("m1", "done", streaming = false),
            ),
            Timeline.fromProjection(projection),
        )
    }
}
