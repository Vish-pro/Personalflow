package space.vishwa.personalflow

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A tone the user can pick for replies and dictation. */
data class Tone(val id: String, val label: String, val instruction: String)

object Tones {
    val all = listOf(
        Tone("formal", "Formal", "Formal: polite, complete sentences, no slang and no emoji. Right for a client, a senior or an official."),
        Tone("semi_formal", "Semi-formal", "Semi-formal: friendly but professional, clear and warm, light on slang, no emoji unless the draft already uses them."),
        Tone("casual", "Casual", "Casual: relaxed, like texting a friend. Contractions are fine; an emoji only if the chat already uses them."),
        Tone("friendly", "Friendly", "Warm and friendly: upbeat and kind, shows interest in the other person."),
        Tone("short", "Short", "Short: as few words as possible, one line, still polite."),
    )

    fun byId(id: String?): Tone = all.firstOrNull { it.id == id } ?: all[1]
}

/**
 * Settings shared by the Flutter screens (through MainActivity) and the
 * accessibility service. Everything stays on the phone.
 */
object Prefs {
    private const val FILE = "personalflow_settings"
    private const val SECRET_FILE = "personalflow_secret"
    private const val KEYSTORE_ALIAS = "personalflow_api_key"

    const val CONSENT = "consent"
    const val ENABLED = "enabled"
    const val TONE = "tone"
    const val VOICE_LANG = "voiceLang"
    const val MODEL = "model"
    const val APPS = "apps"
    const val ALL_APPS = "allApps"
    const val HIDDEN = "hidden"

    const val QUALITY = "quality"
    private const val BUBBLE_X = "bubbleX"
    private const val BUBBLE_Y = "bubbleY"

    /** Quality presets. Balanced is the default. */
    val QUALITY_MODELS = mapOf(
        "fast" to "gemini-3.5-flash-lite",
        "balanced" to "gemini-3.8-flash",
        "best" to "gemini-3.1-pro-preview",
    )
    const val DEFAULT_MODEL = "gemini-3.8-flash"

    /**
     * Tried in order when the chosen model is refused with a 404 (retired for
     * new keys, or not yet open to this key). Strongest first.
     */
    val FALLBACK_MODELS = listOf(
        "gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.5-flash",
        "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-lite-latest",
    )

    /**
     * Tried in order when the chosen model is at a usage limit (HTTP 429).
     * Lightest first, because those get the most free requests.
     */
    val QUOTA_FALLBACK_MODELS = listOf(
        "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-lite-latest", "gemini-3.5-flash",
    )

    /** Model names that earlier versions saved automatically; they now follow the quality preset. */
    private val OLD_DEFAULTS = setOf(
        "gemini-2.5-flash-lite", "gemini-2.0-flash-lite", "gemini-1.5-flash",
        "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-lite-latest",
    )

