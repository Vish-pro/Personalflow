package space.vishwa.personalflow

/** Small text helpers; pure Kotlin so they can be unit-tested. */
object Draft {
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
}

/** Tidies model output. */
object ReplyCleaner {
    private val STOCK_OPENERS = Regex(
        "^(message noted|noted|sure thing|absolutely|okay noted|ok noted)[,.!:;\\s-]*",
        RegexOption.IGNORE_CASE,
    )

    /** Strips quote marks and stock openers the draft didn't use; drops empties and repeats. */
    fun clean(raw: List<String>, draft: String = ""): List<String> {
        val mine = draft.lowercase()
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
