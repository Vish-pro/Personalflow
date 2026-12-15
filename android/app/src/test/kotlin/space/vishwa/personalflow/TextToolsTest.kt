package space.vishwa.personalflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up text only; no real conversations belong in this repo. */
class TextToolsTest {
    @Test
    fun placeholderIsNotADraft() {
        assertTrue(Draft.isPlaceholder("Message", null))
        assertTrue(Draft.isPlaceholder("Type a message", "Type a message"))
        assertTrue(Draft.isPlaceholder("  ", null))
        assertFalse(Draft.isPlaceholder("message me when you reach", null))
    }

    @Test
    fun cleanerDropsStockOpenersAndRepeats() {
        val out = ReplyCleaner.clean(
            listOf("Message noted, I'll bring it along.", "\"ok will get it\"", "OK WILL GET IT", " "),
            "ok see u",
        )
        assertEquals(listOf("I'll bring it along.", "ok will get it"), out)
    }

    @Test
    fun cleanerKeepsOpenersTheDraftUses() {
        val out = ReplyCleaner.clean(listOf("noted, will send by 5"), "noted will send 5")
        assertEquals(listOf("noted, will send by 5"), out)
    }
}
