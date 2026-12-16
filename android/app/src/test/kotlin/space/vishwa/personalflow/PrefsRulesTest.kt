package space.vishwa.personalflow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsRulesTest {
    @Test
    fun packageNamesNeedADot() {
        assertTrue(Prefs.isPackageName("com.reddit.frontpage"))
        assertTrue(Prefs.isPackageName("com.anthropic.claude"))
        assertFalse(Prefs.isPackageName("reddit"))
        assertFalse(Prefs.isPackageName("com..x"))
    }

    @Test
    fun paymentAndPasswordAppsAreSkipped() {
        assertTrue(Prefs.isSensitiveApp("com.phonepe.app"))
        assertTrue(Prefs.isSensitiveApp("com.example.mybank"))
        assertTrue(Prefs.isSensitiveApp("com.x8bit.bitwarden"))
        assertFalse(Prefs.isSensitiveApp("com.discord"))
        assertFalse(Prefs.isSensitiveApp("com.reddit.frontpage"))
        assertFalse(Prefs.isSensitiveApp("com.anthropic.claude"))
    }
}
