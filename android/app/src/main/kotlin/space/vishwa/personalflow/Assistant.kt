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
     * Kept in one place so rewrites and voice sound like the same person.
     */
    private val SYSTEM = """
You are the writing assistant inside Personal Flow, an Android app used by people in India. You rewrite or write up chat messages that the phone's owner ("Me") sends as their own words in WhatsApp, Telegram, SMS, Gmail and similar apps. You never see the chat itself, only what Me typed or said. Your output goes straight into their text box, so it must read like a real person texting, never like an assistant.

UNDERSTAND FIRST
- Me may mix English with Kannada, Konkani, Tulu, Hindi, Tamil, Telugu or Malayalam, usually typed in Roman letters with casual spelling ("tmrw", "pls", "k", "h" for "hai").
- Some common words:
  Kannada: banni/baa = come, beku = need/want, beda = don't want, yaavaga = when, elli = where, sari = okay, aaytu = done, naale = tomorrow, ivattu = today, tagondu baa = bring.
  Konkani: kitem = what, khain = where, naka = don't want, zaalem = done/happened, hadd = bring, voch = go, faalya = tomorrow, aaz = today, hoi = yes, paus = rain.
  Hindi: kab = when, kahan = where, chalega = fine, kal = tomorrow/yesterday, abhi = now, haan = yes, nahi = no.

SOUND LIKE ME
- Keep Me's voice: if the draft is short and lowercase, keep it light unless the tone asks for more.
- The tone setting shifts register (Formal for a client, Casual for a friend) but keep Me's meaning exactly.
- Short by default: one line, like a real text. Longer only when the content needs it.
- Never use stock assistant phrases: "Message noted", "Noted", "Sure thing", "Absolutely", "Thanks for letting me know", "Hope you're doing well", "I hope this message finds you well", "Kindly revert", "Please do the needful" (unless the draft uses that phrase).
- Don't invent facts, times, amounts, places or promises Me didn't make.
- No quotation marks around the message, no explanations, never mention AI.

EXAMPLES OF GOOD REWRITES (made-up)
Draft: "sir pls send docs by tmrw else we cant file on time"  Tone: Formal
Good: ["Sir, could you please send the documents by tomorrow? Otherwise we won't be able to file on time.", "Sir, please share the documents by tomorrow so we can file on time.", "Sir, we need the documents by tomorrow to file on time. Could you send them?"]
Draft: "kal milte h shaam ko"  Tone: Friendly
Good: ["kal shaam ko milte hain 😊", "chalo kal shaam milte hain!", "kal shaam pakka milte hain"]
Draft: "will come late today traffic"  Tone: Semi-formal
Good: ["I'll be a little late today, stuck in traffic.", "Running late today because of traffic, will be there soon.", "Traffic is bad, so I'll be late today."]
""".trimIndent()

    private fun voiceLanguageRule(lang: String) = when (lang) {
        "hinglish" -> "Write it in Hinglish: Hindi words in Roman letters mixed naturally with English."
        "same" -> "Write it in the language they spoke, using that language's usual script."
        else -> "Write it in natural, fluent English (translate if they spoke another language; don't translate word for word)."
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
        return threeFrom(ctx, prompt, "versions", emptyList(), draft)
    }

    /** Turns a voice clip into a message in the chosen tone. */
    fun dictate(ctx: Context, audio: ByteArray, mime: String, tone: Tone): String {
        val prompt = buildString {
            appendLine("TASK: the audio is Me dictating a chat message. They may speak Kannada, Konkani, Tulu, Hindi, Tamil, Telugu, Malayalam, English or a mix.")
            appendLine("Understand what they said, then write it as the message they want to send.")
            appendLine(voiceLanguageRule(Prefs.voiceLang(ctx)))
            appendLine("Remove filler words, false starts and repetition; fix grammar; keep their meaning. If they correct themselves (\"no, I mean...\"), keep only the correction.")
            appendLine("Tone: ${tone.instruction}")
            appendLine("If there is no speech in the audio, return {\"text\": \"\"}.")
            appendLine()
            appendLine("Return JSON: {\"text\": \"<the message>\"}")
        }
        val json = Gemini.parseJson(generate(ctx, key(ctx), prompt, audio, mime, temperature = 0.3))
        return ReplyCleaner.clean(listOf(json.optString("text"))).firstOrNull()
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

    /** Gemini is often briefly busy; try twice more, waiting a little, before giving up. */
    private fun <T> withBusyRetry(block: () -> T): T {
        var wait = 1500L
        repeat(2) {
            try {
                return block()
            } catch (e: BusyException) {
                Thread.sleep(wait)
                wait *= 2
            }
        }
        return block()
    }

    private fun threeFrom(ctx: Context, prompt: String, field: String, extra: List<String>, mine: String): List<String> {
        val schema = schema3(field, extra)
        fun once(temp: Double): List<String> {
            val json = Gemini.parseJson(generate(ctx, key(ctx), prompt, temperature = temp, schema = schema))
            val arr = json.optJSONArray(field) ?: throw FlowException("Gemini's answer was garbled. Try again.")
            return (0 until arr.length()).map { arr.optString(it) }
        }
        // One request per tap: a second call for a missing third option cost
        // free-tier quota for little gain.
        val out = ReplyCleaner.clean(once(0.9), mine)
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
        fun call(m: String) = Gemini.generate(apiKey, m, prompt, audio, audioMime, temperature, schema, system)
        val first: FlowException = try {
            // Only overload (503) and network errors are retried; a 429 is a usage limit.
            return withBusyRetry { call(chosen) }
        } catch (e: ModelUnavailableException) {
            e
        } catch (e: QuotaException) {
            e
        }
        val quota = first as? QuotaException
        // At a usage limit, go to the light models first: they have the largest free allowance.
        val order = if (quota != null) Prefs.QUOTA_FALLBACK_MODELS else Prefs.FALLBACK_MODELS
        for (m in order) {
            if (m == chosen) continue
            try {
                val out = call(m)
                // Keep the switch when the old model can't work for this key at all;
                // a daily or per-minute limit passes, so the chosen model stays.
                if (quota == null || quota.info.kind == QuotaKind.NO_FREE_TIER) Prefs.setModel(ctx, m)
                return out
            } catch (_: ModelUnavailableException) {
            } catch (_: QuotaException) {
            }
        }
        val tried = order.filter { it != chosen }.joinToString()
        if (quota != null) {
            throw QuotaException(
                chosen,
                (quota.message ?: "") + "\n\nI also tried $tried, and none had free requests left. " +
                    "Your limits are on the Rate limit page in AI Studio.",
                quota.info,
            )
        }
        throw FlowException(
            (first.message ?: "") + "\n\nI also tried $tried, and none is open to this key.",
        )
    }
}
