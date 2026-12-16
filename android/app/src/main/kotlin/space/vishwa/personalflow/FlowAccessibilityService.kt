package space.vishwa.personalflow

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

/**
 * Watches for a focused text box in an allowed app and shows the bubble.
 * It never reads the chat: Rewrite uses only the text in the box, and Speak
 * uses only the voice clip. Text is typed only when the user taps a
 * suggestion, and nothing is ever sent for them.
 */
class FlowAccessibilityService : AccessibilityService(), Recorder.Listener {

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var overlay: Overlay

    /** Package and bounds of the text box the bubble belongs to. */
    private var targetPkg: String? = null
    private var fieldBounds = Rect()

    private var draft: String = ""
    private var lastAction: Action = Action.REWRITE
    private var requestId = 0

    enum class Action { REWRITE, VOICE }

    private val evaluate = Runnable { evaluateFocus() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlay = Overlay(this, panelCallbacks)
        Recorder.listener = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::overlay.isInitialized) return
        // Coalesce bursts of events; the actual check is cheap but needn't run per event.
        main.removeCallbacks(evaluate)
        main.postDelayed(evaluate, 120)
    }

    override fun onInterrupt() {
        if (::overlay.isInitialized) overlay.hideAll()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        if (Recorder.listener === this) Recorder.listener = null
        main.removeCallbacksAndMessages(null)
        if (::overlay.isInitialized) overlay.hideAll()
        worker.shutdownNow()
        super.onDestroy()
    }

    /** Shows the bubble next to the focused text box, or hides it. */
    private fun evaluateFocus() {
        if (!Prefs.consent(this) || !Prefs.enabled(this)) {
            overlay.hideAll()
            return
        }
        val field = findFocusedField()
        if (field == null) {
            if (!overlay.isPanelShowing) overlay.hideBubble()
            return
        }
        val pkg = field.packageName?.toString()
        if (!Prefs.isAllowed(this, pkg)) {
            if (!overlay.isRecording) overlay.hideAll()
            return
        }
        targetPkg = pkg
        field.getBoundsInScreen(fieldBounds)
        if (!overlay.isPanelShowing) overlay.showBubble(Rect(fieldBounds))
    }

    /**
     * The text box the user is typing in, in any app. Looks in the active
     * window first, then in the other app windows, because some apps
     * (Discord, Reddit, chat screens built with React Native or Compose)
     * keep the focused box in a window that isn't reported as active.
     * Only finds the box; it doesn't look at anything else on screen.
     */
    private fun findFocusedField(): AccessibilityNodeInfo? {
        val root = try { rootInActiveWindow } catch (e: Exception) { null }
        typingBox(root)?.let { return it }
        val all = try { windows } catch (e: Exception) { emptyList<AccessibilityWindowInfo>() }
        for (w in all) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val r = try { w.root } catch (e: Exception) { null } ?: continue
            typingBox(r)?.let { return it }
        }
        return null
    }

    private fun typingBox(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null || root.packageName?.toString() == packageName && root.window?.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return null
        val f = try { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (e: Exception) { null } ?: return null
        if (f.isPassword) return null
        val editable = f.isEditable || f.className?.toString()?.endsWith("EditText") == true
        return if (editable) f else null
    }

    private fun currentDraft(field: AccessibilityNodeInfo?): String {
        if (field == null) return ""
        if (field.isShowingHintText) return ""
        val t = field.text?.toString().orEmpty()
        // Some apps (WhatsApp included) report the grey "Message" placeholder as
        // the box's text when it is empty; treat that as no draft.
        return if (Draft.isPlaceholder(t, field.hintText?.toString())) "" else t
    }

    // ---------------------------------------------------------------- panel

    private val panelCallbacks = object : Overlay.Callbacks {
        override fun onBubbleTapped() = openPanel()
        override fun onToneChosen(tone: Tone) {
            Prefs.setTone(this@FlowAccessibilityService, tone)
            rerun()
        }
        override fun onQualityChosen(quality: String) {
            Prefs.setQuality(this@FlowAccessibilityService, quality)
            rerun()
        }
        override fun onRewrite() = run(Action.REWRITE)
        override fun onSpeak() = startVoice()
        override fun onStopSpeaking() = Recorder.stop(this@FlowAccessibilityService)
        override fun onCancelSpeaking() {
            Recorder.cancel(this@FlowAccessibilityService)
            overlay.showMessage("Voice typing cancelled.")
        }
        override fun onPick(text: String) = insert(text)
        override fun onClose() {
            requestId++
            if (overlay.isRecording) Recorder.cancel(this@FlowAccessibilityService)
            overlay.hidePanel()
            evaluateFocus()
        }
        override fun onHideInThisApp() {
            val pkg = targetPkg ?: return
            if (pkg == packageName) return
            Prefs.removeApp(this@FlowAccessibilityService, pkg)
            overlay.hideAll()
            toast("Personal Flow won't show in ${appName(pkg)}. Turn it back on in the app.")
        }
        override fun onOpenApp() {
            overlay.hideAll()
            startActivity(
                Intent(this@FlowAccessibilityService, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
    }

    private fun openPanel() {
        val field = findFocusedField()
        field?.getBoundsInScreen(fieldBounds)
        draft = currentDraft(field) // only the text box, never the chat
        overlay.showPanel(Rect(fieldBounds), Prefs.tone(this), Prefs.quality(this), canHideHere = targetPkg != packageName)
        if (Prefs.apiKey(this) == null) {
            overlay.showNeedsKey()
            return
        }
        lastAction = Action.REWRITE
        if (draft.isBlank()) overlay.showMessage("Type your message in the box, then tap Rewrite. Or tap Speak and say it.")
        else run(Action.REWRITE)
    }

    /** Runs Rewrite again after a tone or model change. */
    private fun rerun() {
        if (overlay.isPanelShowing && Prefs.apiKey(this) != null && lastAction == Action.REWRITE) run(Action.REWRITE)
    }

    private fun run(action: Action) {
        if (action != Action.REWRITE) return
        lastAction = action
        if (Prefs.apiKey(this) == null) {
            overlay.showNeedsKey()
            return
        }
        // The user may have typed more since the panel opened.
        val field = findFocusedField()?.takeIf { it.packageName?.toString() == targetPkg }
        if (field != null) draft = currentDraft(field)
        if (draft.isBlank()) {
            overlay.showMessage("Type your message in the box first, then tap Rewrite.")
            return
        }
        val text = draft
        val tone = Prefs.tone(this)
        val id = ++requestId
        overlay.showLoading("Rewriting your message…")
        worker.execute {
            val result = runCatching { Assistant.rewrite(this, text, tone) }
            main.post {
                if (id != requestId) return@post
                result.fold(
                    onSuccess = { overlay.showResults(it, "Tap a version to use it") },
                    onFailure = { overlay.showMessage(messageFor(it)) },
                )
            }
        }
    }

    // ---------------------------------------------------------------- voice

    private fun startVoice() {
        lastAction = Action.VOICE
        requestId++
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            overlay.showMessage("Allow the microphone in Personal Flow first (Setup, step 4).", showOpenApp = true)
            return
        }
        if (Prefs.apiKey(this) == null) {
            overlay.showNeedsKey()
            return
        }
        overlay.showRecording()
        Recorder.start(this)
    }

    override fun onRecordingStarted() = overlay.recordingStarted()

    override fun onRecordingFailed(message: String) {
        overlay.showMessage(message)
    }

    override fun onRecordingFinished(file: File) {
        val tone = Prefs.tone(this)
        val id = ++requestId
        overlay.showLoading("Writing it up…")
        worker.execute {
            val result = runCatching {
                val bytes = file.readBytes()
                file.delete() // the clip lives only until it's sent
                Assistant.dictate(this, bytes, Recorder.MIME, tone)
            }
            main.post {
                if (id != requestId) return@post
                result.fold(
                    onSuccess = { said ->
                        val full = if (draft.isBlank()) said else draft.trimEnd() + " " + said
                        overlay.showResults(listOf(full), "Tap to use")
                    },
                    onFailure = { overlay.showMessage(messageFor(it)) },
                )
            }
        }
    }

    // ---------------------------------------------------------------- typing

    /** Puts [text] into the text box. Falls back to paste, then to the clipboard. */
    private fun insert(text: String) {
        val root = try { rootInActiveWindow } catch (e: Exception) { null }
        val field = findFocusedField()?.takeIf { it.packageName?.toString() == targetPkg }
            ?: findEditable(root)
        overlay.hidePanel()
        if (field == null) {
            copy(text)
            toast("Copied. Tap the text box, long-press and choose Paste.")
            return
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            val sel = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, text.length)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, text.length)
            }
            field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
            // Some apps accept the action but ignore it; check and fall back to paste.
            main.postDelayed({ verifyInserted(field, text) }, 250)
        } else {
            copy(text)
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (!field.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                toast("Copied. Long-press the text box and choose Paste.")
            }
        }
        main.postDelayed(evaluate, 300)
    }

    private fun verifyInserted(field: AccessibilityNodeInfo, text: String) {
        val now = try { if (field.refresh()) field.text?.toString() else null } catch (e: Exception) { null }
        if (now != null && now.contains(text.trim().take(40))) return
        copy(text)
        val len = now?.length ?: 0
        if (len > 0) {
            val all = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
            }
            field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, all)
        }
        if (!field.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            toast("Copied. Long-press the text box and choose Paste.")
        }
    }

    private fun findEditable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null || root.packageName?.toString() != targetPkg) return null
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var n = 0
        while (stack.isNotEmpty() && n++ < 1500) {
            val node = stack.removeLast()
            if (node.isEditable && !node.isPassword && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { stack.addLast(it) }
        }
        return null
    }

    private fun copy(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Personal Flow", text))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun messageFor(t: Throwable): String =
        if (t is FlowException) t.message ?: "Something went wrong." else "Something went wrong. Try again."

    private fun appName(pkg: String): String = APP_NAMES[pkg] ?: try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        "this app"
    }

    companion object {
        private val APP_NAMES = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "org.telegram.messenger" to "Telegram",
            "com.google.android.apps.messaging" to "Messages",
            "com.samsung.android.messaging" to "Samsung Messages",
            "com.google.android.gm" to "Gmail",
            "com.instagram.android" to "Instagram",
            "com.linkedin.android" to "LinkedIn",
            "com.Slack" to "Slack",
        )

        @Volatile
        var instance: FlowAccessibilityService? = null
    }
}
