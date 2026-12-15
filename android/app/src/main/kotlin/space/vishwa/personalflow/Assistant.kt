package space.vishwa.personalflow

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Builds the prompts and turns Gemini's answers into text to insert. */
object Assistant {

    private fun key(ctx: Context): String =
        Prefs.apiKey(ctx) ?: throw FlowException("Add your Gemini API key in Personal Flow to get suggestions.")

    // ------------------------------------------------------------------ prompts

    /**
     * Shared system prompt. The examples are made up; no real chat belongs here.
     * Kept in one place so replies, rewrites and voice all sound like the same person.
     */
    private val SYSTEM = """
You are the writing assistant inside Personal Flow, an Android app used by people in India. You write chat messages that the phone's owner ("Me") sends as their own words in WhatsApp, Telegram, SMS, Gmail and similar apps. Your output goes straight into their text box, so it must read like a real person texting, never like an assistant.

UNDERSTAND FIRST
- Chats mix English with Kannada, Konkani, Tulu, Hindi, Tamil, Telugu or Malayalam, usually typed in Roman letters with casual spelling ("tmrw", "pls", "k", "h" for "hai").
- Work out what each recent message means before writing. Some common words:
  Kannada: banni/baa = come, beku = need/want, beda = don't want, yaavaga = when, elli = where, sari = okay, aaytu = done, naale = tomorrow, ivattu = today, tagondu baa = bring.
  Konkani: kitem = what, khain = where, naka = don't want, zaalem = done/happened, hadd = bring, voch = go, faalya = tomorrow, aaz = today, hoi = yes, paus = rain.
  Hindi: kab = when, kahan = where, chalega = fine, kal = tomorrow/yesterday, abhi = now, haan = yes, nahi = no.
- "X (replying to Y's message ...)" means X answered that earlier message; read the two together.
- Later messages from Me may already answer something. Never answer it again or repeat what Me already said.

SOUND LIKE ME
- Copy Me's own messages in this chat: length, capital letters or not, punctuation, emoji, slang, and how they mix languages. If Me texts "ok will do", don't write "Okay, I will do that."
- The tone setting shifts register (Formal for a client, Casual for a friend) but keep Me's voice inside it.
- Short by default: one line, like a real text. Longer only when the content needs it.
- Never use stock assistant phrases: "Message noted", "Noted", "Sure thing", "Absolutely", "See you soon!", "Thanks for letting me know", "Hope you're doing well", "I hope this message finds you well", "Kindly revert", "Please do the needful" (unless Me uses that phrase in this chat).
- Don't invent facts, times, amounts, places or promises Me didn't make. If a detail is needed and unknown, ask or stay general.
- No quotation marks around the message, no explanations, never mention AI.

EXAMPLES OF GOOD REPLIES (made-up chats)

Chat:
Them: bhai kal cricket khelne aa raha hai?
Me: kitne baje
Them: 7 baje ground pe
Tone: Casual
Good: ["haan aa raha hu 👍", "7 thoda early hai yaar, 7:30 chalega?", "kal nahi ho payega bhai, next time pakka"]
Bad: ["Thank you for the invitation! I will be there at 7.", "Noted, see you tomorrow!", "Sounds great, I'm in!"]  (stiff, wrong language, and the last two say the same thing)

Chat:
Them: Sir documents yaavaga kodtira?
Them: Audit ge beku
Me: Will check and tell
Tone: Semi-formal
Good: ["Will send them by tomorrow evening", "Which documents do you need first? I'll send those today", "Naale sanje olage kodtini sir"]
(Me writes English, Them writes Roman Kannada, so one reply is in Roman Kannada.)

Chat:
Me: leaving office now
Them (replying to Me's message "leaving office now"): umbrella hadd, paus yeta
Me has swiped to reply to: "umbrella hadd, paus yeta"
Tone: Casual
Good: ["ok will take it", "already have one in the car", "hoi 👍"]
(Them asks Me to bring an umbrella because it's raining. Answer that, in Me's short style.)

EXAMPLES OF GOOD REWRITES (made-up)
Draft: "sir pls send docs by tmrw else we cant file on time"  Tone: Formal
Good: ["Sir, could you please send the documents by tomorrow? Otherwise we won't be able to file on time.", "Sir, please share the documents by tomorrow so we can file on time.", "Sir, we need the documents by tomorrow to file on time. Could you send them?"]
Draft: "kal milte h shaam ko"  Tone: Friendly
Good: ["kal shaam ko milte hain 😊", "chalo kal shaam milte hain!", "kal shaam pakka milte hain"]
""".trimIndent()

