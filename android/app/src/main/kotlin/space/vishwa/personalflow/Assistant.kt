package space.vishwa.personalflow

import android.content.Context

/** Builds the prompts and turns Gemini's answers into text to insert. */
object Assistant {

    private fun key(ctx: Context): String =
        Prefs.apiKey(ctx) ?: throw FlowException("Add your Gemini API key in Personal Flow to get suggestions.")

    private fun replyLanguageRule(lang: String) = when (lang) {
        "english" -> "Language: write all 3 in English."
        "hinglish" -> "Language: write all 3 in Hinglish (Hindi words in Roman letters mixed with English, the way people text in India)."
        else -> "Language: use the language Me uses with this person, mixed the same way Me mixes it. " +
            "If Them writes in another language or script than Me (for example Kannada, Konkani, Tulu or Hindi typed in Roman letters while Me writes English), " +
            "write one of the 3 replies in Them's language and script, in Roman letters if Them uses Roman letters. " +
            "If no message from Me is visible, write all 3 in Them's language and script."
    }

    private fun voiceLanguageRule(lang: String) = when (lang) {
        "hinglish" -> "Write it in Hinglish: Hindi words in Roman letters mixed naturally with English."
        "same" -> "Write it in the language they spoke, using that language's usual script."
        else -> "Write it in natural, fluent English (translate if they spoke another language; don't translate word for word)."
    }

    private const val COMMON_RULES = """
Rules:
- Write as the phone's owner ("Me"), in first person, ready to send as a chat message.
- Don't invent facts, dates, amounts, prices or promises. If a detail is unknown, keep it general or ask.
- Never use stock assistant phrases such as "Message noted", "Noted", "Sure thing", "Absolutely", "See you soon!", "Thanks for letting me know", "Hope you're doing well" or "I hope this message finds you well", unless Me uses that phrase in this chat.
- No quotation marks around the message, no explanations, never mention being an AI.
"""

    private const val UNDERSTAND = """
How to read the chat:
- Messages may be in English, Kannada, Konkani, Tulu, Hindi or a mix, often typed in Roman letters with casual spelling. Work out what each recent message means before you write.
- "X (replying to Y's message ...)" means X wrote that as an answer to Y's earlier message, so read the two together.
- Later messages from Me may already answer something. Don't answer it again or repeat what Me already said.
"""

    private fun styleBlock(chat: ChatContext?): String {
        val mine = chat?.myLines.orEmpty().takeLast(8)
        if (mine.isEmpty()) return "Style: short and natural, the way people text, not like an email.\n"
        return buildString {
            appendLine("Style: sound exactly like Me. Copy Me's own messages below for length, capital letters, punctuation, emoji and slang. If Me writes short, plain texts, so do you.")
            for (m in mine) appendLine("- ${m.take(200)}")
        }
    }

    private val REPLY_SCHEMA = org.json.JSONObject(
        """{"type":"OBJECT","properties":{
            "meaning":{"type":"STRING"},
            "answering":{"type":"STRING"},
            "replies":{"type":"ARRAY","items":{"type":"STRING"},"minItems":3,"maxItems":3}},
          "required":["meaning","answering","replies"],
          "propertyOrdering":["meaning","answering","replies"]}""",
    )

    /** Three reply suggestions for the chat on screen. */
    fun suggestReplies(ctx: Context, chat: ChatContext, draft: String, tone: Tone): List<String> {
        if (chat.lines.isEmpty() && chat.replyingTo == null && draft.isBlank()) {
            throw FlowException("I couldn't read this chat. Type a few words and tap Complete, or use voice.")
        }
        val prompt = buildString {
            appendLine("You suggest chat replies for the owner of this phone (\"Me\"). Me will tap one and send it as it is.")
            append(UNDERSTAND)
            appendLine()
            appendLine("What to answer: if Me has swiped to reply to a message, answer that one. Otherwise answer what is still open from Them: their latest question, request or news that Me hasn't answered in a later message.")
            appendLine()
            append(styleBlock(chat))
            appendLine("Tone: ${tone.instruction} Within that tone, stay close to how Me writes.")
            appendLine(replyLanguageRule(Prefs.replyLang(ctx)))
            append(COMMON_RULES)
            appendLine("- Write exactly 3 replies that differ in what they say (for example a plain yes, a yes with a detail or question, a short alternative), not just in wording. Under 30 words each unless the question really needs more.")
            appendLine()
            append(chat.toPrompt())
            if (draft.isNotBlank()) {
                appendLine()
                appendLine("Me has already started typing this, so each reply should build on it: \"${draft.take(600)}\"")
            }
            appendLine()
            appendLine("Return only JSON: {\"meaning\": \"<in English, what the message being answered means>\", \"answering\": \"<what Me is answering>\", \"replies\": [\"...\", \"...\", \"...\"]}")
        }
        val mine = chat.myLines
        var replies = ReplyCleaner.clean(parseReplies(generate(ctx, key(ctx), prompt, temperature = 0.9, schema = REPLY_SCHEMA)), mine)
        if (replies.size < 3) {
            // One more try for a full set; keep whatever is new.
            val more = runCatching {
                ReplyCleaner.clean(parseReplies(generate(ctx, key(ctx), prompt, temperature = 1.0, schema = REPLY_SCHEMA)), mine)
            }.getOrDefault(emptyList())
            replies = ReplyCleaner.clean(replies + more, mine)
        }
        if (replies.isEmpty()) throw FlowException("Gemini had no suggestions. Try again.")
        return replies.take(3)
    }

