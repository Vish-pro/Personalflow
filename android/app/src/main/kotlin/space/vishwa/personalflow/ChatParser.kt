package space.vishwa.personalflow

/** A screen rectangle, kept free of android.graphics so the parser can be unit-tested. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** One piece of visible text. [quoted] means it sits inside a quoted-reply preview. */
data class Piece(val text: String, val box: Box, val quoted: Boolean = false)

/** A quoted message: who wrote it ("Me", "Them" or "?") and its text. */
data class Quote(val sender: String, val text: String)

data class ChatLine(val sender: String, val text: String, val replyTo: Quote? = null)

/** What was on screen when the bubble was tapped. Lives only in memory. */
data class ChatContext(
    val appName: String,
    val contact: String?,
    val lines: List<ChatLine>,
    /** The message Me picked to answer (swipe-to-reply preview above the text box). */
    val replyingTo: Quote? = null,
) {
    val myLines: List<String> get() = lines.filter { it.sender == "Me" }.map { it.text }

    fun toPrompt(): String = buildString {
        appendLine("App: $appName")
        if (contact != null) appendLine("Chat with: $contact")
        if (lines.isEmpty()) {
            appendLine("(No earlier messages could be read.)")
        } else {
            appendLine("Conversation on screen, oldest first. \"Me\" is the phone's owner, \"Them\" is the other side, \"?\" is unclear.")
            for (l in lines) {
                val q = l.replyTo
                if (q != null) {
                    appendLine("${l.sender} (replying to ${q.sender}'s message \"${q.text}\"): ${l.text}")
                } else {
                    appendLine("${l.sender}: ${l.text}")
                }
            }
        }
        replyingTo?.let {
            appendLine()
            appendLine("Me has swiped to reply to ${it.sender}'s message: \"${it.text}\". Answer that message.")
        }
    }
}

/** Turns visible text pieces into chat lines. Pure Kotlin, no Android types. */
object ChatParser {
    const val MAX_LINES = 30
    const val MAX_CHARS = 4000

    private val TIME = Regex("^\\d{1,2}[:.]\\d{2}(\\s?[ap]\\.?m\\.?)?$", RegexOption.IGNORE_CASE)
    private val NOISE = setOf(
        "today", "yesterday", "message", "type a message", "send", "voice message", "camera",
        "attach", "emoji", "sticker", "gif", "online", "typing…", "typing...", "back", "more options",
        "video call", "voice call", "call", "search", "read", "delivered", "sent", "seen", "edited",
    )

    /** Placeholder text some apps report as the text box's content when it is empty. */
    private val PLACEHOLDERS = setOf(
        "message", "type a message", "write a message", "send a message", "text message",
        "reply", "write a reply", "add a comment", "aa", "message…", "message...",
        "rcs message", "sms message", "chat message", "start a message",
    )

    fun isPlaceholder(text: String, hint: String?): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        if (hint != null && t.equals(hint.trim(), ignoreCase = true)) return true
        return t.lowercase() in PLACEHOLDERS
    }

    fun isMessageLike(t: String): Boolean {
        if (t.length < 2 && !t.any { Character.isLetterOrDigit(it) }) return false
        if (TIME.matches(t)) return false
        if (t.lowercase() in NOISE) return false
        return true
    }

    fun senderOf(b: Box, screenW: Int): String {
        val left = b.left.toFloat() / screenW
        val right = b.right.toFloat() / screenW
        return when {
            left > 0.25f && right > 0.8f -> "Me"
            left < 0.2f -> "Them"
            else -> "?"
        }
    }

    private fun toQuote(group: List<Piece>): Quote? {
        if (group.isEmpty()) return null
        val first = group.first().text
        return if (group.size >= 2 && first.length <= 40) {
            val sender = if (first.equals("you", ignoreCase = true)) "Me" else "Them"
            Quote(sender, group.drop(1).joinToString(" ") { it.text }.take(300))
        } else {
            Quote("?", group.joinToString(" ") { it.text }.take(300))
        }
    }

    /**
     * Builds the chat from pieces between [topBar] and [bottomLimit] (the text
     * box's top). A quoted preview is attached to the message right after it; a
     * quoted preview with no message after it is the reply Me is composing.
     */
    fun build(pieces: List<Piece>, screenW: Int, topBar: Int, bottomLimit: Int): Pair<List<ChatLine>, Quote?> {
        val sorted = pieces
            .filter { it.box.top > topBar && it.box.bottom <= bottomLimit + 4 }
            .filter { isMessageLike(it.text) || (it.quoted && it.text.equals("you", ignoreCase = true)) }
            .sortedWith(compareBy({ it.box.top }, { it.box.left }))

        val lines = ArrayList<ChatLine>()
        val pending = ArrayList<Piece>()
        for (p in sorted) {
            if (p.quoted) {
                if (pending.lastOrNull()?.text != p.text) pending.add(p)
                continue
            }
            val line = ChatLine(senderOf(p.box, screenW), p.text.take(500), toQuote(pending))
            pending.clear()
            if (lines.lastOrNull()?.let { it.sender == line.sender && it.text == line.text } != true) lines.add(line)
        }
        val replyingTo = toQuote(pending)

        // Keep the newest lines within the size cap.
        val kept = ArrayDeque<ChatLine>()
        var chars = 0
        for (l in lines.asReversed()) {
            if (kept.size >= MAX_LINES || chars + l.text.length > MAX_CHARS) break
            kept.addFirst(l)
            chars += l.text.length
        }
        return kept.toList() to replyingTo
    }
}

/** Tidies model output; pure Kotlin so it can be unit-tested. */
object ReplyCleaner {
    private val STOCK_OPENERS = Regex(
        "^(message noted|noted|sure thing|absolutely|okay noted|ok noted)[,.!:;\\s-]*",
        RegexOption.IGNORE_CASE,
    )

    /** Strips quote marks and stock openers Me never uses; drops empties and repeats. */
    fun clean(raw: List<String>, myLines: List<String>): List<String> {
        val mine = myLines.joinToString(" ").lowercase()
        val out = ArrayList<String>()
        for (r in raw) {
            var t = r.trim().removeSurrounding("\"").trim()
            val opener = STOCK_OPENERS.find(t)
            if (opener != null && !mine.contains(opener.value.trim(' ', ',', '.', '!', ':', ';', '-').lowercase())) {
                val rest = t.substring(opener.range.last + 1).trim()
                if (rest.isNotEmpty()) t = if (t.first().isUpperCase()) rest.replaceFirstChar { c -> c.uppercase() } else rest
            }
            if (t.isNotEmpty() && out.none { it.equals(t, ignoreCase = true) }) out.add(t)
        }
        return out
    }
}
