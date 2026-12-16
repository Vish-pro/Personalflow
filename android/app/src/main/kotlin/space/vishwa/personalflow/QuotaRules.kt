package space.vishwa.personalflow

/** Which Gemini limit a 429 answer is about, read from Google's own error details. */
enum class QuotaKind { NO_FREE_TIER, PER_DAY, PER_MINUTE, UNKNOWN }

data class QuotaInfo(val kind: QuotaKind, val retrySeconds: Int?)

/** Pure rules, kept apart from the network code so they can be unit tested. */
object QuotaRules {
    private val LIMIT_ZERO = Regex("""limit:\s*0(?![\d.])""")
    private val RETRY_IN = Regex("""retry in\s*([\d.]+)\s*s""", RegexOption.IGNORE_CASE)
    private val SECONDS = Regex("""^\s*([\d.]+)\s*s\s*$""")

    /**
     * @param message Google's error.message
     * @param quotaIds every QuotaFailure violation's quotaId and quotaMetric
     * @param quotaValues every violation's quotaValue (the limit that was hit)
     * @param retryDelay RetryInfo.retryDelay, such as "37s", or ""
     */
    fun classify(message: String, quotaIds: List<String>, quotaValues: List<String>, retryDelay: String): QuotaInfo {
        val ids = quotaIds.joinToString(" ").lowercase()
        val msg = message.lowercase()
        val kind = when {
            quotaValues.any { it.trim() == "0" } || LIMIT_ZERO.containsMatchIn(msg) -> QuotaKind.NO_FREE_TIER
            "perday" in ids || "per_day" in ids || "per day" in msg || "perday" in msg -> QuotaKind.PER_DAY
            "perminute" in ids || "per_minute" in ids || "per minute" in msg || "perminute" in msg -> QuotaKind.PER_MINUTE
            else -> QuotaKind.UNKNOWN
        }
        val raw = SECONDS.find(retryDelay)?.groupValues?.get(1) ?: RETRY_IN.find(message)?.groupValues?.get(1)
        val secs = raw?.toDoubleOrNull()?.let { kotlin.math.ceil(it).toInt() }?.takeIf { it > 0 }
        return QuotaInfo(kind, secs)
    }

    fun summary(info: QuotaInfo, model: String): String = when (info.kind) {
        QuotaKind.NO_FREE_TIER ->
            "Your free Gemini key gets no requests for $model. Google only offers it on a paid plan."
        QuotaKind.PER_DAY ->
            "You've used today's free Gemini requests for $model. They reset tomorrow."
        QuotaKind.PER_MINUTE ->
            "Too many Gemini requests for $model in the last minute. Wait ${info.retrySeconds ?: 60} seconds and try again."
        QuotaKind.UNKNOWN ->
            "Gemini says you've reached a usage limit for $model." +
                (info.retrySeconds?.let { " Try again in $it seconds." } ?: "")
    }

    /** Google's quota text is long; keep the lines that name the limit. */
    fun shortGoogleText(message: String): String {
        val lines = message.lines().map { it.trim().removePrefix("*").trim() }
            .filter { it.startsWith("Quota exceeded", ignoreCase = true) || it.startsWith("Please retry", ignoreCase = true) }
        return (if (lines.isEmpty()) message.trim() else lines.joinToString(" ")).take(320)
    }
}
