package space.vishwa.personalflow

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The bubble and the panel, drawn as accessibility overlays (no "display
 * over other apps" permission needed). Plain Android views so it opens
 * instantly and costs little memory.
 */
class Overlay(private val ctx: Context, private val cb: Callbacks) {

    interface Callbacks {
        fun onBubbleTapped()
        fun onToneChosen(tone: Tone)
        fun onQualityChosen(quality: String)
        fun onReply()
        fun onRewrite()
        fun onSpeak()
        fun onStopSpeaking()
        fun onCancelSpeaking()
        fun onPick(text: String)
        fun onClose()
        fun onHideInThisApp()
        fun onOpenApp()
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())

    private var bubble: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    /** Where the user dragged the bubble; kept across app switches and restarts. */
    private var manualPos: Point? = Prefs.bubblePos(ctx)?.let { Point(it.first, it.second) }

    private var panel: View? = null
    private lateinit var content: LinearLayout
    private lateinit var chipsRow: LinearLayout
    private lateinit var qualityRow: LinearLayout
    private lateinit var modeCaption: TextView
    private val modeButtons = mutableMapOf<String, TextView>()
    private var selectedTone: Tone = Tones.all[1]
    private var selectedQuality: String = "balanced"
    private var recordStart = 0L

    var isRecording = false
        private set
    val isPanelShowing get() = panel != null

    // Colours: dark card that reads well over any app.
    private val bg = Color.parseColor("#1E1E26")
    private val cardBg = Color.parseColor("#2A2A35")
    private val accent = Color.parseColor("#7B6CFF")
    private val textMain = Color.parseColor("#F4F4F8")
    private val textDim = Color.parseColor("#A9A9B8")

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics,
    ).toInt()

    fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val p = Point()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
            p.x to p.y
        }
    }

    private fun baseParams(focusable: Boolean = false) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    // ---------------------------------------------------------------- bubble

    /** Back to the automatic spot next to the text box. */
    fun resetBubblePosition() {
        manualPos = null
        Prefs.setBubblePos(ctx, null)
    }

    fun showBubble(field: Rect) {
        val (sw, sh) = screenSize()
        val size = dp(44)
        val x: Int
        val y: Int
        val m = manualPos
        if (m != null) {
            // Keep a saved spot on screen even after rotation or a size change.
            x = m.x.coerceIn(0, max(0, sw - size)); y = m.y.coerceIn(dp(24), max(dp(24), sh - size - dp(24)))
        } else {
            x = sw - size - dp(10)
            val above = field.top - size - dp(6)
            y = (if (above > dp(80)) above else field.bottom + dp(6)).coerceIn(dp(24), sh - size - dp(24))
        }
        val existing = bubble
        if (existing != null) {
            bubbleParams?.let {
                if (it.x != x || it.y != y) {
                    it.x = x; it.y = y
                    safe { wm.updateViewLayout(existing, it) }
                }
            }
            return
        }
        val v = TextView(ctx).apply {
            text = "✦"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(6).toFloat()
            contentDescription = "Personal Flow. Tap to open, drag to move."
        }
        val p = baseParams().apply {
            width = size; height = size
            this.x = x; this.y = y
        }
        attachDrag(v, p)
        if (safe { wm.addView(v, p) }) {
            bubble = v
            bubbleParams = p
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(v: View, p: WindowManager.LayoutParams) {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        val (sw, sh) = screenSize()
                        p.x = (startX + dx).toInt().coerceIn(0, max(0, sw - p.width))
                        p.y = (startY + dy).toInt().coerceIn(0, max(0, sh - p.height))
                        safe { wm.updateViewLayout(v, p) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        manualPos = Point(p.x, p.y)
                        Prefs.setBubblePos(ctx, p.x to p.y)
                    } else cb.onBubbleTapped()
                    true
                }
                else -> false
            }
        }
    }

    fun hideBubble() {
        bubble?.let { safe { wm.removeView(it) } }
        bubble = null
        bubbleParams = null
    }

    // ---------------------------------------------------------------- panel

    fun showPanel(field: Rect, tone: Tone, quality: String, canHideHere: Boolean) {
        hidePanel()
        hideBubble()
        selectedTone = tone
        selectedQuality = quality
        val (sw, sh) = screenSize()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(18).toFloat() }
            elevation = dp(10).toFloat()
        }

        // Header: title, hide-here, close.
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label("✦ Personal Flow", 15f, textMain, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (canHideHere) header.addView(linkText("Hide here") { cb.onHideInThisApp() })
        header.addView(linkText("  ✕  ") { cb.onClose() })
        root.addView(header)

        // Mode: Reply reads the chat on screen when tapped; Rewrite uses only the typed text.
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        modeButtons.clear()
        modeButtons["reply"] = actionButton("Reply") { cb.onReply() }
        modeButtons["rewrite"] = actionButton("Rewrite") { cb.onRewrite() }
        actions.addView(modeButtons["reply"], weighted())
        actions.addView(modeButtons["rewrite"], weighted())
        actions.addView(actionButton("🎙 Speak") { cb.onSpeak() }, weighted())
        root.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        modeCaption = label("", 12f, textDim).apply { setPadding(dp(2), dp(4), 0, 0) }
        root.addView(modeCaption)

        // Tone chips.
        chipsRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val chipsScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        }
        root.addView(chipsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        renderChips()

        // Model switch: same presets as Settings.
        qualityRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(qualityRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        renderQuality()

        // Results area.
        content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val below = field.top < sh * 0.4
        val room = if (below) sh - field.bottom - dp(40) else field.top - dp(40)
        val scroll = MaxHeightScrollView(ctx, max(dp(170), min(dp(320), room - dp(200)))).apply {
            isScrollbarFadingEnabled = false
            isVerticalScrollBarEnabled = true
            addView(content)
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        val p = baseParams().apply {
            width = sw - dp(16)
            x = dp(8)
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            if (below) {
                gravity = Gravity.TOP or Gravity.START
                y = (if (field.bottom > 0) field.bottom else sh / 3) + dp(8)
            } else {
                gravity = Gravity.BOTTOM or Gravity.START
                y = sh - (if (field.top > 0) field.top else sh * 2 / 3) + dp(8)
            }
        }
        root.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE && !isRecording) {
                cb.onClose(); true
            } else false
        }
        if (safe { wm.addView(root, p) }) panel = root
    }

    /** Highlights the active mode and says what it reads. */
    fun showMode(mode: String) {
        if (!isPanelShowing) return
        for ((id, b) in modeButtons) {
            (b.background as? GradientDrawable)?.setColor(if (id == mode) accent else cardBg)
        }
        modeCaption.text = when (mode) {
            "rewrite" -> "Rewrite: uses only what you typed. Doesn't read the chat."
            "voice" -> "Speak: uses only your voice. Doesn't read the chat."
            else -> "Reply: reads this chat now, once, and suggests replies in English."
        }
    }

    private fun renderQuality() {
        qualityRow.removeAllViews()
        qualityRow.addView(label("Model ", 12f, textDim))
        for ((id, name) in listOf("fast" to "Fast", "balanced" to "Balanced", "best" to "Best")) {
            qualityRow.addView(chip(name, id == selectedQuality) {
                if (selectedQuality != id && !isRecording) {
                    selectedQuality = id
                    renderQuality()
                    cb.onQualityChosen(id)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
    }

    private fun chip(text: String, selected: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(if (selected) Color.WHITE else textDim)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            if (selected) setColor(accent) else { setColor(Color.TRANSPARENT); setStroke(dp(1), textDim) }
        }
        setOnClickListener { onClick() }
    }

    fun hidePanel() {
        isRecording = false
        panel?.let { safe { wm.removeView(it) } }
        panel = null
    }

    fun hideAll() {
        hidePanel()
        hideBubble()
    }

    private fun renderChips() {
        chipsRow.removeAllViews()
        for (t in Tones.all) {
            val selected = t.id == selectedTone.id
            val chip = TextView(ctx).apply {
                text = t.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(if (selected) Color.WHITE else textDim)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    if (selected) setColor(accent) else { setColor(Color.TRANSPARENT); setStroke(dp(1), textDim) }
                }
                setOnClickListener {
                    if (selectedTone.id != t.id && !isRecording) {
                        selectedTone = t
                        renderChips()
                        cb.onToneChosen(t)
                    }
                }
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
    }

    // ---------------------------------------------------------------- states

    fun showLoading(message: String) {
        if (!isPanelShowing) return
        isRecording = false
        content.removeAllViews()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(ProgressBar(ctx).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(22), dp(22)))
        row.addView(label("  $message", 14f, textDim))
        content.addView(row)
    }

    fun showResults(items: List<String>, hint: String) {
        if (!isPanelShowing) return
        isRecording = false
        content.removeAllViews()
        content.addView(label(hint, 12f, textDim))
        for (item in items) {
            val card = label(item, 15f, textMain).apply {
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply { setColor(cardBg); cornerRadius = dp(12).toFloat() }
                setOnClickListener { cb.onPick(item) }
            }
            content.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
    }

    fun showMessage(message: String, showOpenApp: Boolean = false) {
        if (!isPanelShowing) return
        isRecording = false
        content.removeAllViews()
        content.addView(label(message, 14f, textMain).apply { setPadding(0, dp(6), 0, dp(6)) })
        if (showOpenApp) content.addView(actionButton("Open Personal Flow") { cb.onOpenApp() })
    }

    fun showNeedsKey() = showMessage(
        "Add your Gemini API key in Personal Flow to get suggestions. It takes a minute and it's free to start.",
        showOpenApp = true,
    )

    private val tick = object : Runnable {
        override fun run() {
            val v = timerView ?: return
            if (!isRecording) return
            val s = (SystemClock.elapsedRealtime() - recordStart) / 1000
            v.text = "Listening… %d:%02d  (max 2:00)".format(s / 60, s % 60)
            main.postDelayed(this, 500)
        }
    }
    private var timerView: TextView? = null

    fun showRecording() {
        if (!isPanelShowing) return
        content.removeAllViews()
        isRecording = true
        timerView = label("Starting the mic…", 15f, textMain).apply { setPadding(0, dp(6), 0, dp(6)) }
        content.addView(timerView)
        content.addView(label("Speak in any language. I'll write it up in the tone you picked.", 12f, textDim))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(actionButton("Done") { cb.onStopSpeaking() }, weighted())
        row.addView(actionButton("Cancel") { cb.onCancelSpeaking() }, weighted())
        content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    fun recordingStarted() {
        recordStart = SystemClock.elapsedRealtime()
        main.removeCallbacks(tick)
        main.post(tick)
    }

    // ---------------------------------------------------------------- views

    private fun label(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = t
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun linkText(t: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = t
        setTextColor(textDim)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setPadding(dp(6), dp(4), dp(2), dp(4))
        setOnClickListener { onClick() }
    }

    private fun actionButton(t: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = t
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(textMain)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(8), dp(9), dp(8), dp(9))
        background = GradientDrawable().apply { setColor(cardBg); cornerRadius = dp(12).toFloat() }
        setOnClickListener { onClick() }
    }

    private fun weighted() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        marginEnd = dp(6)
    }

    /** Window calls can throw if the window is already gone; never crash the service for it. */
    private inline fun safe(block: () -> Unit): Boolean = try {
        block(); true
    } catch (e: Exception) {
        false
    }
}

/** A ScrollView that grows with its content up to [maxH] pixels. */
class MaxHeightScrollView(ctx: Context, private val maxH: Int) : ScrollView(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }
}

