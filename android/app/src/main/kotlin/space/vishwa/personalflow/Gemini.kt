package space.vishwa.personalflow

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A problem worth showing to the user as is. */
class FlowException(message: String) : Exception(message)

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
    ): String {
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
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("temperature", temperature),
            )

        val conn = (URL(BASE + model + ":generateContent").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw FlowException(errorMessage(code, text))
            return extractText(text)
        } catch (e: FlowException) {
            throw e
        } catch (e: IOException) {
            throw FlowException("Couldn't reach Gemini. Check your internet connection and try again.")
        } finally {
            conn.disconnect()
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val detail = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: Exception) {
            ""
        }
        return when {
            code == 400 && detail.contains("API key", ignoreCase = true) ->
                "Gemini didn't accept your API key. Check it in Personal Flow settings."
            code == 401 || code == 403 ->
                "Gemini didn't accept your API key. Check it in Personal Flow settings."
            code == 404 ->
                "Gemini doesn't know the model name in settings. Reset it to $DEFAULT."
            code == 429 ->
                "You've hit your Gemini usage limit for now. Try again in a minute."
            code >= 500 ->
                "Gemini is busy right now. Try again in a moment."
            else -> "Gemini returned an error ($code)."
        }
    }

    private const val DEFAULT = Prefs.DEFAULT_MODEL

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
