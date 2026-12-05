/*
 * File: FloatingBubble.kt
 * Purpose: The floating SINNO-MSG icon that appears over WhatsApp / WhatsApp Business.
 * What it does: Every 1.5 s checks which app is on screen (Usage access). While WhatsApp is open it
 *               shows a round, draggable SINNO-MSG icon with a red count of chats needing attention;
 *               it hides when you leave WhatsApp. Tapping the icon opens a panel with: auto-reply
 *               on/off, AI choice (ChatGPT / Claude / Gemini), "Officer to respond" and "Waiting"
 *               lists (tap to open the chat), Draft reply and Pause AI for the latest chat, recent
 *               activity, and a button to open the app. Window controls: six-dot drag handle,
 *               text size ▼ ▲ with a "Save size" tick, full screen, and minimize back to the icon.
 *               Needs "Display over other apps" and "Usage access" (both set from Settings).
 * Created: 2026-12-05 (ver004)
 */
package tz.sinnovate.messenger

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs

class FloatingBubble(private val svc: WaListenerService) {

    companion object {
        // [P001] Permission checks used by Settings and by the icon itself
        fun canOverlay(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

        @Suppress("DEPRECATION")
        fun hasUsageAccess(ctx: Context): Boolean {
            val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= 29)
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }

        private const val GREEN = 0xFF128C7E.toInt()
        private const val GREEN_DARK = 0xFF075E54.toInt()
        private const val GREEN_LIGHT = 0xFFE7F5F2.toInt()
        private const val RED = 0xFFD93025.toInt()
        private const val INK = 0xFF1F2933.toInt()
        private const val MUTED = 0xFF66727F.toInt()
    }

    private val ctx = ContextThemeWrapper(svc, R.style.AppTheme)
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = Prefs(svc)
    private val store = ChatStore(svc)
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private var running = false
    private var fgPkg: String? = null
    private var lastQuery = 0L
    private var bubbleView: View? = null
    private var badge: TextView? = null
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var body: LinearLayout? = null
    private var fullScreen = false
    private var sessionSize: Float? = null
    private var draftText: String? = null
    private var draftBusy = false

    private fun dp(v: Int): Int = (v * svc.resources.displayMetrics.density).toInt()
    private fun size(): Float = sessionSize ?: prefs.panelTextSize

    // [P002] Start / stop the 1.5-second check
    fun start() {
        if (running) return
        running = true
        lastQuery = System.currentTimeMillis() - 10 * 60_000
        main.post(tick)
    }

