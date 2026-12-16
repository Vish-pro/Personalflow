package space.vishwa.personalflow

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A problem worth showing to the user as is. */
open class FlowException(message: String) : Exception(message)

/** The model name isn't served to this key (retired, renamed or never existed). */
class ModelUnavailableException(val model: String, message: String) : FlowException(message)

/** Gemini is overloaded or unreachable for now; worth a short retry. */
class BusyException(message: String) : FlowException(message)

/** A usage limit (HTTP 429). Retrying the same model only uses up more of it. */
class QuotaException(val model: String, message: String, val info: QuotaInfo) : FlowException(message)

/**
 * Minimal client for the Gemini REST API. Calls go straight from the phone to
 * Google with the user's own key; there is no Personal Flow server.
 */
object Gemini {
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"

    /** Sends one prompt (plus optional audio) and returns the model's text. Blocking. */
    fun generate(
        apiKey: String,
        model: String,
        prompt: String,
        audio: ByteArray? = null,
        audioMime: String? = null,
        temperature: Double = 0.8,
        schema: JSONObject? = null,
        system: String? = null,
        plain: Boolean = false,
    ): String {
        // Gemini 3 models work best at their default temperature with a little
        // thinking; older models take an explicit temperature.
        val gen3 = model.startsWith("gemini-3") || model.contains("latest")
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (audio != null && audioMime != null) {
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", audioMime)
                        .put("data", Base64.encodeToString(audio, Base64.NO_WRAP)),
                ),
            )
        }
        val config = JSONObject().put("responseMimeType", "application/json")
        if (!gen3 || plain) config.put("temperature", temperature)
        if (gen3 && !plain && model.startsWith("gemini-3")) {
            config.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
        }
        if (schema != null && !plain) config.put("responseSchema", schema)
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", config)
        if (system != null) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }

        val conn = (URL(BASE + model + ":generateContent").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 400 && !plain && !text.contains("API key", ignoreCase = true)) {
                // A model that rejects the schema or thinking setting still works without them.
                return generate(apiKey, model, prompt, audio, audioMime, temperature, schema, system, plain = true)
            }
            if (code !in 200..299) {
                val msg = errorMessage(code, text, model)
                if (code == 404) throw ModelUnavailableException(model, msg)
                if (code == 429) throw QuotaException(model, msg, quotaInfo(text))
                if (code >= 500) throw BusyException(msg)
                throw FlowException(msg)
            }
            return extractText(text)
        } catch (e: FlowException) {
            throw e
        } catch (e: IOException) {
            throw BusyException("Couldn't reach Gemini. Check your internet connection and try again.")
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Turns an HTTP error into a message for the user. Google's own error text is
     * always appended, so a problem we didn't foresee is still readable on the phone.
     */
    /** Reads Google's QuotaFailure and RetryInfo details out of a 429 body. */
    internal fun quotaInfo(body: String): QuotaInfo {
        var message = ""
        val ids = mutableListOf<String>()
        val values = mutableListOf<String>()
        var retry = ""
        try {
            val err = JSONObject(body).optJSONObject("error")
            message = err?.optString("message").orEmpty()
            val details = err?.optJSONArray("details")
            if (details != null) {
                for (i in 0 until details.length()) {
                    val d = details.optJSONObject(i) ?: continue
                    val type = d.optString("@type")
                    if (type.endsWith("RetryInfo")) retry = d.optString("retryDelay")
                    val violations = d.optJSONArray("violations") ?: continue
                    for (j in 0 until violations.length()) {
                        val v = violations.optJSONObject(j) ?: continue
                        ids += v.optString("quotaId")
                        ids += v.optString("quotaMetric")
                        if (v.has("quotaValue")) values += v.optString("quotaValue")
                    }
                }
            }
        } catch (_: Exception) {
        }
        return QuotaRules.classify(message, ids, values, retry)
    }

    internal fun errorMessage(code: Int, body: String, model: String): String {
        var detail = ""
        var reason = ""
        try {
            val err = JSONObject(body).optJSONObject("error")
            detail = err?.optString("message").orEmpty()
            val details = err?.optJSONArray("details")
            if (details != null) {
                for (i in 0 until details.length()) {
                    val r = details.optJSONObject(i)?.optString("reason").orEmpty()
                    if (r.isNotEmpty()) { reason = r; break }
                }
            }
        } catch (_: Exception) {
        }
        val shown = if (code == 429) QuotaRules.shortGoogleText(detail) else detail.trim().take(240)
        val google = shown.let { if (it.isEmpty()) "" else "\n\nGoogle says: $it" }
        val lower = detail.lowercase()
        val summary = when {
            reason == "API_KEY_INVALID" || lower.contains("api key not valid") || lower.contains("api key expired") ->
                "Google says this API key isn't valid. Copy it again from AI Studio, with no spaces."
            lower.contains("leaked") ->
                "Google has blocked this API key as leaked. Make a new key in AI Studio."
            code == 403 && (lower.contains("has not been used") || lower.contains("is disabled") || reason == "SERVICE_DISABLED") ->
                "The Gemini API isn't switched on for this key's Google Cloud project. A key made in AI Studio has it switched on."
            code == 403 || code == 401 ->
                "Google refused this API key."
            code == 404 ->
                "The model \"$model\" isn't available to your key."
            code == 429 ->
                QuotaRules.summary(quotaInfo(body), model)
            code == 400 && lower.contains("location") ->
                "Gemini isn't offered in your region for this key."
            code >= 500 ->
                "Gemini is busy right now. Try again in a moment."
            else -> "Gemini returned an error ($code)."
        }
        return summary + google
    }

    private fun extractText(body: String): String {
        val json = JSONObject(body)
        val candidates = json.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val reason = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            throw FlowException(
                if (reason.isNotEmpty()) "Gemini wouldn't answer this one." else "Gemini sent back nothing. Try again.",
            )
        }
        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
            ?: throw FlowException("Gemini sent back nothing. Try again.")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString()
    }

    /** Parses the model's JSON answer, tolerating a ```json fence around it. */
    fun parseJson(text: String): JSONObject {
        val cleaned = text.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            JSONObject(cleaned)
        } catch (e: Exception) {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                try {
                    return JSONObject(cleaned.substring(start, end + 1))
                } catch (_: Exception) {
                }
            }
            throw FlowException("Gemini's answer was garbled. Try again.")
        }
    }
}
