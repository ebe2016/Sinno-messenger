/*
 * File: FloatingBubble.kt
 * Purpose: The floating SINNO-MSG icon (a system overlay) shown on top of other apps.
 * What it does: Every 1.5 s decides whether to show the icon. By default (bubbleMode = "all") it
 *               stays visible over every app and the home screen. "WhatsApp only" hides it when you
 *               leave WhatsApp, as before. It never appears over the lock screen or known system
 *               permission dialogs. Tapping the icon opens a panel with: auto-reply
 *               on/off, AI choice (ChatGPT / Claude / Gemini), "Officer to respond" and "Waiting"
 *               lists (tap to open the chat), Draft reply and Pause AI for the latest chat, recent
 *               activity, and a button to open the app. Window controls: six-dot drag handle,
 *               text size ▼ ▲ with a "Save size" tick, full screen, and minimize back to the icon.
 *               Needs "Display over other apps" and "Usage access" (both set from Settings).
 *               ver005: the old contents moved behind a ⚙ gear (with quick-action settings and
 *               "Press Send automatically"); the main area has tabs Quick actions · Officer ·
 *               Waiting; "SINNO, reply to this chat" works on the chat open in WhatsApp through
 *               Accessibility; half-screen layout, and the panel can be squeezed (resized).
 *               ver007: a small gear beside "SINNO, reply to this chat" chooses send mode
 *               (Manual: write only; Automatic: also tap WhatsApp's Send). Saved in Prefs
 *               as autoSendScreen; default Automatic, which is the previous behaviour.
 *               ver008: "Check for updates" in the panel gear uses Updater; if a newer
 *               release exists, Settings opens so the existing install dialog can run.
 *               ver009: compact gears on configurable controls; pause length; reply button
 *               disabled until a chat is open; Check WhatsApp group quick action.
 *               ver014: default is show on all apps; gear/Settings choose all vs WhatsApp only.
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.text.InputType
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import android.widget.EditText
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
    private var gearOpen = false
    private var sendModeOpen = false
    private var quickBusy = false
    private var quickStatus: String? = null
    private var sessionSize: Float? = null
    private var draftText: String? = null
    private var draftBusy = false
    private var updateBusy = false
    private var updateStatus: String? = null
    private var lastOpenChatName: String? = "__unset__"
    private var pauseGearOpen = false
    private var sleepGearOpen = false
    private var sleepNowOpen = false
    private var groupGearOpen = false
    private var groupCheck: GroupCheck? = null
    private var groupProgress: String? = null
    private var groupReport: String? = null
    // ver016: after a reply is actually sent, optionally check SINNOVATE group membership
    private var postCheckPhase: String? = null   // waiting_send, offer, checking, joined, not_found, failed
    private var postCheckNote: String? = null
    private var postCheckName: String? = null
    private var postCheckNumber: String? = null
    private var postCheckPkg: String? = null
    private var postCheckText: String? = null
    private var postCheckWatch: Runnable? = null
    private var overlayPrompted = false
    private var listGearOpen = false
    private var infoBtnView: TextView? = null
    private var infoBanner: TextView? = null
    private var infoListener: (() -> Unit)? = null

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

    // [P003] Show the icon: on all apps (default), or only while WhatsApp is in front
    private fun update() {
        if (!prefs.bubbleOn) { hideAll(); return }
        if (!canOverlay(svc)) {
            hideAll()
            promptOverlayMissing()
            return
        }
        if (hasUsageAccess(svc)) readForeground()
        if (blockedByLockOrSystem()) { hideAll(); return }
        if (prefs.bubbleMode == "whatsapp" && !whatsAppInFront()) { hideAll(); return }
        if (bubbleView == null && panelView == null) showBubble()
        refreshBadge()
        refreshOpenChat()
        if (prefs.bubbleLockScreen) LockNotify.sync(svc)
    }

    private fun whatsAppInFront(): Boolean {
        if (fgPkg == WaListenerService.WA || fgPkg == WaListenerService.WAB) return true
        return WaAccessibilityService.instance?.whatsAppInFront() == true
    }

    // Do not draw over the lock screen, a screen that is off, or a system permission dialog
    private fun blockedByLockOrSystem(): Boolean {
        val km = svc.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isKeyguardLocked) return true
        val pm = svc.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return true
        val pkg = (fgPkg ?: return false).lowercase()
        return pkg.contains("permissioncontroller") || pkg.contains("packageinstaller")
    }

    // Tell the user (once per start) how to grant "Display over other apps" — never crash
    private fun promptOverlayMissing() {
        if (overlayPrompted) return
        overlayPrompted = true
        toast("Allow Display over other apps to show the SINNO icon — open SINNO MESSENGER and tap the button")
    }

    // Enable/disable "SINNO, reply to this chat" as the user enters or leaves a chat
    private fun refreshOpenChat() {
        if (panelView == null || gearOpen) return
        val name = WaAccessibilityService.instance?.readOpenChat()?.name
        if (name == lastOpenChatName) return
        lastOpenChatName = name
        renderBody()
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

    private fun attentionCount(): Int = store.officerList().size + store.waitingUnanswered().size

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
        try {
            wm.addView(box, lp)
            bubbleView = box
            refreshBadge()
        } catch (_: Exception) {
            bubbleView = null
            badge = null
            promptOverlayMissing()
        }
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

    // [P008] Panel layout: "float" (movable card), "half" (bottom half, squeezable) or "full"
    private fun mode(): String = prefs.panelMode

    private fun buildPanel() {
        val dm = svc.resources.displayMetrics
        val m = mode()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = if (m == "full") 0f else dp(18).toFloat()
                setStroke(dp(1), 0x22000000)
            }
            elevation = dp(12).toFloat()
            clipToOutline = true
        }

        // Header: ⠿ drag handle · title · gear · half screen · full screen · minimize
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(GREEN_DARK)
            setPadding(dp(10), dp(6), dp(4), dp(6))
        }
        val handle = text("⠿", 20f, Color.WHITE, true).apply {
            setPadding(dp(4), 0, dp(10), 0)
            contentDescription = if (m == "half") "Drag up or down to resize" else "Drag to move"
        }
        InfoMode.mark(handle, "header_drag")
        head.addView(handle)
        head.addView(text("SINNO-MSG", size() + 2f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val iBtn = InfoMode.infoButton(ctx, true, onDark = true) { applyInfoChrome() }
        InfoMode.mark(iBtn, "info")
        infoBtnView = iBtn
        head.addView(iBtn)
        val gearBtn = imgBtn(R.drawable.ic_gear, "Settings", gearOpen) { gearOpen = !gearOpen; renderBody(); rebuildHeaderLater() }
        InfoMode.mark(gearBtn, "header_gear")
        val halfBtn = imgBtn(R.drawable.ic_half, "Half screen", m == "half") {
            prefs.panelMode = if (m == "half") "float" else "half"; rebuildPanel()
        }
        InfoMode.mark(halfBtn, "header_half")
        val fullBtn = imgBtn(if (m == "full") R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen, "Full screen", false) {
            prefs.panelMode = if (m == "full") "float" else "full"; rebuildPanel()
        }
        InfoMode.mark(fullBtn, "header_full")
        val minBtn = imgBtn(R.drawable.ic_minimize, "Minimize", false) { minimize() }
        InfoMode.mark(minBtn, "header_min")
        head.addView(gearBtn); head.addView(halfBtn); head.addView(fullBtn); head.addView(minBtn)
        root.addView(head)

        val banner = TextView(ctx).apply {
            text = "Info mode: tap any button to see what it does"
            setTextColor(0xFF075E54.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 2f)
            setBackgroundColor(0x33128C7E)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = if (InfoMode.on) View.VISIBLE else View.GONE
        }
        infoBanner = banner
        root.addView(banner)

        val scroll = ScrollView(ctx)
        val b = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        scroll.addView(b)
        scroll.setOnScrollChangeListener { _, _, y, _, old -> if (y != old) SwipeRevealRow.closeOpen() }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        body = b
        renderBody()

        // Squeeze grip (bottom-right) for the movable card
        val grip = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_resize)
            setColorFilter(MUTED)
            contentDescription = "Drag to resize"
            setPadding(dp(6), dp(2), dp(6), dp(4))
        }
        InfoMode.mark(grip, "resize")
        if (m == "float") {
            val gripRow = LinearLayout(ctx).apply { gravity = Gravity.END; addView(grip, LinearLayout.LayoutParams(dp(36), dp(28))) }
            root.addView(gripRow)
        }
        val shell = FrameLayout(ctx)
        shell.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val intercept = object : View(ctx) {
            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (!InfoMode.on) return false
                val btn = infoBtnView
                if (ev.action == MotionEvent.ACTION_DOWN) return true
                if (ev.action == MotionEvent.ACTION_UP) {
                    if (btn != null && InfoMode.inView(btn, ev)) {
                        InfoMode.toggle(); applyInfoChrome(); return true
                    }
                    val hit = InfoMode.findAt(root, ev.rawX, ev.rawY)
                    val key = hit?.let { InfoMode.keyOf(it) }
                    if (key != null) InfoMode.showHelp(ctx, key, true)
                    else { InfoMode.exit(); applyInfoChrome() }
                    return true
                }
                return true
            }
        }
        shell.addView(intercept, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        applyInfoChrome()
        infoListener?.let { InfoMode.removeOnChange(it) }
        infoListener = { applyInfoChrome() }
        InfoMode.addOnChange(infoListener!!)


        // Window size and place for each layout
        val defW = minOf(dp(340), dm.widthPixels - dp(16))
        val defH = (dm.heightPixels * 0.72).toInt()
        val lp = when (m) {
            "full" -> overlayParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            "half" -> overlayParams(ViewGroup.LayoutParams.MATCH_PARENT,
                if (prefs.halfH > 0) prefs.halfH else dm.heightPixels / 2).apply { gravity = Gravity.BOTTOM or Gravity.START }
            else -> overlayParams(if (prefs.panelW > 0) prefs.panelW else defW, if (prefs.panelH > 0) prefs.panelH else defH).apply {
                x = (dm.widthPixels - width) / 2
                y = dp(70)
            }
        }
        when (m) {
            "float" -> {
                dragOrTap(handle, lp, onTap = null, onDrop = null, window = shell)
                resizeWith(grip, lp, shell, widthToo = true) { prefs.panelW = lp.width; prefs.panelH = lp.height }
            }
            "half" -> resizeWith(handle, lp, shell, widthToo = false, fromTop = true) { prefs.halfH = lp.height }
        }
        try {
            wm.addView(shell, lp)
            panelView = shell; panelParams = lp
        } catch (_: Exception) {
            panelView = null; panelParams = null; body = null
            promptOverlayMissing()
        }
    }

    // Header icons are recoloured when the gear is open/closed
    private fun rebuildHeaderLater() = main.post { rebuildPanel() }

    // [P009] Squeeze: drag the grip (or, in half screen, the header) to change the size
    private fun resizeWith(h: View, lp: WindowManager.LayoutParams, window: View, widthToo: Boolean,
                           fromTop: Boolean = false, onEnd: () -> Unit) {
        val dm = svc.resources.displayMetrics
        var sx = 0f; var sy = 0f; var ow = 0; var oh = 0
        h.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = ev.rawX; sy = ev.rawY
                    ow = if (lp.width > 0) lp.width else window.width
                    oh = if (lp.height > 0) lp.height else window.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (ev.rawY - sy).toInt()
                    lp.height = (if (fromTop) oh - dy else oh + dy).coerceIn(dp(220), dm.heightPixels - dp(40))
                    if (widthToo) lp.width = (ow + (ev.rawX - sx).toInt()).coerceIn(dp(240), dm.widthPixels)
                    safeUpdate(window, lp)
                    true
                }
                MotionEvent.ACTION_UP -> { onEnd(); true }
                else -> false
            }
        }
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

    // [P010] Main area: gear view, or the tabs Quick actions · Officer · Waiting
    private fun renderBody() {
        val b = body ?: return
        b.removeAllViews()
        if (gearOpen) { renderGear(b); return }

        val off = store.officerList()
        val wait = store.waiting()
        val waitRed = store.waitingUnanswered()
        val tabRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val tabs = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "quick" to ("⚡ Quick actions" to "tab_quick"),
            "officer" to ("Officer (${off.size})" to "tab_officer"),
            "waiting" to ("Waiting (${waitRed.size})" to "tab_waiting")
        ).forEach { (id, pair) ->
            val (label, help) = pair
            val c = chip(label, prefs.panelTab == id) { prefs.panelTab = id; listGearOpen = false; SwipeRevealRow.closeOpen(); renderBody() }
            InfoMode.mark(c, help)
            tabs.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        tabRow.addView(tabs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tabGear = tinyGear("List options") { listGearOpen = !listGearOpen; renderBody() }
        InfoMode.mark(tabGear, "tab_gear")
        tabRow.addView(tabGear)
        b.addView(tabRow)
        if (listGearOpen) b.addView(listOptionsCard())
        when (prefs.panelTab) {
            "officer" -> {
                if (off.isEmpty()) b.addView(text("Nothing for the Officer.", size(), MUTED, false))
                off.forEach { o ->
                    val joined = store.isJoined(prefs.groupCheckName, o.number, o.name)
                    val unanswered = store.isUnanswered(o.key)
                    b.addView(swipeClearRow(
                        unanswered,
                        "🧑‍💼 " + o.name + if (joined) "  joined" else "",
                        o.question.ifBlank { o.aiReply },
                        onOpen = { WaOpen.open(svc, o.number, o.pkg, null) },
                        onClear = { store.officerDone(o.key); renderBody() }
                    ))
                }
            }
            "waiting" -> {
                if (wait.isEmpty()) b.addView(text("Nobody is waiting.", size(), MUTED, false))
                wait.forEach { ch ->
                    val joined = store.isJoined(prefs.groupCheckName, ch.number, ch.name)
                    val unanswered = store.isUnanswered(ch.key)
                    b.addView(swipeClearRow(
                        unanswered,
                        (if (ch.isNew) "🆕 " else "") + ch.name + if (joined) "  joined" else "",
                        (ch.pending.lastOrNull()?.text ?: "") + " · " + ch.reason,
                        onOpen = { WaOpen.open(svc, ch.number, ch.pkg, null) },
                        onClear = { store.noteAnswered(ch.key); renderBody() }
                    ))
                }
            }
            else -> renderQuick(b)
        }
        applyInfoChrome()
    }

    // [P011] Quick actions on the chat that is open in WhatsApp
    private fun renderQuick(b: LinearLayout) {
        val a11y = WaAccessibilityService.instance
        val open = a11y?.readOpenChat()
        val head = card()
        if (a11y == null) {
            head.addView(text("Turn on SINNO accessibility so SINNO can act on the chat open in WhatsApp.", size(), RED, true))
            head.addView(text("If the switch is greyed out: App info → ⋮ → Allow restricted settings.", size() - 2f, MUTED, false))
            head.addView(pill("Turn on accessibility", true) {
                svc.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        } else {
            head.addView(text(if (open != null) "Open chat: ${open.name}" else "Open a chat in WhatsApp",
                size() + 1f, if (open != null) GREEN_DARK else MUTED, true))
            head.addView(text(if (prefs.autoSendScreen)
                "Send mode: Automatic  -  SINNO writes and sends the reply"
            else
                "Send mode: Manual  -  SINNO writes the reply; you tap Send",
                size() - 2f, MUTED, false))
        }
        SleepSchedule.statusLine(prefs)?.let { line ->
            head.addView(text(line, size() - 1f, if (SleepSchedule.isSleeping(prefs)) RED else MUTED, true)
                .apply { setPadding(0, dp(6), 0, 0) })
        }
        quickStatus?.let { head.addView(text(it, size() - 1f, INK, false).apply { setPadding(0, dp(6), 0, 0) }) }
        addPostCheckViews(head)
        b.addView(head)

        if (prefs.quickAction("reply")) {
            val chatOpen = open != null
            val replyRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(6), 0, 0) }
            }
            val reply = pill(if (quickBusy) "Writing…" else "🤖  SINNO, reply to this chat", true) {
                if (open != null) screenReply(courseOnly = false)
            }
            reply.isEnabled = chatOpen && !quickBusy
            reply.isClickable = chatOpen && !quickBusy
            reply.alpha = if (chatOpen) 1f else 0.4f
            reply.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, dp(4), 0) }
            InfoMode.mark(reply, "reply")
            replyRow.addView(reply)
            val smGear = tinyGear("Send mode") { sendModeOpen = !sendModeOpen; renderBody() }
            InfoMode.mark(smGear, "send_mode")
            replyRow.addView(smGear)
            b.addView(replyRow)
            if (!chatOpen) b.addView(text("Open a chat to use this", size() - 2f, MUTED, false)
                .apply { setPadding(dp(4), dp(2), 0, dp(4)) })
            if (sendModeOpen) b.addView(sendModePicker())
        }
        if (prefs.quickAction("course")) b.addView(withTinyGear(
            pill("🔗  Send course link", false) { if (open != null) screenReply(courseOnly = true) }.also {
                val on = open != null
                it.isEnabled = on; it.isClickable = on; it.alpha = if (on) 1f else 0.4f
                InfoMode.mark(it, "course")
            }, "Send mode", gearHelp = "send_mode") { sendModeOpen = !sendModeOpen; renderBody() })
        if (prefs.quickAction("pause")) {
            val mins = PauseLen.minutesNow(prefs)
            val pauseBtn = pill("⏸  " + PauseLen.buttonLabel(prefs), false) {
                    val name = openChatName() ?: return@pill toast("Open a chat in WhatsApp first")
                    svc.pauseByName(name, mins)
                    quickStatus = "AI paused ${PauseLen.label(prefs.pauseChatMinutes)} for $name"
                    renderBody()
                }
            InfoMode.mark(pauseBtn, "pause")
            b.addView(withTinyGear(pauseBtn, "Pause length", gearHelp = "pause_gear") { pauseGearOpen = !pauseGearOpen; renderBody() })
            if (pauseGearOpen) b.addView(pausePicker())
        }
        if (SleepSchedule.overrideActive(prefs)) {
            val wake = pill("☀  Wake now", false) {
                prefs.sleepOverrideUntil = 0L
                sleepNowOpen = false
                setPanelFocusable(false)
                toast("Woken – the one-off sleep is cleared")
                renderBody()
            }
            InfoMode.mark(wake, "wake_now")
            b.addView(wake)
        } else {
            val slp = pill("😴  Sleep now until…", false) {
                sleepNowOpen = !sleepNowOpen
                setPanelFocusable(sleepNowOpen)
                renderBody()
            }
            InfoMode.mark(slp, "sleep_now")
            b.addView(slp)
        }
        if (sleepNowOpen && !SleepSchedule.overrideActive(prefs)) b.addView(sleepNowPicker())
        b.addView(withTinyGear(
            text(SleepSchedule.statusLine(prefs) ?: "Sleep schedule is off",
                size() - 1f, if (SleepSchedule.isSleeping(prefs)) RED else MUTED, SleepSchedule.isSleeping(prefs)),
            "Sleep schedule", gearHelp = "sleep_gear") { sleepGearOpen = !sleepGearOpen; renderBody() })
        if (sleepGearOpen) b.addView(sleepPicker())
        if (prefs.quickAction("officer")) {
            val offBtn = pill("🧑‍💼  Send to Officer list", false) {
                val chat = WaAccessibilityService.instance?.readOpenChat()
                val name = chat?.name ?: openChatName() ?: return@pill toast("Open a chat in WhatsApp first")
                val pkg = chat?.pkg ?: WaListenerService.WAB
                val q = chat?.messages?.lastOrNull { !it.first }?.second ?: ""
                store.noteOfficer(store.keyForName(name, pkg), name, pkg, q, "Marked by you from the floating icon")
                quickStatus = "$name added to Officer to respond"; renderBody()
            }
            InfoMode.mark(offBtn, "officer_send")
            b.addView(offBtn)
        }
        // Check WhatsApp group
        val groupBtn = pill(if (groupCheck?.running == true) "👥  Checking group…" else "👥  Check WhatsApp group", false) {
                startGroupCheck()
            }
        InfoMode.mark(groupBtn, "group_check")
        b.addView(withTinyGear(groupBtn, "Group check options", gearHelp = "group_gear") {
            groupGearOpen = !groupGearOpen; setPanelFocusable(groupGearOpen); renderBody()
        })
        if (groupGearOpen) b.addView(groupPicker())
        groupProgress?.let { b.addView(text(it, size() - 1f, INK, false).apply { setPadding(0, dp(6), 0, 0) }) }
        if (groupCheck?.running == true) b.addView(pill("■  Stop", false) { groupCheck?.requestStop(); groupProgress = "Stopping…" ; renderBody() })
        groupReport?.let { rep ->
            b.addView(text(rep, size() - 2f, INK, false).apply { setPadding(0, dp(8), 0, 0) })
            b.addView(pill("Share report", false) { shareText("Group check report", rep) })
        }
        if (prefs.quickAction("toggle")) {
            val box = card()
            val sw = Switch(ctx).apply {
                text = "Auto-reply"
                isChecked = prefs.enabled
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size())
                typeface = Typeface.DEFAULT_BOLD
                setOnCheckedChangeListener { _, on -> prefs.enabled = on; toast(if (on) "Auto-reply ON" else "Auto-reply OFF") }
            }
            InfoMode.mark(sw, "auto_reply")
            box.addView(withTinyGear(sw, "Auto-reply options", gearHelp = "auto_reply_gear") { SettingsActivity.open(svc, "chats") })
            b.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(0, dp(8), 0, 0) })
        }
    }

    // [P011b] Small menu beside the reply button: Manual (write only) or Automatic (also tap Send)
    private fun radioCard(title: String, sub: String, selected: Boolean, help: String, onPick: () -> Unit): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(if (selected) GREEN_LIGHT else Color.WHITE)
                cornerRadius = dp(10).toFloat()
                if (selected) setStroke(dp(1), GREEN)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
            addView(text((if (selected) "●  " else "○  ") + title + (if (selected) "  (selected)" else ""),
                size(), if (selected) GREEN_DARK else INK, true))
            addView(text(sub, size() - 2f, MUTED, false))
            setOnClickListener { onPick() }
        }
        InfoMode.mark(row, help)
        return row
    }

    private fun sendModePicker(): LinearLayout {
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val box = card()
        box.addView(section("Send mode", GREEN_DARK))
        box.addView(text("Used when you tap SINNO, reply to this chat.", size() - 2f, MUTED, false))
        InfoMode.mark(box, "send_mode")
        listOf(
            false to ("Manual" to "SINNO drafts the reply; you review it and tap Send yourself."),
            true to ("Automatic" to "SINNO sends the reply to the customer directly, with no extra tap.")
        ).forEach { (auto, labels) ->
            val on = prefs.autoSendScreen == auto
            val help = "send_mode"
            box.addView(radioCard(labels.first, labels.second, on, help) {
                prefs.autoSendScreen = auto
                toast(if (auto) "Send mode: Automatic" else "Send mode: Manual")
                renderBody()
            })
        }
        wrap.addView(box)

        val after = card()
        after.addView(section("After replying: check WhatsApp group", GREEN_DARK))
        after.addView(text("Used after a reply is actually sent, to see whether this person is already in a SINNOVATE WhatsApp group. SINNO never adds them unless you tap Add.",
            size() - 2f, MUTED, false))
        InfoMode.mark(after, "post_reply_group")
        listOf(
            "off" to ("Off" to "Do not check after a reply."),
            "manual" to ("Manual" to "After the reply is sent, a Check group button appears; tap it to check."),
            "auto" to ("Automatic" to "After the reply is sent, SINNO checks by itself.")
        ).forEach { (id, labels) ->
            val on = prefs.postReplyGroupCheck == id
            after.addView(radioCard(labels.first, labels.second, on, "post_reply_$id") {
                prefs.postReplyGroupCheck = id
                toast(when (id) {
                    "auto" -> "After replying: check automatically"
                    "off" -> "After replying: do not check"
                    else -> "After replying: show a Check group button"
                })
                renderBody()
            })
        }
        wrap.addView(after)
        return wrap
    }

    private fun addPostCheckViews(head: LinearLayout) {
        val phase = postCheckPhase ?: return
        val pad = { v: android.widget.TextView -> v.apply { setPadding(0, dp(6), 0, 0) } }
        when (phase) {
            "waiting_send" -> head.addView(pad(text(postCheckNote ?: "Waiting for you to tap Send…", size() - 2f, MUTED, false)))
            "offer" -> {
                head.addView(pad(text(postCheckNote ?: "Reply sent. Check whether this person is in a SINNOVATE group.",
                    size() - 2f, MUTED, false)))
                val btn = pill("Check group", true) { runPostReplyCheck(add = false) }
                InfoMode.mark(btn, "post_reply_check")
                head.addView(btn)
            }
            "checking" -> head.addView(pad(text(postCheckNote ?: "Checking WhatsApp group…", size() - 1f, INK, true)))
            "joined" -> {
                val note = postCheckNote ?: "Already in a SINNOVATE group"
                head.addView(pad(text("✓  $note", size() - 1f, GREEN, true)))
            }
            "not_found" -> {
                head.addView(pad(text(postCheckNote ?: "Not in a SINNOVATE group", size() - 1f, INK, true)))
                val g = prefs.groupCheckName
                val add = pill("Add to $g", true) { runPostReplyCheck(add = true) }
                InfoMode.mark(add, "post_reply_add")
                head.addView(add)
            }
            "failed" -> head.addView(pad(text(postCheckNote ?: "failed: check", size() - 1f, RED, false)))
        }
    }

    private fun clearPostCheckWatch() {
        postCheckWatch?.let { main.removeCallbacks(it) }
        postCheckWatch = null
    }

    private fun rememberPostCheckChat(name: String, pkg: String, text: String) {
        postCheckName = name
        postCheckPkg = pkg
        postCheckText = text
        val fromStore = store.waiting().firstOrNull { it.name.equals(name, true) }
            ?: store.allPeople().firstOrNull { it.name.equals(name, true) }
        postCheckNumber = fromStore?.number ?: WaOpen.numberFromName(name)
    }

    private fun skipPostReplyReason(name: String, pkg: String): String? {
        if (InfoMode.on) return "info"
        SleepSchedule.skipNote(prefs)?.let { return "sleep" }
        val a11y = WaAccessibilityService.instance
        if (a11y?.isLikelyGroupChat() == true) return "group"
        val fromStore = store.waiting().firstOrNull { it.name.equals(name, true) }
            ?: store.allPeople().firstOrNull { it.name.equals(name, true) }
        if (fromStore?.group == true) return "group"
        val number = fromStore?.number ?: WaOpen.numberFromName(name)
        if (store.isJoinedAny(number, name) || store.isJoined(prefs.groupCheckName, number, name)) return "joined"
        if (groupCheck?.running == true) return "busy"
        return null
    }

    private fun onReplyActuallySent(name: String, pkg: String, text: String) {
        clearPostCheckWatch()
        rememberPostCheckChat(name, pkg, text)
        val mode = prefs.postReplyGroupCheck
        if (mode == "off") return
        when (val skip = skipPostReplyReason(name, pkg)) {
            "joined" -> {
                val g = store.joinedGroupName(postCheckNumber, name, prefs.groupCheckName)
                    ?: prefs.groupCheckName
                postCheckPhase = "joined"
                postCheckNote = "Already in $g"
                // already rendered by caller sometimes; safe to leave for next render
            }
            "sleep", "group", "info", "busy" -> {
                postCheckPhase = null
                postCheckNote = null
            }
            else -> {
                if (mode == "manual") {
                    postCheckPhase = "offer"
                    postCheckNote = "Reply sent. Check whether this person is in a SINNOVATE group."
                } else {
                    postCheckPhase = "checking"
                    postCheckNote = "Checking WhatsApp group…"
                    val r = Runnable { runPostReplyCheck(add = false) }
                    postCheckWatch = r
                    main.postDelayed(r, 2500)
                }
            }
        }
    }

    private fun beginWatchManualSend(name: String, pkg: String, text: String, key: String) {
        clearPostCheckWatch()
        rememberPostCheckChat(name, pkg, text)
        if (prefs.postReplyGroupCheck == "off") return
        postCheckPhase = "waiting_send"
        postCheckNote = "Waiting for you to tap Send…"
        val started = System.currentTimeMillis()
        val r = object : Runnable {
            override fun run() {
                if (System.currentTimeMillis() - started > 5 * 60_000L) {
                    postCheckPhase = null
                    postCheckNote = null
                    postCheckWatch = null
                    renderBody()
                    return
                }
                val a11y = WaAccessibilityService.instance
                val chat = a11y?.readOpenChat()
                if (chat != null && chat.name.equals(name, true)) {
                    val lastOut = chat.messages.lastOrNull { it.first }?.second?.trim()
                    val entry = a11y.entryText()?.trim() ?: ""
                    val sent = lastOut != null && outgoingLooksSent(lastOut, text) && entry != text.trim()
                    if (sent) {
                        store.add(key, "assistant", text, prefs.historySize)
                        store.answeredByName(name)
                        store.log(name, "OUT", "[open chat] $text")
                        svc.markSentByName(name)
                        postCheckWatch = null
                        onReplyActuallySent(name, pkg, text)
                        renderBody()
                        return
                    }
                }
                main.postDelayed(this, 400)
            }
        }
        postCheckWatch = r
        main.postDelayed(r, 500)
    }

    private fun outgoingLooksSent(visible: String, drafted: String): Boolean {
        val a = visible.trim()
        val b = drafted.trim()
        if (a == b) return true
        if (a.endsWith(b) || b.endsWith(a)) return true
        return a.length > 20 && b.contains(a)
    }

    private fun runPostReplyCheck(add: Boolean) {
        clearPostCheckWatch()
        val name = postCheckName ?: return
        val pkg = postCheckPkg ?: ""
        if (InfoMode.on) return
        val skip = skipPostReplyReason(name, pkg)
        if (skip == "sleep") {
            postCheckPhase = "failed"
            postCheckNote = SleepSchedule.skipNote(prefs) ?: "Sleeping – check skipped"
            renderBody()
            return
        }
        if (skip == "group") {
            postCheckPhase = "failed"
            postCheckNote = "This looks like a group chat – the check is only for 1-to-1 chats."
            renderBody()
            return
        }
        if (skip == "joined" && !add) {
            val g = store.joinedGroupName(postCheckNumber, name, prefs.groupCheckName) ?: prefs.groupCheckName
            postCheckPhase = "joined"
            postCheckNote = "Already in $g"
            renderBody()
            return
        }
        if (groupCheck?.running == true) {
            postCheckPhase = "failed"
            postCheckNote = "failed: a group check is already running"
            renderBody()
            return
        }
        postCheckPhase = "checking"
        postCheckNote = if (add) "Adding to ${prefs.groupCheckName}…" else "Checking WhatsApp group…"
        renderBody()
        val run = GroupCheck(svc, prefs, store, onProgress = { }, onDone = { })
        groupCheck = run
        run.startOne(name, postCheckNumber, pkg, checkOnly = !add, alreadyOpen = true) { row ->
            groupCheck = null
            when (row.outcome) {
                "already in group" -> {
                    val g = row.detail.ifBlank { prefs.groupCheckName }
                    postCheckPhase = "joined"
                    postCheckNote = "Already in $g"
                }
                "not in group" -> {
                    postCheckPhase = "not_found"
                    postCheckNote = "Not in a SINNOVATE group"
                }
                "added" -> {
                    postCheckPhase = "joined"
                    postCheckNote = "Added to ${prefs.groupCheckName}"
                }
                "invite sent" -> {
                    postCheckPhase = "joined"
                    postCheckNote = "Invite sent for ${prefs.groupCheckName}" +
                        if (row.detail.isNotBlank()) " (${row.detail})" else ""
                }
                else -> {
                    postCheckPhase = "failed"
                    val d = row.detail.ifBlank { row.outcome }
                    postCheckNote = if (d.startsWith("failed")) d else "failed: $d"
                }
            }
            renderBody()
        }
    }

    private fun openChatName(): String? =
        WaAccessibilityService.instance?.readOpenChat()?.name ?: svc.lastChat()?.second

    // [P012] AI reply (or course link) for the open chat → typed into WhatsApp → sent if allowed
    private fun screenReply(courseOnly: Boolean) {
        if (quickBusy) return
        val a11y = WaAccessibilityService.instance ?: return toast("Turn on SINNO accessibility first")
        val chat = a11y.readOpenChat() ?: return toast("Open a chat in WhatsApp first")
        if (prefs.apiKey(prefs.provider).isBlank()) return toast("Add an API key in Settings first")
        var hist = chat.messages.map { AiClient.Msg(if (it.first) "assistant" else "user", it.second) }
        if (hist.none { it.role == "user" }) {
            hist = store.history(store.keyForName(chat.name, chat.pkg))
            if (hist.isEmpty()) return toast("No customer message visible – scroll to the latest messages")
        }
        quickBusy = true
        val sleepNote = SleepSchedule.skipNote(prefs)
        quickStatus = if (sleepNote != null)
            "$sleepNote – you tapped reply, so SINNO will still write for ${chat.name}."
        else "SINNO is writing for ${chat.name}…"
        renderBody()
        io.execute {
            try {
                CourseData.refreshIfStale(prefs)
                val system = AiClient.systemFor(prefs, chat.name, false, hist) + if (courseOnly)
                    "\nTASK NOW: reply with one or two short sentences and the single most relevant course link " +
                    "from the knowledge base (the course the customer asks about or the advert they came from)." else ""
                val (_, raw) = AiClient.askWithFallback(prefs, system, hist)
                val (text, officer) = AiClient.splitOfficer(raw)
                main.post {
                    val key = store.keyForName(chat.name, chat.pkg)
                    if (officer) store.noteOfficer(key, chat.name, chat.pkg,
                        chat.messages.lastOrNull { !it.first }?.second ?: "", text)
                    if (prefs.autoSendScreen) svc.markSentByName(chat.name)
                    a11y.fillAndSend(text, prefs.autoSendScreen) { msg ->
                        quickBusy = false
                        quickStatus = "$msg: $text"
                        if (msg == "Sent") {
                            store.add(key, "assistant", text, prefs.historySize)
                            store.answeredByName(chat.name)
                            store.log(chat.name, "OUT", "[open chat] $text")
                            onReplyActuallySent(chat.name, chat.pkg, text)
                        } else if (!prefs.autoSendScreen && msg.startsWith("Reply written")) {
                            beginWatchManualSend(chat.name, chat.pkg, text, key)
                        }
                        renderBody()
                    }
                }
            } catch (e: Exception) {
                main.post { quickBusy = false; quickStatus = "AI failed: ${e.message}"; renderBody() }
            }
        }
    }

    // [P013] Gear: everything that used to be on the panel, plus quick-action settings
    private fun renderGear(b: LinearLayout) {
        b.addView(pill("‹  Back to tabs", false) { gearOpen = false; rebuildPanel() })
        val sizeCard = card()
        sizeCard.addView(section("Text size", GREEN_DARK))
        sizeCard.addView(text("Makes the text in this panel larger or smaller. Tick Save size to keep it after a restart.",
            size() - 2f, MUTED, false))
        val sizeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sizeLabel = text("Text size", size() - 1f, MUTED, false)
        InfoMode.mark(sizeLabel, "text_size")
        sizeRow.addView(sizeLabel)
        val smaller = iconBtn("▼", "Smaller", GREEN_DARK) { changeSize(-1f) }
        val bigger = iconBtn("▲", "Bigger", GREEN_DARK) { changeSize(1f) }
        InfoMode.mark(smaller, "text_size"); InfoMode.mark(bigger, "text_size")
        sizeRow.addView(smaller)
        sizeRow.addView(text(size().toInt().toString(), size(), INK, true))
        sizeRow.addView(bigger)
        sizeCard.addView(sizeRow)
        val saveSize = CheckBox(ctx).apply {
            text = "Save size"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            isChecked = prefs.savePanelSize
            setOnCheckedChangeListener { _, on -> prefs.savePanelSize = on; if (on) prefs.panelTextSize = size() }
        }
        InfoMode.mark(saveSize, "save_size")
        sizeCard.addView(saveSize)
        sizeCard.addView(pill("Reset size to 16", false) {
            sessionSize = 16f
            if (prefs.savePanelSize) prefs.panelTextSize = 16f
            rebuildPanel()
        }.also { InfoMode.mark(it, "text_size_gear") })
        b.addView(sizeCard)
        val upd = card()
        upd.addView(section("App updates", GREEN_DARK))
        upd.addView(text("Installed: SINNO MESSENGER " + Updater.installedVersion(svc), size() - 1f, INK, false))
        updateStatus?.let { msg ->
            upd.addView(text(msg, size() - 1f, if (msg.startsWith("Could not")) RED else MUTED, false)
                .apply { setPadding(0, dp(4), 0, 0) })
        }
        upd.addView(pill(if (updateBusy) "Checking…" else "Check for updates", true) { checkForUpdates() })
        b.addView(upd)
        val fl = card()
        fl.addView(section("Floating icon", GREEN_DARK))
        fl.addView(text("Show on all apps (default), or only while WhatsApp is open.", size() - 2f, MUTED, false))
        listOf("all" to "Show on all apps", "whatsapp" to "WhatsApp only").forEach { (id, label) ->
            val on = prefs.bubbleMode == id
            fl.addView(pill((if (on) "●  " else "○  ") + label, on) {
                prefs.bubbleMode = id
                renderBody()
            })
        }
        val over = canOverlay(svc)
        fl.addView(text((if (over) "✔" else "✖") + " Display over other apps", size() - 1f, if (over) GREEN else RED, true)
            .apply { setPadding(0, dp(6), 0, 0) })
        if (!over) {
            fl.addView(text("This permission is needed to show the icon over other apps. Nothing is drawn until you allow it.", size() - 2f, RED, false))
            fl.addView(pill("Allow display over other apps", true) { openOverlaySettings() })
        }
        if (prefs.bubbleMode == "whatsapp") {
            val usage = hasUsageAccess(svc)
            fl.addView(text((if (usage) "✔" else "✖") + " Usage access (to know when WhatsApp is open)", size() - 1f, if (usage) GREEN else RED, true)
                .apply { setPadding(0, dp(6), 0, 0) })
            if (!usage) fl.addView(pill("Allow usage access", true) { openUsageSettings() })
        }
        fl.addView(Switch(ctx).apply {
            text = "Also on lock screen"
            isChecked = prefs.bubbleLockScreen
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            setOnCheckedChangeListener { _, on ->
                prefs.bubbleLockScreen = on
                if (on && !LockNotify.canNotify(svc)) {
                    toast("Allow notifications so the lock-screen controls can appear")
                    LockNotify.openNotificationSettings(svc)
                }
                LockNotify.sync(svc)
                renderBody()
            }
        })
        fl.addView(text("Android will not draw the floating icon over the lock screen. When this is on, a notification on the lock screen opens a SINNO panel there (status, pause, sleep, auto-reply). Anyone holding the phone could pause or wake the AI. Customer messages are never shown on the lock screen.",
            size() - 2f, MUTED, false))
        if (prefs.bubbleLockScreen && !LockNotify.canNotify(svc)) {
            fl.addView(text("✖ Notifications are off — the lock-screen controls cannot appear.", size() - 1f, RED, true))
            fl.addView(pill("Allow notifications", true) { LockNotify.openNotificationSettings(svc) })
        }
        b.addView(fl)
        val qs = card()
        qs.addView(section("Quick actions settings", GREEN_DARK))
        qs.addView(Switch(ctx).apply {
            text = "Automatic send (tap WhatsApp's Send after writing)"
            isChecked = prefs.autoSendScreen
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size())
            setOnCheckedChangeListener { _, on -> prefs.autoSendScreen = on; if (body != null && !gearOpen) renderBody() }
        })
        qs.addView(text("Show these quick actions:", size() - 1f, MUTED, false).apply { setPadding(0, dp(6), 0, 0) })
        listOf("reply" to "SINNO, reply to this chat", "course" to "Send course link", "pause" to "Pause AI for this chat",
            "officer" to "Send to Officer list", "toggle" to "Auto-reply ON/OFF").forEach { (id, label) ->
            qs.addView(CheckBox(ctx).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size())
                isChecked = prefs.quickAction(id)
                setOnCheckedChangeListener { _, on -> prefs.setQuickAction(id, on) }
            })
        }
        val on = WaAccessibilityService.instance != null
        qs.addView(text((if (on) "✔" else "✖") + " SINNO accessibility (reply to open chat)", size() - 1f,
            if (on) GREEN else RED, true).apply { setPadding(0, dp(6), 0, 0) })
        if (!on) qs.addView(pill("Turn on accessibility", true) {
            svc.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
        b.addView(qs)
        renderOld(b)
    }

    // [P013b] Same check as Settings: Updater.fetchLatest(). If nothing is newer, say so here.
    // If a newer APK exists, open Settings so its existing Update / permission dialogs can run
    // (AlertDialog and the installer confirm need an Activity, not this overlay).
    private fun checkForUpdates() {
        if (updateBusy) return
        updateBusy = true
        updateStatus = "Checking…"
        renderBody()
        io.execute {
            try {
                val rel = Updater.fetchLatest()
                val mine = Updater.installedVersion(svc)
                main.post {
                    updateBusy = false
                    if (Updater.versionNumber(rel.version) <= Updater.versionNumber(mine)) {
                        updateStatus = "You're on the latest version ($mine)"
                        toast(updateStatus!!)
                    } else {
                        updateStatus = "New version available: ${rel.version}"
                        toast(updateStatus!!)
                        SettingsActivity.launchCheck(svc)
                    }
                    renderBody()
                }
            } catch (e: Exception) {
                main.post {
                    updateBusy = false
                    updateStatus = "Could not check: ${e.message}"
                    toast(updateStatus!!)
                    renderBody()
                }
            }
        }
    }

    private fun listOptionsCard(): LinearLayout {
        val box = card()
        box.addView(section("List options", GREEN_DARK))
        val conf = Switch(ctx).apply {
            text = "Confirm before clearing"
            isChecked = prefs.confirmClear
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            setOnCheckedChangeListener { _, on -> prefs.confirmClear = on }
        }
        InfoMode.mark(conf, "confirm_clear")
        box.addView(conf)
        box.addView(text("Keep answered chats", size() - 2f, MUTED, false).apply { setPadding(0, dp(6), 0, 0) })
        listOf(24 to "24 hours", 0 to "Until cleared").forEach { (h, label) ->
            val on = prefs.keepAnsweredHours == h
            val b = pill((if (on) "●  " else "○  ") + label, on) {
                prefs.keepAnsweredHours = h
                renderBody()
            }
            InfoMode.mark(b, "keep_answered")
            box.addView(b)
        }
        box.addView(text("A green ✓ chat stays on the list until you clear it, or for 24 hours if you chose that. A new message from the customer turns it red and moves it to the top.",
            size() - 2f, MUTED, false))
        return box
    }

    // Status on the left (red ✖ / green ✓), Clear on the right; left-swipe reveals Delete
    private fun swipeClearRow(
        unanswered: Boolean, title: String, sub: String, onOpen: () -> Unit, onClear: () -> Unit
    ): View {
        val front = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            setBackgroundColor(Color.WHITE)
        }
        val status = TextView(ctx).apply {
            text = if (unanswered) "✖" else "✓"
            setTextColor(if (unanswered) RED else GREEN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() + 2f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            width = dp(28)
            contentDescription = if (unanswered) "Not answered" else "Already answered"
        }
        InfoMode.mark(status, if (unanswered) "status_unanswered" else "status_answered")
        front.addView(status)
        front.addView(row(title, sub, onOpen), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val clear = TextView(ctx).apply {
            text = "Clear"
            setTextColor(GREEN_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 2f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(10), dp(8), dp(10))
        }
        ConfirmClear.bind(clear, prefs, "Clear", overlayHint = true) { onClear() }
        front.addView(clear)
        val swipe = SwipeRevealRow(ctx)
        swipe.setFront(front)
        swipe.onOpenChat = onOpen
        swipe.canSwipe = { !InfoMode.on }
        var armed = false
        var revert: Runnable? = null
        swipe.setOnDelete {
            if (!prefs.confirmClear) {
                onClear()
                toast("Cleared")
            } else if (!armed) {
                armed = true
                toast("Tap Delete again to clear")
                revert?.let { swipe.removeCallbacks(it) }
                val r = Runnable { armed = false }
                revert = r
                swipe.postDelayed(r, 3000)
            } else {
                armed = false
                onClear()
                toast("Cleared")
            }
        }
        return swipe
    }

    private fun imgBtn(icon: Int, desc: String, active: Boolean, onClick: () -> Unit) = ImageView(ctx).apply {
        setImageResource(icon)
        setColorFilter(Color.WHITE)
        contentDescription = desc
        setPadding(dp(9), dp(8), dp(9), dp(8))
        if (active) background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(8).toFloat() }
        layoutParams = LinearLayout.LayoutParams(dp(42), dp(40))
        setOnClickListener { onClick() }
    }

    // [P006] The earlier panel contents (ver004), now shown under the gear
    private fun renderOld(b: LinearLayout) {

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
            btns.addView(pill("⏸ " + PauseLen.buttonLabel(prefs), false) {
                val m = PauseLen.minutesNow(prefs)
                svc.pauseChat(last.first, m); toast("AI paused ${PauseLen.label(prefs.pauseChatMinutes)} for ${last.second}")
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
        SleepSchedule.skipNote(prefs)?.let { toast("$it – you asked for a draft, so SINNO will still write.") }
        draftBusy = true; draftText = null; renderBody()
        io.execute {
            val result = try {
                CourseData.refreshIfStale(prefs)
                val hist = store.history(chatKey)
                val (_, raw) = AiClient.askWithFallback(prefs, AiClient.systemFor(prefs, name, false, hist), hist)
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


    // ver009: compact unobtrusive gear (same icon, size and tint everywhere)
    private fun tinyGear(desc: String, onClick: () -> Unit) = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_gear)
        setColorFilter(GREEN_DARK)
        contentDescription = desc
        alpha = 0.85f
        setPadding(dp(7), dp(7), dp(7), dp(7))
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        setOnClickListener { onClick() }
    }

    private fun withTinyGear(control: View, desc: String, gearHelp: String? = null, onGear: () -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
            addView(control, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, dp(4), 0) })
            val g = tinyGear(desc, onGear)
            if (gearHelp != null) InfoMode.mark(g, gearHelp)
            addView(g)
        }

    private fun setPanelFocusable(on: Boolean) {
        val lp = panelParams ?: return
        val v = panelView ?: return
        lp.flags = if (on) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                   else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        safeUpdate(v, lp)
    }

    private fun shareText(title: String, body: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        svc.startActivity(Intent.createChooser(i, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // Pause length: 15m, 30m, 1h, 2h, 4h, until tomorrow, or a custom number
    private fun pausePicker(): LinearLayout {
        val box = card()
        box.addView(section("Pause length", GREEN_DARK))
        box.addView(text("Used when you tap Pause AI. Current: " + PauseLen.label(prefs.pauseChatMinutes), size() - 2f, MUTED, false))
        val picks = listOf(15 to "15 min", 30 to "30 min", 60 to "1 h", 120 to "2 h", 240 to "4 h", -1 to "Until tomorrow")
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        picks.forEach { (v, label) ->
            row.addView(chip(label, prefs.pauseChatMinutes == v) {
                prefs.pauseChatMinutes = v; pauseGearOpen = false; toast("Pause length: " + PauseLen.label(v)); renderBody()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), dp(6), dp(2), 0) })
        }
        // chips in a wrap – six in one row is tight; use two rows
        box.removeView(row)
        listOf(picks.take(3), picks.drop(3)).forEach { line ->
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            line.forEach { (v, label) ->
                r.addView(chip(label, prefs.pauseChatMinutes == v) {
                    prefs.pauseChatMinutes = v; pauseGearOpen = false; toast("Pause length: " + PauseLen.label(v)); renderBody()
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), dp(6), dp(2), 0) })
            }
            box.addView(r)
        }
        val custom = EditText(ctx).apply {
            hint = "Custom: 90 or 2h"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        box.addView(custom)
        box.addView(pill("Save custom length", false) {
            val raw = custom.text.toString().trim().lowercase()
            val parsed = when {
                raw.endsWith("h") -> raw.dropLast(1).trim().toIntOrNull()?.times(60)
                raw.endsWith("m") -> raw.dropLast(1).trim().toIntOrNull()
                else -> raw.toIntOrNull()
            }
            if (parsed == null || parsed < 1) { toast("Enter minutes, or hours like 2h"); return@pill }
            prefs.pauseChatMinutes = parsed
            pauseGearOpen = false
            toast("Pause length: " + PauseLen.label(parsed))
            setPanelFocusable(false)
            renderBody()
        })
        return box
    }

    private fun startGroupCheck() {
        if (groupCheck?.running == true) return
        SleepSchedule.skipNote(prefs)?.let { note ->
            toast(note)
            groupProgress = note
            renderBody()
            return
        }
        if (WaAccessibilityService.instance == null) { toast("Turn on SINNO accessibility first"); return }
        if (prefs.groupInviteOnFail && !prefs.groupCheckOnly && prefs.groupInviteLink.isBlank()) {
            groupGearOpen = true
            setPanelFocusable(true)
            toast("Set the invite link (or turn off send-invite-on-fail)")
            renderBody()
            return
        }
        groupReport = null
        groupProgress = "Starting…"
        val run = GroupCheck(svc, prefs, store,
            onProgress = { groupProgress = it; renderBody() },
            onDone = { groupProgress = "Finished"; groupReport = it; groupCheck = null; setPanelFocusable(false); renderBody() }
        )
        groupCheck = run
        renderBody()
        run.start()
    }

    private fun groupPicker(): LinearLayout {
        val box = card()
        box.addView(section("Check WhatsApp group", GREEN_DARK))
        box.addView(text("Opens each person's chat and contact info; if a SINNOVATE group is already under Groups in common they are marked Joined, otherwise Add to groups is used with the default group below, falling back to the invite link if adding is blocked. Adding many people quickly can lead WhatsApp to restrict the account; the delay is there to lower that risk.", size() - 2f, MUTED, false))
        // Default group: preset 2 (default), preset 1, or a custom typed name
        box.addView(text("Default group", size() - 1f, INK, true).apply { setPadding(0, dp(6), 0, 0) })
        val cur = prefs.groupCheckName
        val isG2 = GroupFlow.norm(cur) == GroupFlow.norm(GroupFlow.GROUP_2)
        val isG1 = GroupFlow.norm(cur) == GroupFlow.norm(GroupFlow.GROUP_1)
        val rb2 = android.widget.RadioButton(ctx).apply { text = GroupFlow.GROUP_2 + "  (default)"; id = View.generateViewId(); isChecked = isG2; setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f) }
        val rb1 = android.widget.RadioButton(ctx).apply { text = GroupFlow.GROUP_1; id = View.generateViewId(); isChecked = isG1; setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f) }
        val rbC = android.widget.RadioButton(ctx).apply { text = "Custom name"; id = View.generateViewId(); isChecked = !isG1 && !isG2; setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f) }
        val radios = android.widget.RadioGroup(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(rb2); addView(rb1); addView(rbC)
        }
        box.addView(radios)
        val name = EditText(ctx).apply {
            hint = "Custom group name (exact, as shown in WhatsApp)"
            setText(if (!isG1 && !isG2) cur else "")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            isEnabled = rbC.isChecked
        }
        radios.setOnCheckedChangeListener { _, _ -> name.isEnabled = rbC.isChecked }
        box.addView(name)
        box.addView(text("The name must match the group's row in WhatsApp's Add to groups list exactly. My status is never selected.", size() - 2f, MUTED, false))
        val link = EditText(ctx).apply {
            hint = "Group invite link"
            setText(prefs.groupInviteLink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        box.addView(link)
        val tpl = EditText(ctx).apply {
            hint = "Invite message ({name} {link})"
            setText(prefs.groupInviteTemplate)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        }
        box.addView(tpl)
        val dmin = EditText(ctx).apply {
            hint = "Delay min (s)"
            setText(prefs.groupDelayMin.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
        }
        val dmax = EditText(ctx).apply {
            hint = "Delay max (s)"
            setText(prefs.groupDelayMax.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
        }
        val delays = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        delays.addView(dmin, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) })
        delays.addView(dmax, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(text("Delay between contacts (seconds, randomised)", size() - 2f, MUTED, false).apply { setPadding(0, dp(6), 0, 0) })
        box.addView(delays)
        box.addView(Switch(ctx).apply {
            text = "Check only, don't add"
            isChecked = prefs.groupCheckOnly
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            setOnCheckedChangeListener { _, on -> prefs.groupCheckOnly = on }
        })
        box.addView(Switch(ctx).apply {
            text = "Send invite link if adding fails"
            isChecked = prefs.groupInviteOnFail
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            setOnCheckedChangeListener { _, on -> prefs.groupInviteOnFail = on }
        })
        box.addView(pill("Save group options", true) {
            val chosen = when {
                rb2.isChecked -> GroupFlow.GROUP_2
                rb1.isChecked -> GroupFlow.GROUP_1
                else -> name.text.toString().trim()
            }
            if (chosen.isBlank() || GroupFlow.isStatusRow(chosen)) {
                toast("Type a valid group name (not My status)")
                return@pill
            }
            prefs.groupCheckName = chosen
            prefs.groupInviteLink = link.text.toString()
            prefs.groupInviteTemplate = tpl.text.toString()
            prefs.groupDelayMin = dmin.text.toString().toIntOrNull() ?: 8
            prefs.groupDelayMax = dmax.text.toString().toIntOrNull() ?: 12
            groupGearOpen = false
            setPanelFocusable(false)
            toast("Saved – default group: ${prefs.groupCheckName}")
            renderBody()
        })
        val g = prefs.groupCheckName
        if (g.isNotBlank()) {
            box.addView(text("${store.joinedCount(g)} marked as joined in \"$g\"", size() - 2f, MUTED, false))
            box.addView(pill("Reset joined list", false) { confirmResetJoined(g) })
            box.addView(pill("Reset invited list", false) {
                store.clearInvited(g)
                toast("Invited list cleared for $g")
                renderBody()
            })
        }
        store.lastGroupReport()?.let { box.addView(pill("Show last report", false) { groupReport = it; groupGearOpen = false; renderBody() }) }
        return box
    }

    private fun confirmResetJoined(group: String) {
        val box = card()
        // shown as a toast + two-step: first tap asks, second confirmed via a flag is messy.
        // Use a simple in-panel confirm by setting groupProgress and a one-shot. Simpler: AlertDialog if we can.
        val dlg = android.app.AlertDialog.Builder(ctx)
            .setTitle("Reset joined list?")
            .setMessage("Clear every Joined mark for \"$group\"? The next run will open all of these contacts again.")
            .setPositiveButton("Reset") { _, _ ->
                store.clearJoined(group)
                toast("Joined list cleared for $group")
                renderBody()
            }
            .setNegativeButton("Cancel", null)
            .create()
        dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dlg.show()
    }


    private fun startSleepUntil(until: Long, how: String) {
        if (until <= System.currentTimeMillis()) {
            toast("Pick a time later than now")
            return
        }
        prefs.sleepOverrideUntil = until
        sleepNowOpen = false
        setPanelFocusable(false)
        toast("$how – ${SleepSchedule.skipNote(prefs) ?: "Sleeping until " + SleepSchedule.clock(until, prefs)}")
        renderBody()
    }

    private fun sleepNowPicker(): LinearLayout {
        val box = card()
        box.addView(section("Sleep now until…", GREEN_DARK))
        box.addView(text("Starts sleep immediately, until the time you pick. The regular schedule (start and end hours) is left as it is. A clock time that has already passed today is taken as tomorrow.",
            size() - 2f, MUTED, false))
        fun chip(label: String, until: () -> Long) {
            box.addView(pill(label, false) { startSleepUntil(until(), label) })
        }
        chip("1 hour") { SleepSchedule.plusHours(1) }
        chip("2 hours") { SleepSchedule.plusHours(2) }
        chip("4 hours") { SleepSchedule.plusHours(4) }
        chip("8 hours") { SleepSchedule.plusHours(8) }
        chip(SleepSchedule.untilChip(5 * 60, prefs)) { SleepSchedule.todayOrTomorrow("05:00") }
        chip(SleepSchedule.untilChip(8 * 60, prefs, tomorrow = true)) { SleepSchedule.tomorrowAt("08:00") }
        box.addView(pill("Pick a time…", false) {
            val now = java.util.Calendar.getInstance()
            val dlg = android.app.TimePickerDialog(ctx, { _, h, m ->
                startSleepUntil(SleepSchedule.todayOrTomorrow(h * 60 + m), SleepSchedule.untilChip(h * 60 + m, prefs))
            }, now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE), SleepSchedule.use24h(prefs))
            dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            dlg.show()
        })
        val typed = EditText(ctx).apply {
            hint = SleepSchedule.typeHint(prefs)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            inputType = InputType.TYPE_CLASS_DATETIME
        }
        box.addView(typed)
        box.addView(pill("Sleep until that time", true) {
            val raw = typed.text.toString().trim()
            val mins = SleepSchedule.parseFlexible(raw)
            if (mins == null) {
                toast(SleepSchedule.typeError(prefs))
                return@pill
            }
            startSleepUntil(SleepSchedule.todayOrTomorrow(mins), SleepSchedule.untilChip(mins, prefs))
        })
        return box
    }

    private fun sleepPicker(): LinearLayout {
        val box = card()
        box.addView(section("Sleep schedule", GREEN_DARK))
        box.addView(text("During these hours the account stays silent: no automatic replies, no typing delays, and no group-check runs. Messages that arrive are left as Waiting and are not replied to when the window ends. Times use this phone's clock.",
            size() - 2f, MUTED, false))
        var startAt = SleepSchedule.minutes(prefs.sleepStart)
        var endAt = SleepSchedule.minutes(prefs.sleepEnd)
        val startBtn = pill(SleepSchedule.startLabel(startAt, prefs), false) {}
        val endBtn = pill(SleepSchedule.endLabel(endAt, prefs), false) {}
        fun relabel() {
            startBtn.text = SleepSchedule.startLabel(startAt, prefs)
            endBtn.text = SleepSchedule.endLabel(endAt, prefs)
        }
        fun pick(initial: Int, set: (Int) -> Unit) {
            val dlg = android.app.TimePickerDialog(ctx, { _, h, m ->
                set(h * 60 + m)
                relabel()
            }, initial / 60, initial % 60, SleepSchedule.use24h(prefs))
            dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            dlg.show()
        }
        startBtn.setOnClickListener { pick(startAt, { startAt = it }) }
        endBtn.setOnClickListener { pick(endAt, { endAt = it }) }
        val on = Switch(ctx).apply {
            text = "Sleep schedule on"
            isChecked = prefs.sleepEnabled
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size())
            typeface = Typeface.DEFAULT_BOLD
        }
        box.addView(on)
        val times = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        times.addView(startBtn)
        times.addView(endBtn)
        box.addView(withTinyGear(times, "Time format", gearHelp = "time_format") {
            SleepSchedule.showFormatChooser(ctx, prefs, overlay = true) { renderBody() }
        })
        box.addView(pill("Save", true) {
            SleepSchedule.confirmLongWindow(ctx, prefs, startAt, endAt, overlay = true) {
                prefs.sleepEnabled = on.isChecked
                prefs.sleepStart = SleepSchedule.format(startAt)
                prefs.sleepEnd = SleepSchedule.format(endAt)
                prefs.sleepUserSet = true
                sleepGearOpen = false
                toast(if (prefs.sleepEnabled)
                    "Sleep ${SleepSchedule.display(startAt, prefs)}–${SleepSchedule.display(endAt, prefs)}" +
                        (SleepSchedule.skipNote(prefs)?.let { " · $it" } ?: "")
                else "Sleep schedule off")
                renderBody()
            }
        })
        return box
    }

    private fun applyInfoChrome() {
        infoBtnView?.let { if (it is TextView) InfoMode.paintInfoButton(it) }
        infoBanner?.visibility = if (InfoMode.on) View.VISIBLE else View.GONE
        panelView?.let { InfoMode.outlineTree(it, InfoMode.on) }
        if (!InfoMode.on) SwipeRevealRow.closeOpen()
    }

    private fun openOverlaySettings() {
        try {
            svc.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + svc.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            toast("Open Settings and allow Display over other apps")
        }
    }

    private fun openUsageSettings() {
        try {
            svc.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            toast("Open Settings and allow Usage access")
        }
    }

    private fun toast(s: String) = Toast.makeText(svc, s, Toast.LENGTH_SHORT).show()
}
