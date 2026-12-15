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
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

/**
 * Watches for a focused text box in an allowed app and shows the bubble.
 * The chat on screen is read only in Reply mode, once per tap. Rewrite and
 * Speak never read it. Text is typed only when the user taps a suggestion,
 * and nothing is ever sent for them.
 */
class FlowAccessibilityService : AccessibilityService(), Recorder.Listener {

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var overlay: Overlay

    /** Package and bounds of the text box the bubble belongs to. */
    private var targetPkg: String? = null
    private var fieldBounds = Rect()

    /** Chat read on the last Reply tap (Reply mode only), reused for tone or model changes. */
    private var chat: ChatContext? = null
    private var draft: String = ""
    private var lastAction: Action = Action.REPLIES
    private var requestId = 0

    enum class Action { REPLIES, REWRITE, VOICE }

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
        val root = try { rootInActiveWindow } catch (e: Exception) { null }
        val pkg = root?.packageName?.toString()
        if (!Prefs.isAllowed(this, pkg)) {
            if (!overlay.isRecording) overlay.hideAll()
            return
        }
        val field = focusedField(root)
        if (field == null) {
            if (!overlay.isPanelShowing) overlay.hideBubble()
            return
        }
        targetPkg = pkg
        field.getBoundsInScreen(fieldBounds)
        if (!overlay.isPanelShowing) overlay.showBubble(Rect(fieldBounds))
    }

    private fun focusedField(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val f = try { root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (e: Exception) { null }
        return if (f != null && f.isEditable && !f.isPassword) f else null
    }

    private fun currentDraft(field: AccessibilityNodeInfo?): String {
        if (field == null) return ""
        if (field.isShowingHintText) return ""
        val t = field.text?.toString().orEmpty()
        // Some apps (WhatsApp included) report the grey "Message" placeholder as
        // the box's text when it is empty; treat that as no draft.
        return if (ChatParser.isPlaceholder(t, field.hintText?.toString())) "" else t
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
        override fun onReply() = run(Action.REPLIES, readChat = true)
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
            toast("Personal Flow won't show in ${ScreenReader.appName(pkg)}. Turn it back on in the app.")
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
        val root = try { rootInActiveWindow } catch (e: Exception) { null }
        val field = focusedField(root)
        field?.getBoundsInScreen(fieldBounds)
        chat = null
        draft = currentDraft(field) // only the text box, not the chat
        overlay.showPanel(Rect(fieldBounds), Prefs.tone(this), Prefs.quality(this), canHideHere = targetPkg != packageName)
        val mode = Prefs.mode(this)
        overlay.showMode(mode)
        if (Prefs.apiKey(this) == null) {
            overlay.showNeedsKey()
            return
        }
        if (mode == "rewrite") {
            lastAction = Action.REWRITE
            if (draft.isBlank()) overlay.showMessage("Type your message in the box, then tap Rewrite. Or tap Reply to get replies to this chat.")
            else run(Action.REWRITE)
        } else {
            run(Action.REPLIES, readChat = true)
        }
    }

    /** Runs the last action again after a tone or model change, reusing what was already read. */
    private fun rerun() {
        if (!overlay.isPanelShowing || Prefs.apiKey(this) == null) return
        when (lastAction) {
            Action.REPLIES -> run(Action.REPLIES, readChat = chat == null)
            Action.REWRITE -> run(Action.REWRITE)
            Action.VOICE -> Unit
        }
    }

    private fun run(action: Action, readChat: Boolean = false) {
        lastAction = action
        if (Prefs.apiKey(this) == null) {
            overlay.showNeedsKey()
            return
        }
        Prefs.setMode(this, if (action == Action.REWRITE) "rewrite" else "reply")
        overlay.showMode(if (action == Action.REWRITE) "rewrite" else "reply")
        val tone = Prefs.tone(this)
        val root = try { rootInActiveWindow } catch (e: Exception) { null }
        val field = focusedField(root)
        // The user may have typed more since the panel opened.
        val now = currentDraft(field)
        if (now.isNotBlank() || field != null) draft = now
        var ctx: ChatContext? = null
        if (action == Action.REPLIES) {
            if (readChat || chat == null) {
                // Reply mode: read the chat on screen now, once, because the user tapped.
                field?.getBoundsInScreen(fieldBounds)
                val (w, h) = overlay.screenSize()
                chat = ScreenReader.read(root, field, w, h)
            }
            ctx = chat ?: return
        } else {
            chat = null // Rewrite never uses the chat
            if (draft.isBlank()) {
                overlay.showMessage("Type your message in the box first, then tap Rewrite.")
                return
            }
        }
        val text = draft
        val id = ++requestId
        overlay.showLoading(if (action == Action.REWRITE) "Rewriting your message…" else "Reading the chat…")
        worker.execute {
            val result: Result<List<String>> = runCatching {
                when (action) {
                    Action.REPLIES -> Assistant.suggestReplies(this, ctx!!, text, tone)
                    Action.REWRITE -> Assistant.rewrite(this, text, tone)
                    Action.VOICE -> emptyList()
                }
            }
            main.post {
                if (id != requestId) return@post
                result.fold(
                    onSuccess = { overlay.showResults(it, if (action == Action.REWRITE) "Tap a version to use it" else "Tap a reply to use it") },
                    onFailure = { overlay.showMessage(messageFor(it)) },
                )
            }
        }
    }

    // ---------------------------------------------------------------- voice

    private fun startVoice() {
        lastAction = Action.VOICE
        requestId++
        overlay.showMode("voice")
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
                Assistant.dictate(this, bytes, Recorder.MIME, null, tone) // voice never reads the chat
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
        val field = focusedField(root)?.takeIf { root?.packageName?.toString() == targetPkg }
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
        } else {
            copy(text)
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (!field.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                toast("Copied. Long-press the text box and choose Paste.")
            }
        }
        main.postDelayed(evaluate, 300)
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

    companion object {
        @Volatile
        var instance: FlowAccessibilityService? = null
    }
}
