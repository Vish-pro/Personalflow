package space.vishwa.personalflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up chats only; no real conversations belong in this repo. */
class ChatParserTest {
    private val w = 1080
    private fun them(text: String, top: Int, quoted: Boolean = false) = Piece(text, Box(70, top, 600, top + 50), quoted)
    private fun me(text: String, top: Int, quoted: Boolean = false) = Piece(text, Box(500, top, 1040, top + 50), quoted)

    @Test
    fun placeholderIsNotADraft() {
        assertTrue(ChatParser.isPlaceholder("Message", null))
        assertTrue(ChatParser.isPlaceholder("Type a message", "Type a message"))
        assertTrue(ChatParser.isPlaceholder("  ", null))
        assertFalse(ChatParser.isPlaceholder("message me when you reach", null))
    }

    @Test
    fun quotedReplyIsAttachedToTheMessageAfterIt() {
        val pieces = listOf(
            them("Naale banni office ge", 400),
            them("You", 500, quoted = true),
            them("Bringing the files tomorrow", 550, quoted = true),
            them("Umbrella bhi le aana", 610),
            them("10:10 pm", 620),
            me("ok", 700),
        )
        val (lines, replyingTo) = ChatParser.build(pieces, w, 200, 2000)
        assertEquals(3, lines.size)
        assertEquals("Them", lines[1].sender)
        assertEquals("Umbrella bhi le aana", lines[1].text)
        assertEquals(Quote("Me", "Bringing the files tomorrow"), lines[1].replyTo)
        assertEquals("Me", lines[2].sender)
        assertNull(replyingTo)
        // The quoted text must not appear as if Them had written it.
        assertTrue(lines.none { it.text == "Bringing the files tomorrow" })
    }

    @Test
    fun swipeReplyPreviewAboveTheBoxIsWhatMeIsAnswering() {
        val pieces = listOf(
            them("Kal kitne baje milna hai?", 400),
            me("dekhte hain", 500),
            them("Asha", 1300, quoted = true),
            them("Kal kitne baje milna hai?", 1350, quoted = true),
        )
        val (lines, replyingTo) = ChatParser.build(pieces, w, 200, 1420)
        assertEquals(2, lines.size)
        assertEquals(Quote("Them", "Kal kitne baje milna hai?"), replyingTo)
        val prompt = ChatContext("WhatsApp", "Asha", lines, replyingTo).toPrompt()
        assertTrue(prompt.contains("swiped to reply to Them's message: \"Kal kitne baje milna hai?\""))
    }

    @Test
    fun myLinesAreTheOnesOnTheRight() {
        val (lines, _) = ChatParser.build(listOf(them("hege idiya", 400), me("chennagidini", 500)), w, 200, 2000)
        assertEquals(listOf("chennagidini"), ChatContext("x", null, lines).myLines)
    }

    @Test
    fun cleanerDropsStockOpenersAndRepeats() {
        val out = ReplyCleaner.clean(
            listOf("Message noted, I'll bring it along.", "\"ok will get it\"", "OK WILL GET IT", " "),
            listOf("ok", "see u"),
        )
        assertEquals(listOf("I'll bring it along.", "ok will get it"), out)
    }

    @Test
    fun cleanerKeepsOpenersMeActuallyUses() {
        val out = ReplyCleaner.clean(listOf("noted, will send by 5"), listOf("noted"))
        assertEquals(listOf("noted, will send by 5"), out)
    }
}
