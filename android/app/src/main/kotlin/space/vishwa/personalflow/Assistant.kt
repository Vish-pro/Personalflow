package space.vishwa.personalflow

import android.content.Context

/** Builds the prompts and turns Gemini's answers into text to insert. */
object Assistant {

    private fun key(ctx: Context): String =
        Prefs.apiKey(ctx) ?: throw FlowException("Add your Gemini API key in Personal Flow to get suggestions.")

    private fun replyLanguageRule(lang: String) = when (lang) {
        "english" -> "Write in English."
        "hinglish" -> "Write in Hinglish: Hindi words in Roman letters mixed naturally with English, the way people text in India."
        else -> "Write in the same language and script the conversation mostly uses (for example English, Hinglish, Kannada or Konkani in Roman letters)."
    }

    private fun voiceLanguageRule(lang: String) = when (lang) {
        "hinglish" -> "Write it in Hinglish: Hindi words in Roman letters mixed naturally with English."
        "same" -> "Write it in the language they spoke, using that language's usual script."
        else -> "Write it in natural, fluent English (translate if they spoke another language; don't translate word for word)."
    }

    private const val COMMON_RULES = """
Rules:
- Write as the phone's owner ("Me"), in first person, ready to send.
- Don't invent facts, dates, amounts, prices or promises. If a detail is unknown, keep it general or ask.
- No quotation marks around the message, no explanations, never mention being an AI.
"""

    /** Three reply suggestions for the chat on screen. */
    fun suggestReplies(ctx: Context, chat: ChatContext, draft: String, tone: Tone): List<String> {
        if (chat.lines.isEmpty() && draft.isBlank()) {
            throw FlowException("I couldn't read this chat. Type a few words and tap Complete, or use voice.")
        }
        val prompt = buildString {
            appendLine("You suggest chat replies for the owner of this phone (\"Me\").")
            appendLine("Tone: ${tone.instruction}")
            appendLine(replyLanguageRule(Prefs.replyLang(ctx)))
            append(COMMON_RULES)
            appendLine("- Reply to the latest messages from the other side. Keep each reply under 40 words unless the question really needs more.")
            appendLine("- Give 3 replies that differ in what they say (for example: agree, ask a question, a polite alternative), not just in wording.")
            appendLine()
            append(chat.toPrompt())
            if (draft.isNotBlank()) {
                appendLine()
                appendLine("Me has already started typing this, so each reply should build on it: \"${draft.take(600)}\"")
            }
            appendLine()
            appendLine("Return only JSON: {\"replies\": [\"...\", \"...\", \"...\"]}")
        }
        val json = Gemini.parseJson(Gemini.generate(key(ctx), Prefs.model(ctx), prompt))
        val arr = json.optJSONArray("replies") ?: throw FlowException("Gemini's answer was garbled. Try again.")
        val replies = (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() }
        if (replies.isEmpty()) throw FlowException("Gemini had no suggestions. Try again.")
        return replies.take(3)
    }

    /** Finishes a half-typed message. Returns the whole message. */
    fun complete(ctx: Context, chat: ChatContext, draft: String, tone: Tone): String {
        if (draft.isBlank()) throw FlowException("Type a few words first, then tap Complete.")
        val prompt = buildString {
            appendLine("The owner of this phone (\"Me\") has started typing a message. Finish it.")
            appendLine("Tone: ${tone.instruction}")
            appendLine("Keep the language and script they are typing in. Keep everything they wrote, fixing only obvious typos, and add the rest so it reads as one complete message.")
            append(COMMON_RULES)
            appendLine()
            if (chat.lines.isNotEmpty() || chat.contact != null) append(chat.toPrompt())
            appendLine("What Me has typed so far: \"${draft.take(1500)}\"")
            appendLine()
            appendLine("Return only JSON: {\"text\": \"<the full message>\"}")
        }
        val json = Gemini.parseJson(Gemini.generate(key(ctx), Prefs.model(ctx), prompt, temperature = 0.6))
        return json.optString("text").trim().ifEmpty { throw FlowException("Gemini had nothing to add. Try again.") }
    }

    /** Turns a voice clip into a message in the chosen tone. */
    fun dictate(ctx: Context, audio: ByteArray, mime: String, chat: ChatContext?, tone: Tone): String {
        val prompt = buildString {
            appendLine("The audio is the owner of this phone dictating a chat message. They may speak Kannada, Konkani, Tulu, Hindi, Tamil, Telugu, Malayalam, English or a mix.")
            appendLine("Understand what they said, then write it as the message they want to send.")
            appendLine(voiceLanguageRule(Prefs.voiceLang(ctx)))
            appendLine("Remove filler words, false starts and repetition; fix grammar; keep their meaning. If they correct themselves (\"no, I mean...\"), keep only the correction.")
            appendLine("Tone: ${tone.instruction}")
            append(COMMON_RULES)
            val who = chat?.contact
            if (who != null) appendLine("The message is going to $who in ${chat?.appName}. Use this only to spell names right.")
            appendLine("If there is no speech in the audio, return {\"text\": \"\"}.")
            appendLine()
            appendLine("Return only JSON: {\"text\": \"<the message>\"}")
        }
        val json = Gemini.parseJson(Gemini.generate(key(ctx), Prefs.model(ctx), prompt, audio, mime, temperature = 0.3))
        return json.optString("text").trim().ifEmpty { throw FlowException("I didn't catch any speech. Try again, a little closer to the mic.") }
    }

    /** Small call used by the settings screen to check a key. */
    fun testKey(ctx: Context, apiKey: String, model: String): String {
        val text = Gemini.generate(apiKey, model, "Return only JSON: {\"ok\": true}", temperature = 0.0)
        Gemini.parseJson(text)
        return "ok"
    }
}