    private fun replyLanguageRule(lang: String) = when (lang) {
        "english" -> "Language: write all 3 replies in English, even if the chat is in Kannada, Konkani, Hindi or a mix. Understand the chat in its own language, then answer in simple, natural English."
        "hinglish" -> "Language: write everything in Hinglish (Hindi words in Roman letters mixed with English, the way people text in India)."
        else -> "Language: use the language Me uses with this person, mixed the same way. " +
            "If Them writes in another language or script than Me (for example Roman Kannada or Konkani while Me writes English), " +
            "make one of the 3 replies in Them's language and script, in Roman letters if Them uses Roman letters. " +
            "If no message from Me is visible, use Them's language and script for all 3."
    }

    private fun voiceLanguageRule(lang: String) = when (lang) {
        "hinglish" -> "Write it in Hinglish: Hindi words in Roman letters mixed naturally with English."
        "same" -> "Write it in the language they spoke, using that language's usual script."
        else -> "Write it in natural, fluent English (translate if they spoke another language; don't translate word for word)."
    }

    private fun styleBlock(chat: ChatContext?): String {
        val mine = chat?.myLines.orEmpty().takeLast(10)
        if (mine.isEmpty()) return "Me's own messages: none visible, so write short, natural texts.\n"
        return buildString {
            appendLine("Me's own messages in this chat (copy this style):")
            for (m in mine) appendLine("- ${m.take(200)}")
        }
    }

    private fun schema3(field: String, extra: List<String>): JSONObject {
        val props = JSONObject()
        for (e in extra) props.put(e, JSONObject().put("type", "STRING"))
        props.put(
            field,
            JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING"))
                .put("minItems", 3).put("maxItems", 3),
        )
        val order = JSONArray().apply { extra.forEach { put(it) }; put(field) }
        return JSONObject().put("type", "OBJECT").put("properties", props)
            .put("required", order).put("propertyOrdering", order)
    }

    // ------------------------------------------------------------------ actions

    /** Three replies for the chat on screen, each with a different intent. */
    fun suggestReplies(ctx: Context, chat: ChatContext, draft: String, tone: Tone): List<String> {
        if (chat.lines.isEmpty() && chat.replyingTo == null && draft.isBlank()) {
            throw FlowException("I couldn't read this chat. Type a few words and tap Rewrite, or use voice.")
        }
        val prompt = buildString {
            appendLine("TASK: suggest 3 replies Me could send next.")
            appendLine("What to answer: if Me has swiped to reply to a message, answer that one. Otherwise answer what is still open from Them: their latest question, request or news that Me hasn't answered in a later message.")
            appendLine("The 3 replies must differ in intent, not just wording: for example agree, ask a follow-up or suggest a change, and decline or defer. Pick the 3 intents that make sense here.")
            appendLine("Tone: ${tone.instruction}")
            appendLine(replyLanguageRule(Prefs.replyLang(ctx)))
            append(styleBlock(chat))
            appendLine()
            append(chat.toPrompt())
            if (draft.isNotBlank()) {
                appendLine()
                appendLine("Me has already started typing this, so each reply should build on it: \"${draft.take(600)}\"")
            }
            appendLine()
            appendLine("Return JSON: {\"meaning\": \"<in English, what the message being answered means>\", \"answering\": \"<what Me is answering>\", \"replies\": [3 replies]}")
        }
        return threeFrom(ctx, prompt, "replies", listOf("meaning", "answering"), chat.myLines)
    }

