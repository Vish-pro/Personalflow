package space.vishwa.personalflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Made-up error bodies shaped like Google's 429 answers.
class QuotaRulesTest {
    @Test
    fun limitZeroMeansNoFreeTier() {
        val info = QuotaRules.classify(
            "You exceeded your current quota.\n* Quota exceeded for metric: x_free_tier_requests, limit: 0, model: m",
            listOf("GenerateRequestsPerDayPerProjectPerModel-FreeTier"),
            listOf("0"),
            "20s",
        )
        assertEquals(QuotaKind.NO_FREE_TIER, info.kind)
    }

    @Test
    fun perDayAndPerMinuteAreToldApart() {
        assertEquals(
            QuotaKind.PER_DAY,
            QuotaRules.classify("quota", listOf("GenerateRequestsPerDayPerProjectPerModel-FreeTier"), listOf("20"), "").kind,
        )
        val minute = QuotaRules.classify("quota", listOf("GenerateRequestsPerMinutePerProjectPerModel-FreeTier"), listOf("10"), "37.2s")
        assertEquals(QuotaKind.PER_MINUTE, minute.kind)
        assertEquals(38, minute.retrySeconds)
    }

    @Test
    fun limitTenIsNotZero() {
        val info = QuotaRules.classify("Quota exceeded for metric: x, limit: 10, model: m. Please retry in 5s.", emptyList(), emptyList(), "")
        assertEquals(QuotaKind.UNKNOWN, info.kind)
        assertEquals(5, info.retrySeconds)
    }

    @Test
    fun googleTextKeepsTheLimitLine() {
        val text = QuotaRules.shortGoogleText(
            "You exceeded your current quota, please check your plan.\n* Quota exceeded for metric: a, limit: 0, model: m\nPlease retry in 20s.",
        )
        assertTrue(text.startsWith("Quota exceeded for metric: a"))
        assertTrue(text.contains("Please retry in 20s"))
    }
}
