package space.vishwa.personalflow

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class ChatLine(val sender: String, val text: String)

/** What was on screen when the bubble was tapped. Lives only in memory. */
data class ChatContext(val appName: String, val contact: String?, val lines: List<ChatLine>) {
    fun toPrompt(): String = buildString {
        appendLine("App: $appName")
        if (contact != null) appendLine("Chat with: $contact")
        if (lines.isEmpty()) {
            appendLine("(No earlier messages could be read.)")
        } else {
            appendLine("Conversation on screen, oldest first (\"Me\" is the phone's owner, \"Them\" is the other side, \"?\" is unclear):")
            for (l in lines) appendLine("${l.sender}: ${l.text}")
        }
    }
}

/**
 * Reads the visible chat from the accessibility tree. Generic: messages on
 * the right are treated as "Me" and on the left as "Them", which matches
 * WhatsApp, Telegram, Messages and most chat apps. Known view ids are used
 * where an app exposes them.
 */
object ScreenReader {
    private const val MAX_LINES = 30
    private const val MAX_CHARS = 4000
    private const val MAX_NODES = 1500

    private val TIME = Regex("^\\d{1,2}[:.]\\d{2}(\\s?[ap]\\.?m\\.?)?$", RegexOption.IGNORE_CASE)
    private val NOISE = setOf(
        "today", "yesterday", "message", "type a message", "send", "voice message", "camera",
        "attach", "emoji", "sticker", "gif", "online", "typing…", "typing...", "back", "more options",
        "video call", "voice call", "call", "search", "read", "delivered", "sent", "seen",
    )

    private val CONTACT_IDS = listOf(
        "com.whatsapp:id/conversation_contact_name",
        "com.whatsapp.w4b:id/conversation_contact_name",
    )

    private val APP_NAMES = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "com.google.android.apps.messaging" to "Messages",
        "com.samsung.android.messaging" to "Samsung Messages",
        "com.google.android.gm" to "Gmail",
        "com.instagram.android" to "Instagram",
        "com.linkedin.android" to "LinkedIn",
        "com.Slack" to "Slack",
        "space.vishwa.personalflow" to "Personal Flow (test chat)",
    )

    fun appName(pkg: String?): String = APP_NAMES[pkg] ?: (pkg ?: "a chat app")

    private data class Piece(val text: String, val bounds: Rect)

    fun read(root: AccessibilityNodeInfo?, field: AccessibilityNodeInfo?, screenW: Int, screenH: Int): ChatContext {
        val pkg = root?.packageName?.toString()
        if (root == null) return ChatContext(appName(pkg), null, emptyList())

        val fieldBounds = Rect().also { field?.getBoundsInScreen(it) }
        val bottomLimit = if (field != null && fieldBounds.top > 0) fieldBounds.top else screenH
        val pieces = ArrayList<Piece>()
        var contact: String? = null
        var visited = 0

        // Depth-first walk, skipping text boxes and password fields.
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val node = stack.removeLast()
            visited++
            if (node.isPassword || node.isEditable) continue
            if (!node.isVisibleToUser) continue

            val id = node.viewIdResourceName
            val text = node.text?.toString()?.trim()
                ?: if (node.childCount == 0) node.contentDescription?.toString()?.trim() else null

            if (id != null && id in CONTACT_IDS && !text.isNullOrEmpty()) contact = text

            if (!text.isNullOrEmpty()) {
                val b = Rect()
                node.getBoundsInScreen(b)
                pieces.add(Piece(text, b))
            }
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let { stack.addLast(it) }
        }

        val topBar = (screenH * 0.13).toInt()
        if (contact == null) {
            contact = pieces
                .filter { it.bounds.top in 0..topBar && it.bounds.width() < screenW * 0.8 && isMessageLike(it.text) }
                .minByOrNull { it.bounds.top }
                ?.text
                ?.take(60)
        }

        val lines = pieces
            .filter { it.bounds.top > topBar && it.bounds.bottom <= bottomLimit + 4 }
            .filter { isMessageLike(it.text) }
            .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
            .map { ChatLine(senderOf(it.bounds, screenW), it.text.take(500)) }
            .fold(ArrayList<ChatLine>()) { acc, l -> if (acc.lastOrNull() != l) acc.add(l); acc }

        // Keep the newest lines within the size cap.
        val kept = ArrayDeque<ChatLine>()
        var chars = 0
        for (l in lines.asReversed()) {
            if (kept.size >= MAX_LINES || chars + l.text.length > MAX_CHARS) break
            kept.addFirst(l)
            chars += l.text.length
        }
        return ChatContext(appName(pkg), contact, kept.toList())
    }

    private fun isMessageLike(t: String): Boolean {
        if (t.length < 2 && !t.any { Character.isLetterOrDigit(it) }) return false
        if (TIME.matches(t)) return false
        if (t.lowercase() in NOISE) return false
        return true
    }

    private fun senderOf(b: Rect, screenW: Int): String {
        val left = b.left.toFloat() / screenW
        val right = b.right.toFloat() / screenW
        return when {
            left > 0.25f && right > 0.8f -> "Me"
            left < 0.2f && right < 0.85f -> "Them"
            left < 0.2f -> "Them"
            else -> "?"
        }
    }
}
