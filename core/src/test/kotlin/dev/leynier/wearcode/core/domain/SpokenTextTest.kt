package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.auth.VoiceMode
import dev.leynier.wearcode.core.auth.VoiceRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpokenTextTest {
    private fun spoken(vararg parts: String) = SpokenText(parts.toList())

    @Test fun partsReadAsOneMessage() {
        assertEquals("", SpokenText().text)
        assertEquals("Fix the login page.", spoken("Fix the login page.").text)
        assertEquals("Fix the login page. Then run the tests.", spoken("Fix the login page.", "Then run the tests.").text)
        assertEquals("Fix the login page and the footer", spoken("Fix the login page", "and the footer").text)
        assertEquals("Line\nnext", spoken("Line\n", "next").text)
        assertEquals("Really?", spoken("Really", "?").text)
    }

    @Test fun noSpacesInScriptsWrittenWithoutThem() {
        assertEquals("修复登录页面。然后运行测试。", spoken("修复登录页面。", "然后运行测试。").text)
        assertEquals("ログインを直して。テストも。", spoken("ログインを直して。", "テストも。").text)
        assertEquals("로그인을 고쳐 줘. 테스트도.", spoken("로그인을 고쳐 줘.", "테스트도.").text)
    }

    @Test fun redoReplacesOnlyTheLastPart() {
        val two = SpokenText().with("One.", redo = false).with("Two.", redo = false)
        assertEquals("One. Two.", two.text)
        assertEquals("One. Three.", two.with("Three.", redo = true).text)
        assertEquals("One. Two. Three.", two.with("Three.", redo = false).text)
        assertEquals("One.", two.before(redo = true))
        assertEquals("One. Two.", two.before(redo = false))
        assertEquals("New.", spoken("Old.").with("New.", redo = true).text)
        assertEquals("", spoken("Old.").before(redo = true))
    }

    @Test fun startsFromTextAFieldAlreadyHas() {
        assertEquals(SpokenText(), SpokenText.of(" "))
        assertEquals("Typed. Said.", SpokenText.of("Typed.").with("Said.", redo = false).text)
    }

    @Test fun endingKeepsWholeWords() {
        assertEquals("Short text.", SpokenText.ending("Short\ntext."))
        val long = SpokenText.ending("Please look at the import script and make it faster, then run every test again.", max = 30)
        assertEquals("…then run every test again.", long)
        assertTrue(SpokenText.ending("字".repeat(100), max = 20).length <= 21)
    }

    @Test fun cleanupSeesTheTextBefore() {
        val reply = VoiceRequest(VoiceMode.Reply, listOf("t3-watch"))
        assertEquals(reply, reply.continuing(""))
        assertEquals("One.", reply.continuing("One.").context)
        assertEquals("Which one?\nThe first.", VoiceRequest(VoiceMode.Answer, context = "Which one?").continuing("The first.").context)
    }
}