    fun stop() {
        running = false
        main.removeCallbacks(tick)
        hideAll()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try { update() } catch (_: Exception) { }
            main.postDelayed(this, 1500)
        }
    }

    // [P003] Show the icon only while WhatsApp is on screen
    private fun update() {
        val allowed = prefs.bubbleOn && canOverlay(svc) && hasUsageAccess(svc)
        if (!allowed) { hideAll(); return }
        readForeground()
        val onWa = fgPkg == WaListenerService.WA || fgPkg == WaListenerService.WAB
        if (!onWa) { hideAll(); return }
        if (bubbleView == null && panelView == null) showBubble()
        refreshBadge()
    }

    @Suppress("DEPRECATION")
    private fun readForeground() {
        val usm = svc.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(lastQuery, now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) fgPkg = e.packageName
        }
        lastQuery = now - 500
    }

    private fun attentionCount(): Int = store.officerList().size + store.waiting().size

    private fun refreshBadge() {
        val b = badge ?: return
        val n = attentionCount()
        b.text = if (n > 99) "99+" else n.toString()
        b.visibility = if (n > 0) View.VISIBLE else View.GONE
    }

    // [P004] The round icon
    private fun showBubble() {
        val box = FrameLayout(ctx)
        val circle = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(GREEN_DARK)
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(6).toFloat()
            contentDescription = "SINNO-MSG"
        }
        box.addView(circle, FrameLayout.LayoutParams(dp(56), dp(56)).apply { setMargins(dp(4), dp(6), dp(6), dp(4)) })
        val b = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(20)
            setPadding(dp(5), 0, dp(5), 0)
            background = GradientDrawable().apply { setColor(RED); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Color.WHITE) }
            elevation = dp(8).toFloat()
        }
        box.addView(b, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(20), Gravity.TOP or Gravity.END))
        badge = b

        val screenW = svc.resources.displayMetrics.widthPixels
        val lp = overlayParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            x = if (prefs.bubbleX < 0) screenW - dp(70) else prefs.bubbleX
            y = prefs.bubbleY
        }
        dragOrTap(box, lp, onTap = { openPanel() }, onDrop = {
            // Snap to the nearest side and remember the place
            lp.x = if (lp.x + dp(33) < screenW / 2) 0 else screenW - dp(66)
            safeUpdate(box, lp)
            prefs.bubbleX = lp.x; prefs.bubbleY = lp.y
        })
        wm.addView(box, lp)
        bubbleView = box
        refreshBadge()
    }

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun safeUpdate(v: View, lp: WindowManager.LayoutParams) = try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }

    // Drag a window by a view; a short touch without movement counts as a tap
    private fun dragOrTap(handle: View, lp: WindowManager.LayoutParams, onTap: (() -> Unit)?, onDrop: (() -> Unit)?,
                          window: View = handle) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        handle.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { sx = ev.rawX; sy = ev.rawY; ox = lp.x; oy = lp.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - sx; val dy = ev.rawY - sy
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) { lp.x = ox + dx.toInt(); lp.y = (oy + dy.toInt()).coerceAtLeast(0); safeUpdate(window, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> { if (moved) onDrop?.invoke() else onTap?.invoke(); true }
                else -> false
            }
        }
    }

    // [P005] The panel
    private fun openPanel() {
        bubbleView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        bubbleView = null; badge = null
        buildPanel()
    }

    private fun minimize() {
        panelView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        panelView = null; panelParams = null; body = null
        showBubble()
    }

    private fun hideAll() {
        bubbleView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        panelView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        bubbleView = null; panelView = null; panelParams = null; body = null; badge = null
    }

    private fun buildPanel() {
        val dm = svc.resources.displayMetrics
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = if (fullScreen) 0f else dp(18).toFloat()
                setStroke(dp(1), 0x22000000)
            }
            elevation = dp(12).toFloat()
            clipToOutline = true
        }

        // Header: ⠿ drag handle · title · full screen · minimize
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(GREEN_DARK)
            setPadding(dp(10), dp(8), dp(6), dp(8))
        }
        val handle = text("⠿", 20f, Color.WHITE, true).apply { setPadding(dp(4), 0, dp(10), 0); contentDescription = "Drag" }
        head.addView(handle)
        head.addView(text("SINNO-MSG", size() + 2f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(iconBtn(if (fullScreen) "🗗" else "⛶", "Full screen") { fullScreen = !fullScreen; rebuildPanel() })
        head.addView(iconBtn("—", "Minimize") { minimize() })
        root.addView(head)

        // Text size row: ▼ size ▲ and "Save size" tick
        val sizeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(GREEN_LIGHT)
            setPadding(dp(12), dp(2), dp(8), dp(2))
        }
        sizeRow.addView(text("Text size", size() - 2f, MUTED, false))
        sizeRow.addView(iconBtn("▼", "Smaller", GREEN_DARK) { changeSize(-1f) })
        sizeRow.addView(text(size().toInt().toString(), size(), INK, true))
        sizeRow.addView(iconBtn("▲", "Bigger", GREEN_DARK) { changeSize(1f) })
        sizeRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        sizeRow.addView(CheckBox(ctx).apply {
            text = "Save size"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 2f)
            isChecked = prefs.savePanelSize
            setOnCheckedChangeListener { _, on -> prefs.savePanelSize = on; if (on) prefs.panelTextSize = size() }
        })
        root.addView(sizeRow)

        val scroll = ScrollView(ctx)
        val b = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(12)) }
        scroll.addView(b)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        body = b
        renderBody()

        val w = if (fullScreen) ViewGroup.LayoutParams.MATCH_PARENT else minOf(dp(340), dm.widthPixels - dp(16))
        val h = if (fullScreen) ViewGroup.LayoutParams.MATCH_PARENT else (dm.heightPixels * 0.72).toInt()
        val lp = overlayParams(w, h).apply {
            x = if (fullScreen) 0 else (dm.widthPixels - minOf(dp(340), dm.widthPixels - dp(16))) / 2
            y = if (fullScreen) 0 else dp(70)
        }
        if (!fullScreen) dragOrTap(handle, lp, onTap = null, onDrop = null, window = root)
        wm.addView(root, lp)
        panelView = root; panelParams = lp
    }

    private fun rebuildPanel() {
        panelView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        panelView = null
        buildPanel()
    }

    private fun changeSize(d: Float) {
        val v = (size() + d).coerceIn(11f, 22f)
        sessionSize = v
        if (prefs.savePanelSize) prefs.panelTextSize = v
        rebuildPanel()
    }

    // [P006] Panel contents
    private fun renderBody() {
        val b = body ?: return
        b.removeAllViews()

        // Auto-reply + AI choice
        val ctl = card()
        ctl.addView(Switch(ctx).apply {
            text = "Auto-reply"
            isChecked = prefs.enabled
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size())
            typeface = Typeface.DEFAULT_BOLD
            setOnCheckedChangeListener { _, on -> prefs.enabled = on; toast(if (on) "Auto-reply ON" else "Auto-reply OFF") }
        })
        if (prefs.coexistActive) ctl.addView(text("Backup mode: Cloud API bot is active", size() - 2f, RED, false))
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
        listOf("openai" to "ChatGPT", "claude" to "Claude", "gemini" to "Gemini").forEach { (id, label) ->
            chips.addView(chip(label, prefs.provider == id) {
                prefs.provider = id
                if (prefs.apiKey(id).isBlank()) toast("No API key for $label – add it in Settings")
                renderBody()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        ctl.addView(chips)
        b.addView(ctl)

        // Officer to respond
        val off = store.officerList()
        val oc = card()
        oc.addView(section("Officer to respond (${off.size})", if (off.isEmpty()) MUTED else RED))
        if (off.isEmpty()) oc.addView(text("Nothing for the Officer.", size() - 1f, MUTED, false))
        off.take(5).forEach { o ->
            oc.addView(row(o.name, o.question.ifBlank { o.aiReply }) { WaOpen.open(svc, o.number, o.pkg, null) })
        }
        b.addView(oc)

        // Waiting
        val wait = store.waiting()
        val wc = card()
        wc.addView(section("Waiting (${wait.size})", if (wait.isEmpty()) MUTED else GREEN_DARK))
        if (wait.isEmpty()) wc.addView(text("Nobody is waiting.", size() - 1f, MUTED, false))
        wait.take(5).forEach { ch ->
            wc.addView(row((if (ch.isNew) "🆕 " else "") + ch.name, ch.pending.lastOrNull()?.text ?: "") {
                WaOpen.open(svc, ch.number, ch.pkg, null)
            })
        }
        b.addView(wc)

        // Latest chat: draft + pause
        val last = svc.lastChat()
        val lc = card()
        lc.addView(section("Latest chat" + (last?.let { ": ${it.second}" } ?: ""), GREEN_DARK))
        if (last == null) {
            lc.addView(text("No messages yet since the app started.", size() - 1f, MUTED, false))
        } else {
            val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            btns.addView(pill(if (draftBusy) "Writing…" else "✍ Draft reply", true) { draft(last.first, last.second) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) })
            btns.addView(pill("⏸ Pause AI 60 min", false) {
                svc.pauseChat(last.first, 60); toast("AI paused 60 min for ${last.second}")
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            lc.addView(btns)
            draftText?.let { d ->
                lc.addView(text(d, size(), INK, false).apply {
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = GradientDrawable().apply { setColor(GREEN_LIGHT); cornerRadius = dp(10).toFloat() }
                    setTextIsSelectable(false)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(0, dp(8), 0, 0) })
                val r2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
                r2.addView(pill("📋 Copy", true) {
                    val cm = svc.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("reply", d)); toast("Copied – paste it in the chat")
                    minimize()
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) })
                r2.addView(pill("Clear", false) { draftText = null; renderBody() },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                lc.addView(r2)
            }
        }
        b.addView(lc)

        // Recent activity
        val rc = card()
        rc.addView(section("Recent activity", GREEN_DARK))
        store.readLog(5).forEach { e ->
            val kind = e.optString("kind")
            val col = when (kind) { "OUT" -> GREEN; "ERR" -> RED; "IN" -> INK; else -> MUTED }
            rc.addView(text("$kind · ${e.optString("chat")}: ${e.optString("text")}", size() - 2f, col, false).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(3), 0, dp(3))
            })
        }
        b.addView(rc)

        b.addView(pill("Open SINNO MESSENGER", false) {
            svc.startActivity(Intent(svc, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
    }

    // [P007] Draft a reply for the latest chat (copied with one tap)
    private fun draft(chatKey: String, name: String) {
        if (draftBusy) return
        if (prefs.apiKey(prefs.provider).isBlank()) { toast("Add an API key in Settings first"); return }
        draftBusy = true; draftText = null; renderBody()
        io.execute {
            val result = try {
                CourseData.refreshIfStale(prefs)
                val (_, raw) = AiClient.askWithFallback(prefs, AiClient.systemFor(prefs, name, false), store.history(chatKey))
                AiClient.splitOfficer(raw).first
            } catch (e: Exception) {
                "AI failed: ${e.message}"
            }
            main.post { draftBusy = false; draftText = result; renderBody() }
        }
    }

    // ---- small building blocks ----

    private fun text(s: String, sp: Float, color: Int, bold: Boolean) = TextView(ctx).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun iconBtn(s: String, desc: String, color: Int = Color.WHITE, onClick: () -> Unit) = TextView(ctx).apply {
        text = s
        contentDescription = desc
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        gravity = Gravity.CENTER
        minWidth = dp(40); minHeight = dp(36)
        setOnClickListener { onClick() }
    }

    private fun card() = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply {
            setColor(0xFFF7F9FA.toInt()); cornerRadius = dp(14).toFloat(); setStroke(dp(1), 0x14000000)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, 0, 0, dp(10)) }
    }

    private fun section(s: String, color: Int) = text(s, size() + 0.5f, color, true).apply { setPadding(0, 0, 0, dp(4)) }

    private fun row(title: String, sub: String, onClick: () -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(10).toFloat() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(3), 0, dp(3)) }
        addView(text("💬 $title", size(), INK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (sub.isNotBlank()) addView(text(sub, size() - 2f, MUTED, false).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        setOnClickListener { onClick(); minimize() }
    }

    private fun chip(label: String, on: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
        setTextColor(if (on) Color.WHITE else GREEN_DARK)
        typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setPadding(dp(6), dp(7), dp(6), dp(7))
        background = GradientDrawable().apply {
            setColor(if (on) GREEN else Color.WHITE); cornerRadius = dp(18).toFloat(); setStroke(dp(1), GREEN)
        }
        setOnClickListener { onClick() }
    }

    private fun pill(label: String, primary: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
        setTextColor(if (primary) Color.WHITE else GREEN_DARK)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(8), dp(9), dp(8), dp(9))
        background = GradientDrawable().apply {
            setColor(if (primary) GREEN else Color.WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), GREEN)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(6), 0, 0) }
        setOnClickListener { onClick() }
    }

    private fun toast(s: String) = Toast.makeText(svc, s, Toast.LENGTH_SHORT).show()
}