    val DEFAULT_APPS = listOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.google.android.gm",
        "com.instagram.android",
        "com.linkedin.android",
        "com.Slack",
    )

    /** Apps where the bubble never shows: payments, banking, passwords and system screens. */
    private val NEVER_EXACT = setOf(
        "com.android.systemui", "com.google.android.apps.nbu.paisa.user", "com.phonepe.app",
        "net.one97.paytm", "in.org.npci.upiapp", "in.amazon.mShop.android.shopping.upi",
        "com.sbi.lotusintouch", "com.sbi.SBIFreedomPlus", "com.csam.icici.bank.imobile",
        "com.snapwork.hdfc", "com.axis.mobile", "com.msf.kbank.mobile",
        "com.x8bit.bitwarden", "com.agilebits.onepassword", "com.lastpass.lpandroid",
        "com.google.android.apps.authenticator2", "com.azure.authenticator",
    )
    private val NEVER_WORDS = listOf("bank", "upi", "wallet", "password", "authenticator", "keepass", "vault")

    /** A real Android package name has at least one dot, like com.reddit.frontpage. */
    fun isPackageName(s: String): Boolean =
        s.length in 3..150 && s.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))

    fun isSensitiveApp(pkg: String): Boolean {
        val p = pkg.lowercase()
        return pkg in NEVER_EXACT || NEVER_WORDS.any { p.contains(it) }
    }

    fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun consent(ctx: Context) = prefs(ctx).getBoolean(CONSENT, false)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean(ENABLED, true)
    fun tone(ctx: Context): Tone = Tones.byId(prefs(ctx).getString(TONE, null))
    fun voiceLang(ctx: Context) = prefs(ctx).getString(VOICE_LANG, "english") ?: "english"

    fun model(ctx: Context): String {
        val preset = QUALITY_MODELS[quality(ctx)] ?: DEFAULT_MODEL
        val m = prefs(ctx).getString(MODEL, null)?.trim().orEmpty().removePrefix("models/")
        if (m.isEmpty() || (m in OLD_DEFAULTS && quality(ctx) == "balanced")) return preset
        return if (m.matches(Regex("[A-Za-z0-9._-]{3,80}"))) m else preset
    }

    fun quality(ctx: Context): String =
        prefs(ctx).getString(QUALITY, "balanced").takeIf { it in QUALITY_MODELS } ?: "balanced"

    /** The custom model name, if the user typed one (empty when following the preset). */
    fun customModel(ctx: Context): String = prefs(ctx).getString(MODEL, null)?.trim().orEmpty()

    fun setModel(ctx: Context, model: String) {
        prefs(ctx).edit().putString(MODEL, model).apply()
    }

    fun apps(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(APPS, null) ?: return DEFAULT_APPS
        return raw.split(',').map { it.trim() }.filter { isPackageName(it) }
    }

    /** True (the default): show in every app except hidden and sensitive ones. False: only in [apps]. */
    fun allApps(ctx: Context) = prefs(ctx).getBoolean(ALL_APPS, true)

    fun hidden(ctx: Context): List<String> =
        prefs(ctx).getString(HIDDEN, null)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    fun setTone(ctx: Context, tone: Tone) = prefs(ctx).edit().putString(TONE, tone.id).apply()

    fun setQuality(ctx: Context, q: String) {
        if (q in QUALITY_MODELS) prefs(ctx).edit().putString(QUALITY, q).putString(MODEL, "").apply()
    }

    /** Where the user dragged the bubble, or null to place it next to the text box. */
    fun bubblePos(ctx: Context): Pair<Int, Int>? {
        val sp = prefs(ctx)
        if (!sp.contains(BUBBLE_X) || !sp.contains(BUBBLE_Y)) return null
        return sp.getInt(BUBBLE_X, 0) to sp.getInt(BUBBLE_Y, 0)
    }
    fun setBubblePos(ctx: Context, pos: Pair<Int, Int>?) {
        val e = prefs(ctx).edit()
        if (pos == null) e.remove(BUBBLE_X).remove(BUBBLE_Y) else e.putInt(BUBBLE_X, pos.first).putInt(BUBBLE_Y, pos.second)
        e.apply()
    }

    /** "Hide here" in the bubble. */
    fun removeApp(ctx: Context, pkg: String) {
        if (allApps(ctx)) {
            prefs(ctx).edit().putString(HIDDEN, (hidden(ctx) + pkg).distinct().joinToString(",")).apply()
            return
        }
        prefs(ctx).edit().putString(APPS, apps(ctx).filter { it != pkg }.joinToString(",")).apply()
    }

    /** True when the bubble may appear in [pkg]. Our own app is always allowed, for the try-it screen. */
    fun isAllowed(ctx: Context, pkg: String?): Boolean {
        if (pkg == null) return false
        if (pkg == ctx.packageName) return true
        if (isSensitiveApp(pkg)) return false
        return if (allApps(ctx)) pkg !in hidden(ctx) else apps(ctx).contains(pkg)
    }

    fun toMap(ctx: Context): Map<String, Any> = mapOf(
        CONSENT to consent(ctx),
        ENABLED to enabled(ctx),
        TONE to tone(ctx).id,
        VOICE_LANG to voiceLang(ctx),
        MODEL to model(ctx),
        QUALITY to quality(ctx),
        "customModel" to customModel(ctx),
        APPS to apps(ctx),
        ALL_APPS to allApps(ctx),
        HIDDEN to hidden(ctx),
        "hasKey" to (apiKey(ctx) != null),
        "bubbleMoved" to (bubblePos(ctx) != null),
    )

    fun update(ctx: Context, values: Map<*, *>) {
        val e = prefs(ctx).edit()
        for ((k, v) in values) {
            when (k) {
                CONSENT, ENABLED -> if (v is Boolean) e.putBoolean(k as String, v)
                TONE -> if (v is String) e.putString(TONE, Tones.byId(v).id)
                VOICE_LANG -> if (v in listOf("english", "hinglish", "same")) e.putString(VOICE_LANG, v as String)
                MODEL -> if (v is String) e.putString(MODEL, v.trim())
                QUALITY -> if (v is String && v in QUALITY_MODELS) {
                    e.putString(QUALITY, v)
                    e.putString(MODEL, "") // a preset replaces any custom or fallback model
                }
                ALL_APPS -> if (v is Boolean) e.putBoolean(ALL_APPS, v)
                HIDDEN -> if (v is List<*>) e.putString(
                    HIDDEN,
                    v.filterIsInstance<String>().map { it.trim() }
                        .filter { isPackageName(it) }.distinct().joinToString(","),
                )
                "resetBubble" -> if (v == true) e.remove(BUBBLE_X).remove(BUBBLE_Y)
                APPS -> if (v is List<*>) e.putString(
                    APPS,
                    v.filterIsInstance<String>()
                        .map { it.trim() }
                        .filter { isPackageName(it) }
                        .distinct()
                        .joinToString(","),
                )
            }
        }
        e.apply()
    }

    // ---- API key, encrypted with a key that never leaves the Android Keystore ----

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun setApiKey(ctx: Context, key: String?) {
        val sp = ctx.applicationContext.getSharedPreferences(SECRET_FILE, Context.MODE_PRIVATE)
        val clean = key?.trim().orEmpty()
        if (clean.isEmpty()) {
            sp.edit().remove("k").apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val payload = cipher.iv + cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
        sp.edit().putString("k", Base64.encodeToString(payload, Base64.NO_WRAP)).apply()
    }

    fun apiKey(ctx: Context): String? {
        val sp = ctx.applicationContext.getSharedPreferences(SECRET_FILE, Context.MODE_PRIVATE)
        val stored = sp.getString("k", null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, 12))
            String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
        } catch (e: Exception) {
            // Keystore key lost (e.g. backup restore); ask for the key again.
            null
        }
    }
}