    private fun parseReplies(text: String): List<String> {
        val json = Gemini.parseJson(text)
        val arr = json.optJSONArray("replies") ?: throw FlowException("Gemini's answer was garbled. Try again.")
        return (0 until arr.length()).map { arr.optString(it) }
    }

    /** Finishes a half-typed message. Returns the whole message. */
    fun complete(ctx: Context, chat: ChatContext, draft: String, tone: Tone): String {
        if (draft.isBlank()) throw FlowException("Type a few words first, then tap Complete.")
        val prompt = buildString {
            appendLine("The owner of this phone (\"Me\") has started typing a chat message. Finish it.")
            appendLine("Keep the language and script they are typing in. Keep everything they wrote, fixing only obvious typos, and add the rest so it reads as one complete message.")
            append(UNDERSTAND)
            append(styleBlock(chat))
            appendLine("Tone: ${tone.instruction} Within that tone, stay close to how Me writes.")
            append(COMMON_RULES)
            appendLine()
            if (chat.lines.isNotEmpty() || chat.contact != null || chat.replyingTo != null) append(chat.toPrompt())
            appendLine("What Me has typed so far: \"${draft.take(1500)}\"")
            appendLine()
            appendLine("Return only JSON: {\"text\": \"<the full message>\"}")
        }
        val json = Gemini.parseJson(generate(ctx, key(ctx), prompt, temperature = 0.6))
        return ReplyCleaner.clean(listOf(json.optString("text")), chat.myLines).firstOrNull()
            ?: throw FlowException("Gemini had nothing to add. Try again.")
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
        val json = Gemini.parseJson(generate(ctx, key(ctx), prompt, audio, mime, temperature = 0.3))
        return json.optString("text").trim().ifEmpty { throw FlowException("I didn't catch any speech. Try again, a little closer to the mic.") }
    }

    /** Small call used by the settings screen to check a key. */
    /** Checks the key; on success returns "ok", or "ok:<model>" if it had to switch models. */
    fun testKey(ctx: Context, apiKey: String): String {
        val before = Prefs.model(ctx)
        val text = generate(ctx, apiKey, "Return only JSON: {\"ok\": true}", temperature = 0.0)
        Gemini.parseJson(text)
        val after = Prefs.model(ctx)
        return if (after == before) "ok" else "ok:$after"
    }

    /**
     * Calls the model in settings. If Google answers 404 for it, tries the
     * fallback models in turn and saves the first one that works.
     */
    private fun generate(
        ctx: Context,
        apiKey: String,
        prompt: String,
        audio: ByteArray? = null,
        audioMime: String? = null,
        temperature: Double = 0.8,
        schema: org.json.JSONObject? = null,
    ): String {
        val chosen = Prefs.model(ctx)
        val first = try {
            return Gemini.generate(apiKey, chosen, prompt, audio, audioMime, temperature, schema)
        } catch (e: ModelUnavailableException) {
            e
        }
        for (m in Prefs.FALLBACK_MODELS) {
            if (m == chosen) continue
            try {
                val out = Gemini.generate(apiKey, m, prompt, audio, audioMime, temperature, schema)
                Prefs.setModel(ctx, m)
                return out
            } catch (_: ModelUnavailableException) {
            }
        }
        throw FlowException(
            (first.message ?: "") + "\n\nI also tried ${Prefs.FALLBACK_MODELS.joinToString()}, and none is open to this key.",
        )
    }
}
