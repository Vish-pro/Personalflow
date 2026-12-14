package space.vishwa.personalflow

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Reads the visible chat from the accessibility tree. Generic: messages on
 * the right are treated as "Me" and on the left as "Them", which matches
 * WhatsApp, Telegram, Messages and most chat apps. Known view ids are used
 * where an app exposes them.
 */
object ScreenReader {
    private const val MAX_NODES = 1500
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

    fun read(root: AccessibilityNodeInfo?, field: AccessibilityNodeInfo?, screenW: Int, screenH: Int): ChatContext {
        val pkg = root?.packageName?.toString()
        if (root == null) return ChatContext(appName(pkg), null, emptyList())

        val fieldBounds = Rect().also { field?.getBoundsInScreen(it) }
        val bottomLimit = if (field != null && fieldBounds.top > 0) fieldBounds.top else screenH
        val pieces = ArrayList<Piece>()
        var contact: String? = null
        var visited = 0

        // Depth-first walk, skipping text boxes and password fields. A node is
        // "quoted" when it or a parent has a view id like quoted_message /
        // quoted_title (WhatsApp's swipe-to-reply previews).
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        stack.addLast(root to false)
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val (node, parentQuoted) = stack.removeLast()
            visited++
            if (node.isPassword || node.isEditable) continue
            if (!node.isVisibleToUser) continue

            val id = node.viewIdResourceName
            val quoted = parentQuoted || (id != null && id.substringAfter(":id/").contains("quot", ignoreCase = true))
            val text = node.text?.toString()?.trim()
                ?: if (node.childCount == 0) node.contentDescription?.toString()?.trim() else null

            if (id != null && id in CONTACT_IDS && !text.isNullOrEmpty()) contact = text

            if (!text.isNullOrEmpty()) {
                val b = Rect()
                node.getBoundsInScreen(b)
                pieces.add(Piece(text, Box(b.left, b.top, b.right, b.bottom), quoted))
            }
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let { stack.addLast(it to quoted) }
        }

        val topBar = (screenH * 0.13).toInt()
        if (contact == null) {
            contact = pieces
                .filter { !it.quoted && it.box.top in 0..topBar && it.box.right - it.box.left < screenW * 0.8 && ChatParser.isMessageLike(it.text) }
                .minByOrNull { it.box.top }
                ?.text
                ?.take(60)
        }

        val (lines, replyingTo) = ChatParser.build(pieces, screenW, topBar, bottomLimit)
        return ChatContext(appName(pkg), contact, lines, replyingTo)
    }
}