    /**
     * Rephrases what Me typed: 3 versions in the chosen tone, same meaning and language.
     * Uses only the typed text, never the chat on screen.
     */
    fun rewrite(ctx: Context, draft: String, tone: Tone): List<String> {
        if (draft.isBlank()) throw FlowException("Type your message in the box first, then tap Rewrite.")
        val prompt = buildString {
            appendLine("TASK: rewrite what Me typed, 3 ways, ready to send.")
            appendLine("- Keep Me's meaning exactly: same facts, same request, same answer. Don't add new information, offers or questions.")
            appendLine("- Keep the language and script Me typed in (Roman Hinglish stays Roman Hinglish, English stays English).")
            appendLine("- Fix spelling, grammar and short forms where the tone needs it. If the draft stops mid-sentence, finish it in the obvious way.")
            appendLine("- The 3 versions should differ noticeably: for example closest to the draft, a bit clearer, and shorter.")
            appendLine("- You can't see the chat, so don't guess who it's for or answer anything beyond the draft.")
            appendLine("Tone: ${tone.instruction}")
            appendLine()
            appendLine("Me's draft: \"${draft.take(1500)}\"")
            appendLine()
            appendLine("Return JSON: {\"versions\": [3 versions]}")
        }
        return threeFrom(ctx, prompt, "versions", emptyList(), emptyList())
    }

    /** Turns a voice clip into a message in the chosen tone. */
    fun dictate(ctx: Context, audio: ByteArray, mime: String, chat: ChatContext?, tone: Tone): String {
        val prompt = buildString {
            appendLine("TASK: the audio is Me dictating a chat message. They may speak Kannada, Konkani, Tulu, Hindi, Tamil, Telugu, Malayalam, English or a mix.")
            appendLine("Understand what they said, then write it as the message they want to send.")
            appendLine(voiceLanguageRule(Prefs.voiceLang(ctx)))
            appendLine("Remove filler words, false starts and repetition; fix grammar; keep their meaning. If they correct themselves (\"no, I mean...\"), keep only the correction.")
            appendLine("Tone: ${tone.instruction}")
            append(styleBlock(chat))
            val who = chat?.contact
            if (who != null) appendLine("The message is going to $who in ${chat?.appName}. Use this only to spell names right.")
            appendLine("If there is no speech in the audio, return {\"text\": \"\"}.")
            appendLine()
            appendLine("Return JSON: {\"text\": \"<the message>\"}")
        }
        val json = Gemini.parseJson(generate(ctx, key(ctx), prompt, audio, mime, temperature = 0.3))
        return ReplyCleaner.clean(listOf(json.optString("text")), chat?.myLines.orEmpty()).firstOrNull()
            ?: throw FlowException("I didn't catch any speech. Try again, a little closer to the mic.")
    }

    /** Checks the key; on success returns "ok", or "ok:<model>" if it had to switch models. */
    fun testKey(ctx: Context, apiKey: String): String {
        val before = Prefs.model(ctx)
        val text = generate(ctx, apiKey, "Return only JSON: {\"ok\": true}", temperature = 0.0, withSystem = false)
        Gemini.parseJson(text)
        val after = Prefs.model(ctx)
        return if (after == before) "ok" else "ok:$after"
    }

    // ------------------------------------------------------------------ plumbing

    private fun threeFrom(ctx: Context, prompt: String, field: String, extra: List<String>, mine: List<String>): List<String> {
        val schema = schema3(field, extra)
        fun once(temp: Double): List<String> {
            val json = Gemini.parseJson(generate(ctx, key(ctx), prompt, temperature = temp, schema = schema))
            val arr = json.optJSONArray(field) ?: throw FlowException("Gemini's answer was garbled. Try again.")
            return (0 until arr.length()).map { arr.optString(it) }
        }
        var out = ReplyCleaner.clean(once(0.9), mine)
        if (out.size < 3) {
            val more = runCatching { ReplyCleaner.clean(once(1.0), mine) }.getOrDefault(emptyList())
            out = ReplyCleaner.clean(out + more, mine)
        }
        if (out.isEmpty()) throw FlowException("Gemini had no suggestions. Try again.")
        return out.take(3)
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
        schema: JSONObject? = null,
        withSystem: Boolean = true,
    ): String {
        val system = if (withSystem) SYSTEM else null
        val chosen = Prefs.model(ctx)
        val first = try {
            return Gemini.generate(apiKey, chosen, prompt, audio, audioMime, temperature, schema, system)
        } catch (e: ModelUnavailableException) {
            e
        }
        for (m in Prefs.FALLBACK_MODELS) {
            if (m == chosen) continue
            try {
                val out = Gemini.generate(apiKey, m, prompt, audio, audioMime, temperature, schema, system)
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
