/*
 * File: InfoMode.kt
 * Purpose: Shared Info mode for the floating panel, the main screen and Settings (A025).
 * What it does: The title-bar i button turns Info mode on for the current tab or screen.
 *               A025 starts a guided walkthrough: the first button is spotlighted, a card
 *               shows its name and purpose (from HelpTexts), and Next / Back / Exit move
 *               through the controls in visual order (top to bottom, left to right) with a
 *               "step 3 of 12" counter. A tap on the highlighted button also advances.
 *               Browse mode keeps the older "tap any button for its help" behaviour.
 *               Leave with Exit, the i button, empty space (in Browse), or Back.
 *
 *               A025 also fixes the A024 help bug: hit-testing used getGlobalVisibleRect
 *               (window coordinates) with MotionEvent.rawX/rawY (screen coordinates). On the
 *               floating overlay those spaces do not match, so the catcher never found the
 *               button and the only text left on screen was the "Info mode, tap any button…"
 *               banner. Hits now use getLocationOnScreen.
 */
package tz.sinnovate.messenger

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object InfoMode {

    @Volatile var on = false
        private set

    @Volatile var browse = false   // false = guided walkthrough
        internal set

    var lastStepKey: String? = null
        private set

    private val changeListeners = mutableListOf<() -> Unit>()
    private val layers = mutableListOf<InfoLayer>()

    fun addOnChange(l: () -> Unit) { if (l !in changeListeners) changeListeners.add(l) }
    fun removeOnChange(l: () -> Unit) { changeListeners.remove(l) }
    private fun fire() { changeListeners.toList().forEach { runCatching { it.invoke() } } }

    fun mark(v: View, key: String) {
        v.setTag(R.id.help_key, key)
        if (on) outline(v, true)
    }

    fun keyOf(v: View): String? = v.getTag(R.id.help_key) as? String

    // Always starts the walkthrough from the beginning (lastStepKey is remembered but not resumed)
    fun enter(scope: View? = null, introKey: String? = null) {
        browse = false
        on = true
        layers.toList().forEach { it.startWalkthrough(scope, introKey) }
        fire()
    }
    fun exit() {
        if (!on) return
        on = false
        browse = false
        layers.toList().forEach { it.hideTour() }
        fire()
    }
    fun toggle(scope: View? = null, introKey: String? = null) {
        if (on) exit() else enter(scope, introKey)
    }

    // Start the walkthrough on one layer only (for a pop-up such as the setup dialog),
    // so the screen behind it does not also start a tour.
    fun enterLayer(layer: InfoLayer, scope: View? = null, introKey: String? = null) {
        browse = false
        on = true
        layers.toList().forEach { if (it === layer) it.startWalkthrough(scope, introKey) else it.hideTour() }
        fire()
    }
    fun setBrowse(onBrowse: Boolean) {
        browse = onBrowse
        layers.toList().forEach { it.onBrowseChanged() }
        fire()
    }

    fun consumeBack(): Boolean {
        if (!on) return false
        val stepped = layers.any { it.back() }
        if (!stepped) exit()
        return true
    }

    fun showHelp(ctx: Context, key: String, overlay: Boolean) {
        val title = HelpTexts.title(key)
        val text = HelpTexts[key] ?: "No help has been written for this control yet ($key)."
        val dlg = AlertDialog.Builder(ctx)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton("OK", null)
            .create()
        if (overlay) {
            dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        }
        runCatching { dlg.show() }
    }

    fun infoButton(ctx: Context, overlay: Boolean = false, onDark: Boolean = false,
                   onEnter: (() -> Unit)? = null, refresh: () -> Unit): TextView {
        val d = dp(ctx, 32)
        return TextView(ctx).apply {
            text = "i"
            gravity = Gravity.CENTER
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TextScale.sp(ctx, 13f))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            contentDescription = "Info"
            tag = "sinno_info_btn"
            if (onDark) setTag(R.id.info_on_dark, true)
            layoutParams = ViewGroup.MarginLayoutParams(d, d).apply { rightMargin = dp(ctx, 6) }
            setOnClickListener {
                if (on) exit() else { if (onEnter != null) onEnter() else enter() }
                refresh()
            }
            paintInfoButton(this)
        }
    }

    fun paintInfoButton(v: TextView) {
        val onDark = v.getTag(R.id.info_on_dark) == true
        val stroke = when {
            onDark && on -> 0xFFFFFFFF.toInt()
            onDark -> 0x99FFFFFF.toInt()
            on -> 0xFF128C7E.toInt()
            else -> 0x9966727F.toInt()
        }
        val fill = when {
            onDark && on -> 0x33FFFFFF
            on -> 0x33128C7E
            else -> Color.TRANSPARENT
        }
        v.setTextColor(when {
            onDark -> 0xFFFFFFFF.toInt()
            on -> 0xFF075E54.toInt()
            else -> 0xFF66727F.toInt()
        })
        v.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(dp(v.context, 1), stroke)
        }
        v.alpha = if (on) 1f else 0.75f
    }

    fun outline(v: View, show: Boolean) {
        if (!show) { v.foreground = null; return }
        if (keyOf(v) == null) return
        v.foreground = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(dp(v.context, 1), 0x55128C7E)
            cornerRadius = dp(v.context, 8).toFloat()
        }
    }

    fun outlineTree(root: View, show: Boolean) {
        if (keyOf(root) != null) outline(root, show)
        if (root is ViewGroup) for (i in 0 until root.childCount) outlineTree(root.getChildAt(i), show)
    }

    // Screen-space rectangle of a view (works for overlay windows and activities).
    // visibleOnly: just the on-screen pixels (for hit tests). Off-screen scrolled views
    // still get a full rect when visibleOnly is false (for walking and scrolling to them).
    fun screenRect(v: View, visibleOnly: Boolean = true, out: Rect = Rect()): Rect? {
        if (v.visibility != View.VISIBLE) return null
        if (!v.isShown && visibleOnly) return null
        val loc = IntArray(2)
        try { v.getLocationOnScreen(loc) } catch (_: Exception) { return null }
        if (visibleOnly) {
            val vis = Rect()
            if (!v.getLocalVisibleRect(vis)) return null
            out.set(loc[0] + vis.left, loc[1] + vis.top, loc[0] + vis.right, loc[1] + vis.bottom)
        } else {
            if (v.width <= 0 || v.height <= 0) return null
            out.set(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
        }
        return if (out.width() > 0 && out.height() > 0) out else null
    }

    fun containsScreen(v: View, rawX: Float, rawY: Float): Boolean {
        val r = screenRect(v, visibleOnly = true) ?: return false
        return r.contains(rawX.toInt(), rawY.toInt())
    }

    // Deepest marked view under a screen coordinate
    fun findAt(root: View, rawX: Float, rawY: Float): View? {
        if (root is ViewGroup) {
            for (i in root.childCount - 1 downTo 0) {
                val child = root.getChildAt(i)
                if (child is InfoLayer || child.tag == "sinno_info_layer") continue
                findAt(child, rawX, rawY)?.let { return it }
            }
        }
        if (keyOf(root) == null) return null
        return if (containsScreen(root, rawX, rawY)) root else null
    }

    fun handleTap(root: View, ev: MotionEvent, ctx: Context, overlay: Boolean, infoBtn: View?): Boolean {
        if (!on) return false
        if (ev.action != MotionEvent.ACTION_UP) return true
        if (infoBtn != null && containsScreen(infoBtn, ev.rawX, ev.rawY)) return false
        val hit = findAt(root, ev.rawX, ev.rawY)
        val key = hit?.let { keyOf(it) }
        if (key != null) showHelp(ctx, key, overlay)
        else exit()
        return true
    }

    fun inView(v: View, ev: MotionEvent): Boolean = containsScreen(v, ev.rawX, ev.rawY)

    fun collectSteps(scope: View, skipKeys: Set<String> = setOf("info")): List<View> {
        val out = mutableListOf<View>()
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (v is InfoLayer || v.tag == "sinno_info_layer") return
            val k = keyOf(v)
            if (k != null && k !in skipKeys && v.width > 0 && v.height > 0) out.add(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(scope)
        return out.sortedWith(compareBy(
            { screenRect(it, visibleOnly = false)?.centerY() ?: Int.MAX_VALUE },
            { screenRect(it, visibleOnly = false)?.centerX() ?: Int.MAX_VALUE }
        ))
    }

    internal fun register(layer: InfoLayer) { if (layer !in layers) layers.add(layer) }
    internal fun unregister(layer: InfoLayer) { layers.remove(layer) }

    fun remember(key: String?) { lastStepKey = key }

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
}

// Full-screen (or full-panel) layer that draws the spotlight and hosts the walkthrough card.
class InfoLayer(ctx: Context) : FrameLayout(ctx) {

    var contentRoot: View? = null
    var infoBtn: View? = null
    var overlay = false
    var scopeProvider: () -> View? = { contentRoot }
    var introKeyProvider: () -> String? = { null }

    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF128C7E.toInt()
        strokeWidth = resources.displayMetrics.density * 3
    }
    private val hole = RectF()
    private val path = Path()
    private var steps: List<View> = emptyList()
    private var introKey: String? = null
    private var index = 0   // 0 = intro if present, else first view
    private val card = LinearLayout(ctx)
    private val titleTv = TextView(ctx)
    private val bodyTv = TextView(ctx)
    private val countTv = TextView(ctx)
    private val nav = LinearLayout(ctx)
    private var laid = false

    init {
        tag = "sinno_info_layer"
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        visibility = GONE
        card.orientation = LinearLayout.VERTICAL
        card.background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), 0x33128C7E)
        }
        val p = dp(12)
        card.setPadding(p, p, p, p)
        card.elevation = dp(8).toFloat()
        titleTv.setTextColor(0xFF075E54.toInt())
        titleTv.typeface = android.graphics.Typeface.DEFAULT_BOLD
        bodyTv.setTextColor(0xFF1F2A2E.toInt())
        countTv.setTextColor(0xFF66727F.toInt())
        nav.orientation = LinearLayout.HORIZONTAL
        nav.gravity = Gravity.END
        card.addView(countTv)
        card.addView(titleTv)
        card.addView(bodyTv)
        card.addView(nav)
        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
            leftMargin = dp(10); rightMargin = dp(10); bottomMargin = dp(10)
        })
        addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { InfoMode.register(this@InfoLayer) }
            override fun onViewDetachedFromWindow(v: View) { InfoMode.unregister(this@InfoLayer) }
        })
    }

    fun attach(parent: FrameLayout, content: View, overlay: Boolean,
               infoBtn: () -> View?, scope: () -> View? = { content }, intro: () -> String? = { null }) {
        contentRoot = content
        this.overlay = overlay
        this.infoBtn = infoBtn()
        scopeProvider = scope
        introKeyProvider = intro
        if (this.parent !== parent) {
            (this.parent as? ViewGroup)?.removeView(this)
            parent.addView(this, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        InfoMode.register(this)
        if (InfoMode.on && !InfoMode.browse) startWalkthrough(scope(), intro())
        else hideTour()
    }

    fun startWalkthrough(scope: View? = null, intro: String? = null) {
        introKey = intro ?: introKeyProvider()
        val root = scope ?: scopeProvider() ?: contentRoot ?: return
        steps = InfoMode.collectSteps(root)
        index = 0
        InfoMode.browse = false
        visibility = VISIBLE
        isClickable = true
        paintCard()
        post { focusCurrent(); paintCard(); invalidate() }
    }

    fun hideTour() {
        visibility = GONE
        isClickable = false
        isFocusable = false
        steps = emptyList()
        invalidate()
    }

    fun onBrowseChanged() {
        visibility = if (InfoMode.on) VISIBLE else GONE
        isClickable = InfoMode.on
        paintCard()
        invalidate()
    }

    fun back(): Boolean {
        if (!InfoMode.on || InfoMode.browse) return false
        if (index <= 0) return false
        index--
        paintCard(); focusCurrent(); invalidate()
        return true
    }

    private fun total(): Int = steps.size + if (introKey != null) 1 else 0
    private fun isIntro(): Boolean = introKey != null && index == 0

    private fun currentView(): View? {
        val i = if (introKey != null) index - 1 else index
        return steps.getOrNull(i)
    }

    private fun currentKey(): String? = if (isIntro()) introKey else currentView()?.let { InfoMode.keyOf(it) }

    private fun focusCurrent() {
        val v = currentView() ?: return
        v.post {
            v.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), false)
            (v.parent as? View)?.let { p ->
                var s: Any? = p
                while (s != null && s !is ScrollView) s = (s as? View)?.parent
                (s as? ScrollView)?.requestChildFocus(v, v)
            }
            post { updateHole(); invalidate() }
        }
        updateHole()
    }

    private fun updateHole() {
        val v = currentView()
        val r = if (v != null) InfoMode.screenRect(v, visibleOnly = false) else null
        if (r == null) { hole.setEmpty(); return }
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val pad = dp(6).toFloat()
        hole.set(
            (r.left - loc[0]).toFloat() - pad,
            (r.top - loc[1]).toFloat() - pad,
            (r.right - loc[0]).toFloat() + pad,
            (r.bottom - loc[1]).toFloat() + pad
        )
        val lp = card.layoutParams as LayoutParams
        val mid = (hole.top + hole.bottom) / 2
        lp.gravity = if (mid > height * 0.55f) Gravity.TOP else Gravity.BOTTOM
        lp.topMargin = if (lp.gravity == Gravity.TOP) dp(10) else 0
        lp.bottomMargin = if (lp.gravity == Gravity.BOTTOM) dp(10) else 0
        card.layoutParams = lp
    }

    private fun paintCard() {
        val ctx = context
        val sp = TextScale.size(ctx)
        titleTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
        bodyTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TextScale.sp(ctx, 13f))
        countTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TextScale.sp(ctx, 11f))
        val n = total().coerceAtLeast(1)
        val step = (index + 1).coerceAtMost(n)
        val key = currentKey()
        InfoMode.remember(key)
        if (InfoMode.browse) {
            countTv.text = "Browse"
            titleTv.text = "Tap any button for its help"
            bodyTv.text = "Tap a control to read what it does. Nothing is changed. Exit or the i button leaves Info mode."
        } else {
            countTv.text = "step $step of $n"
            titleTv.text = key?.let { HelpTexts.title(it) } ?: "Info"
            bodyTv.text = key?.let { HelpTexts[it] } ?: "No help is available for this control."
        }
        nav.removeAllViews()
        fun addBtn(label: String, primary: Boolean, enabled: Boolean = true, click: () -> Unit) {
            val b = UiKit.button(ctx, label, primary, click)
            b.isEnabled = enabled
            b.alpha = if (enabled) 1f else 0.45f
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginEnd = dp(6)
            nav.addView(b, lp)
        }
        if (InfoMode.browse) {
            addBtn("Walk through", true) { startWalkthrough(scopeProvider(), introKeyProvider()) }
            addBtn("Exit", false) { InfoMode.exit() }
        } else {
            addBtn("Back", false, enabled = index > 0) { back() }
            val last = index >= n - 1
            addBtn(if (last) "Done" else "Next", true) {
                if (last) InfoMode.exit() else { index++; paintCard(); focusCurrent(); invalidate() }
            }
            addBtn("Browse", false) { InfoMode.setBrowse(true) }
            addBtn("Exit", false) { InfoMode.exit() }
        }
        post { updateHole(); invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!InfoMode.on) return
        path.reset()
        path.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        if (!InfoMode.browse && !hole.isEmpty) {
            path.addRoundRect(hole, dp(10).toFloat(), dp(10).toFloat(), Path.Direction.CCW)
        }
        path.fillType = Path.FillType.EVEN_ODD
        canvas.drawPath(path, dimPaint)
        if (!InfoMode.browse && !hole.isEmpty) canvas.drawRoundRect(hole, dp(10).toFloat(), dp(10).toFloat(), holePaint)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateHole()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!InfoMode.on) return false
        val btn = infoBtn
        if (btn != null && InfoMode.containsScreen(btn, ev.rawX, ev.rawY)) return false
        // Card buttons (Next / Back / Exit / Browse) handle themselves
        if (touchIn(card, ev)) return super.dispatchTouchEvent(ev)
        if (ev.action == MotionEvent.ACTION_DOWN) return true
        if (ev.action != MotionEvent.ACTION_UP) return true
        val rawX = ev.rawX; val rawY = ev.rawY
        val root = contentRoot ?: this
        if (!InfoMode.browse) {
            val cur = currentView()
            if (cur != null && InfoMode.containsScreen(cur, rawX, rawY)) {
                // Tap on the highlighted button advances (does not run the action)
                val n = total()
                if (index >= n - 1) InfoMode.exit()
                else { index++; paintCard(); focusCurrent(); invalidate() }
                return true
            }
            val hit = InfoMode.findAt(root, rawX, rawY)
            if (hit != null) {
                val k = InfoMode.keyOf(hit)
                val idx = steps.indexOf(hit)
                if (idx >= 0) {
                    index = idx + if (introKey != null) 1 else 0
                    paintCard(); focusCurrent(); invalidate()
                } else if (k != null) InfoMode.showHelp(context, k, overlay)
                return true
            }
            return true   // dimmed backdrop does not exit (Exit is explicit)
        }
        val hit = InfoMode.findAt(root, rawX, rawY)
        val key = hit?.let { InfoMode.keyOf(it) }
        if (key != null) InfoMode.showHelp(context, key, overlay)
        else InfoMode.exit()
        return true
    }

    private fun touchIn(v: View, ev: MotionEvent): Boolean = InfoMode.containsScreen(v, ev.rawX, ev.rawY)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}

// Host kept so Settings / Profile screens still wrap their content. The walkthrough
// layer (InfoLayer) sits on top and handles Info-mode touches; this host no longer
// swallows them itself (that was the A020 catcher that blocked the real control).
class InfoHost(ctx: android.content.Context) : FrameLayout(ctx) {
    var contentRoot: View? = null
    var infoBtn: View? = null
    var overlay = false
    val layer = InfoLayer(ctx)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (layer.parent !== this) {
            addView(layer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        contentRoot?.let { layer.attach(this, it, overlay, { infoBtn }) }
    }
}
