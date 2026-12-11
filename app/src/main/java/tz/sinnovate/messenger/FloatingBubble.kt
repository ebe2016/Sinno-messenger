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
 *               A018: ☰ modules drawer, profile menu, ⋮ window layout, version at the top right, sleep gear on
 *               the top card, reply delay, automatic update prompt, and it steps aside for other windows.
 *               A019/A032: a live Sleeping / Quiet hours / Auto-reply emoji (😴 off, 😊 on) badge in the title bar, and a small
 *               moon on the floating icon while asleep. One title-bar gear holds every setting
 *               (with a search bar and clearly divided sections); the small standalone gears are gone.
 *               A019 also restores the icon once a blocking window is gone, and ignores stale
 *               usage-stats / SystemUI transients that used to hide it for good.
 *               A020: the title-bar gear opens the complete Settings screen in one tap;
 *               window layout (Half/Full/card) lives in Text size & display; the ⋮ button is gone.
 *               A021: drag the icon onto a close target at the bottom to hide it; it stays
 *               hidden until the user opens it again from the app (bubbleOn = false).
 *               A073: extra floating buttons (FloatButtons / FloatButtonsOverlay): synced on every tick for the
 *               screen in front, hidden with the icon; a long press on the icon opens their menu.
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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
import kotlin.math.hypot

class FloatingBubble(
    private val host: Context,
    private val embedded: Boolean = false
) {
    // Overlay is hosted by the listener; the launcher (embedded) looks the instance up live
    private val svc: WaListenerService?
        get() = host as? WaListenerService ?: WaListenerService.instance

    companion object {
        // [P001] Permission checks used by Settings and by the icon itself
        fun canOverlay(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

        const val ACTION_OPEN_FLOATER = "tz.sinnovate.messenger.OPEN_FLOATER"

        // A021: turn the floater on or off (same flag as drag-to-close and the Settings switch)
        fun setUserVisible(ctx: Context, on: Boolean) {
            Prefs(ctx).bubbleOn = on
            val svc = WaListenerService.instance
            if (on) svc?.ensureBubble() else svc?.dismissFloater()
        }

        fun requestOverlayPermission(ctx: Context) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { }
        }

        // A018: while Android's installer is on screen (set by Updater) SINNO keeps its icon away
        @Volatile
        var suppressUntil = 0L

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
        // A066: the blueprint's colours on the new screens: dark teal = primary actions, pale mint = selected, amber = can be fixed
        private const val MINT = 0xFFDDF3EC.toInt()
        private const val AMBER = 0xFFB26A00.toInt()
        private const val AMBER_TEXT = 0xFF8A5200.toInt()
        private const val AMBER_BG = 0xFFFFF4E0.toInt()
        private const val RED = 0xFFD93025.toInt()
        private const val INK = 0xFF1F2933.toInt()
        private const val MUTED = 0xFF66727F.toInt()
    }

    private val ctx = ContextThemeWrapper(host, R.style.AppTheme)
    private val wm = host.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = Prefs(host)
    private val store = ChatStore(host)
    private var embedAct: Activity? = null
    private val main = Handler(Looper.getMainLooper())
    private var inboxSpeech: TextToSpeech? = null
    private var stopInboxSpeech: (() -> Unit)? = null
    private val io = Executors.newSingleThreadExecutor()

    private var running = false
    private var fgPkg: String? = null
    private var lastQuery = 0L
    private var fgPkgAt = 0L
    private var hiddenSince = 0L
    private var screenReceiver: BroadcastReceiver? = null
    private var closeTarget: View? = null
    private var closeTargetLp: WindowManager.LayoutParams? = null
    private var closeCircle: GradientDrawable? = null
    private var closeArmed = false
    @Volatile private var pointerDown = false
    private var pointerDownAt = 0L
    // A026: the icon-cycle middle state uses half screen without changing the saved window-size pref
    @Volatile private var cycleHalf = false
    private var lastIconTapAt = 0L
    private var lastHeadTapAt = 0L
    private var closeVibrated = false
    private var bubbleView: View? = null
    private var badge: TextView? = null
    private var bubbleCircle: ImageView? = null
    private var bubbleMoon: ImageView? = null
    private var statusChip: View? = null
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var body: LinearLayout? = null
    private var gearOpen = false
    private var sendModeOpen = false
    private var quickBusy = false
    private var quickStatus: String? = null
    private var draftText: String? = null
    private var draftBusy = false
    private var updateBusy = false
    private var updateStatus: String? = null
    private var lastOpenChatName: String? = "__unset__"
    private var pauseGearOpen = false

    // A073: the extra floating buttons (own small windows) and their long-press menus; overlay only
    private val extras by lazy {
        FloatButtonsOverlay(ctx, wm, prefs, { b -> runFloatButton(b) }, { b, x, y -> extraMenu(b, x, y) })
    }
    private var extrasGroupName: String? = null     // chat whose group / one-to-one check is cached
    private var extrasGroup = false
    private val launcherPkgs: Set<String> by lazy {
        try {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            @Suppress("DEPRECATION")
            host.packageManager.queryIntentActivities(i, 0).map { it.activityInfo.packageName.lowercase() }.toSet()
        } catch (_: Exception) { emptySet() }
    }

    // A043: which inline ⚙ settings panel is open under a Quick actions button or tab (one at a time)
    private var quickGear: String? = null
    private val gearPanels by lazy {
        QuickGearPanels(ctx, prefs, overlay = !embedded,
            openSettings = { openGear(it) }, onDone = { closeQuickGear() }, rerender = { renderBody() })
    }

    private fun toggleQuickGear(id: String) {
        quickGear = QuickGearPanels.nextOpen(quickGear, id)
        setPanelFocusable(sleepNowOpen || (quickGear in QuickGearPanels.NEEDS_KEYBOARD))
        renderBody()
    }

    private fun closeQuickGear() {
        quickGear = null
        setPanelFocusable(sleepNowOpen)
        renderBody()
    }

    // A045: small gear – a 16dp glyph inside a 40dp touch area (padding), with a description;
    // tinted solid while its panel is open
    private fun gearButton(id: String, desc: String, touch: Int = 40, onChip: Boolean = false): ImageView = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_gear)
        setColorFilter(if (onChip) Color.WHITE else if (quickGear == id) GREEN else GREEN_DARK)
        contentDescription = desc
        alpha = if (quickGear == id || onChip) 1f else 0.8f
        val pad = (touch - 16) / 2
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        layoutParams = LinearLayout.LayoutParams(dp(touch), dp(touch))
        InfoMode.mark(this, "quick_gear")
        setOnClickListener { toggleQuickGear(id) }
    }

    // A053: the ⚙ sits INSIDE its button or card, small in the top-right corner (like the tab chips).
    // The button keeps the full width; side padding keeps its label clear of the gear.
    private fun withGear(btn: View, id: String, desc: String, onDark: Boolean = false): FrameLayout {
        val cell = FrameLayout(ctx)
        val side = dp(24)
        btn.setPadding(maxOf(btn.paddingLeft, side), btn.paddingTop, maxOf(btn.paddingRight, side), btn.paddingBottom)
        cell.addView(btn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val g = gearButton(id, desc, touch = 36, onChip = onDark).apply { setPadding(dp(14), dp(4), dp(6), dp(16)) }
        cell.addView(g, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.END))
        return cell
    }

    // A button with its ⚙ inside it (top right); in the Quick actions list
    private fun gearRow(btn: View, id: String, desc: String, onDark: Boolean = false): FrameLayout =
        withGear(btn, id, desc, onDark).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
        }

    // A053: a card with its ⚙ inside it, top right. The card's first line is padded so it never runs under the gear.
    private fun cardWithGear(card: LinearLayout, id: String, desc: String): FrameLayout {
        card.getChildAt(0)?.let { it.setPadding(it.paddingLeft, it.paddingTop, maxOf(it.paddingRight, dp(30)), it.paddingBottom) }
        val cell = FrameLayout(ctx)
        cell.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val g = gearButton(id, desc, touch = 36).apply { setPadding(dp(14), dp(4), dp(6), dp(16)) }
        cell.addView(g, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.END))
        return cell
    }

    private fun addGearPanel(b: LinearLayout, id: String) {
        if (quickGear == id) b.addView(gearPanels.build(id))
    }
    private var sleepGearOpen = false
    private var sleepNowOpen = false
    private var groupGearOpen = false
    private var scanRun: ChatScan? = null
    private var scanProgress: ChatScan.Progress? = null
    private var waitScan: WaitingScan? = null
    private var waitProgress: ChatScan.Progress? = null
    private var replyAllLine: String? = null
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
    // A018
    private var page: String? = null              // sleep, stats, hours, about (null = the tabs)
    // A063: bottom bar (Home · Inbox · ＋ Actions) on the app screen and the full-height panel
    private var barShown = false
    // A065: what the compact panel (small card / half screen) shows: its Actions, the Inbox or More actions
    private var compactView = ActionsSheet.VIEW_ACTIONS
    private var navBar: LinearLayout? = null
    private var shellView: FrameLayout? = null
    private var headView: View? = null
    private var updateHost: LinearLayout? = null
    private var updatePanel: UpdatePullPanel? = null      // A072
    private var sheetKind: String? = null
    private var sheetScrim: View? = null
    private var sheetView: View? = null
    private var lastLocked = false
    private var gearFocus: String? = null          // section id to scroll to, or "search"
    private var gearQuery: String = ""
    private val gearCollapsed = HashSet<String>()

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun startAct(i: Intent) {
        if (host !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { host.startActivity(i) } catch (_: Exception) { toast("Could not open that screen") }
    }

    private fun openWhatsApp() {
        val pm = host.packageManager
        val i = pm.getLaunchIntentForPackage(WaListenerService.WA)
            ?: pm.getLaunchIntentForPackage(WaListenerService.WAB)
        if (i != null) startAct(i)
        else toast("WhatsApp is not installed")
    }

    // A022: the same panel, shown full-screen as the launcher app
    fun attachTo(act: Activity) {
        GroupCheck.previewAsker = { who, msg, answer -> showInvitePreview(who, msg, answer) }
        embedAct = act
        TextScale.addListener(this) { main.post { rebuildFromScale() } }
        buildPanel()
    }

    fun refreshEmbedded() {
        if (!embedded) return
        try { refreshUpdateBanner(); renderBody(); refreshBadge() } catch (_: Exception) { }
    }
    fun refreshUpdates() {
        main.post {
            try { refreshUpdateBanner(); if (embedded || panelView != null) renderBody() } catch (_: Exception) { }
        }
    }
    private fun size(): Float = TextScale.size(ctx)

    // [P002] Start / stop the visibility check
    fun start() {
        GroupCheck.previewAsker = { who, msg, answer -> showInvitePreview(who, msg, answer) }
        if (embedded) return
        if (running) return
        running = true
        // A019: do not look back 10 minutes (that kept a stale packageinstaller "foreground")
        lastQuery = System.currentTimeMillis() - 2_000
        fgPkg = null
        fgPkgAt = 0L
        hiddenSince = 0L
        suppressUntil = 0L
        WaAccessibilityService.onWindowChange = {
            main.post { if (running) try { update() } catch (_: Exception) { } }
        }
        UpdateCheck.auto(host) { main.post { refreshUpdateBanner() } }
        registerScreen()
        TextScale.addListener(this) { main.post { rebuildFromScale() } }
        main.post(tick)
    }

    // A055: the exact message with Send / Skip (manual ✉ Send invite now, and automatic invites when asked)
    private fun showInvitePreview(who: String, msg: String, answer: (Boolean) -> Unit): () -> Unit {
        var done = false
        fun finish(c: Boolean) { if (!done) { done = true; answer(c) } }
        val dlg = android.app.AlertDialog.Builder(ctx)
            .setTitle("Send this invite?")
            .setMessage("To: $who\n\n$msg")
            .setPositiveButton("Send") { _, _ -> finish(true) }
            .setNegativeButton("Skip") { _, _ -> finish(false) }
            .setOnCancelListener { finish(false) }
            .create()
        if (!embedded) dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        try { dlg.show() } catch (_: Exception) { finish(false) }
        return { done = true; try { dlg.dismiss() } catch (_: Exception) { } }
    }

    fun stop() {
        GroupCheck.previewAsker = null
        running = false
        main.removeCallbacks(tick)
        unregisterScreen()
        WaAccessibilityService.onWindowChange = null
        TextScale.removeListener(this)
        hideAll()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try { update() } catch (_: Exception) { }
            val hidden = bubbleView == null && panelView == null
            main.postDelayed(this, if (hidden) 2000 else 1500)
        }
    }

    // A019: tapping the app or the lock notification, and screen-on / unlock, must bring the icon back
    fun restoreNow() {
        hiddenSince = 0L
        suppressUntil = 0L
        if (!running) start() else update()
    }

    private fun registerScreen() {
        if (screenReceiver != null) return
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (!running) return
                hiddenSince = 0L
                if (i?.action == Intent.ACTION_SCREEN_OFF) return
                main.post { if (running) try { update() } catch (_: Exception) { } }
            }
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33)
                svc?.registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION")
                svc?.registerReceiver(screenReceiver, f)
        } catch (_: Exception) { screenReceiver = null }
    }

    private fun unregisterScreen() {
        val r = screenReceiver ?: return
        try { svc?.unregisterReceiver(r) } catch (_: Exception) { }
        screenReceiver = null
    }

    // [P003] Show the icon: on all apps (default), or only while WhatsApp is in front
    private fun update() {
        // A024: never remove the icon from under a finger; wait for UP/CANCEL (stale after 5 s)
        if (pointerDown && System.currentTimeMillis() - pointerDownAt < 5_000L && bubbleView != null) return
        if (!prefs.bubbleOn) { hideAll(); return }
        if (!canOverlay(host)) {
            hideAll()
            promptOverlayMissing()
            return
        }
        if (hasUsageAccess(host)) readForeground()
        val lockedOrOff = screenLockedOrOff()
        val waOnlyHide = prefs.bubbleMode == "whatsapp" && !whatsAppInFront()
        val f = fit()
        var hide = lockedOrOff || waOnlyHide || f == Fit.NONE
        // The half-screen cycle panel must stay visible over the other app (not folded by Fit.BUBBLE)
        if (cycleHalf && panelView != null && !embedded && !lockedOrOff && f != Fit.NONE) hide = false
        val now = System.currentTimeMillis()
        if (hide) {
            if (hiddenSince == 0L) hiddenSince = now
            // Hard fallback: after 15 s, restore unless a real blocking dialog or (in WhatsApp-only
            // mode) a real other app is clearly still in front.
            if (now - hiddenSince >= 15_000L && !clearlyOccupied()) {
                hide = false
                hiddenSince = 0L
                if (now < suppressUntil) suppressUntil = 0L
            }
        } else {
            hiddenSince = 0L
        }
        if (hide) { hideAll(); return }
        when (f) {
            Fit.NONE -> { } // fallback already decided to show
            Fit.BUBBLE -> if (panelView != null && !cycleHalf) minimize()
            Fit.FULL -> {
                // While a SINNOGRAM activity is in front, keep the icon on top and hide the overlay panel
                // so it does not cover the full-screen screen. The icon can then be tapped to go to half.
                if (!embedded && App.inForeground() && panelView != null) foldPanelKeepIcon()
            }
        }
        if (bubbleView == null && (panelView == null || cycleHalf) && !embedded) showBubble()
        else if (bubbleView == null && panelView == null) showBubble()
        if (panelView != null && prefs.locked != lastLocked) {
            lastLocked = prefs.locked
            renderBody()
            refreshUpdateBanner()
        }
        refreshBadge()
        refreshOpenChat()
        syncExtras()
        if (prefs.bubbleLockScreen) LockNotify.sync(host)
    }

    // [A073] Extra floating buttons: shown only next to the icon (not over an open panel, SINNOGRAM itself,
    // while locked or in Info mode) and only on the screens their areas name
    private fun syncExtras() {
        if (embedded) return
        val list = extras.buttons()
        if (list.none { it.on }) { extras.sync(emptySet(), false, 0, 0, 0); return }
        val bv = bubbleView
        val lp = bv?.layoutParams as? WindowManager.LayoutParams
        val show = bv != null && lp != null && panelView == null && !App.inForeground() && !prefs.locked && !InfoMode.on
        val tags = if (show) screenTags(list) else emptySet()
        extras.sync(tags, show, lp?.x ?: 0, lp?.y ?: 0, dp(56))
    }

    // Area tags of the screen now (see FloatButtons.screenTags); the costly checks run only when a button needs them
    private fun screenTags(list: List<FloatButtons.Btn>): Set<String> {
        val a11y = WaAccessibilityService.instance
        val pkg = a11y?.currentPkg()?.lowercase() ?: freshUsagePkg()
        val fg = when {
            pkg == null -> ""
            pkg == WaListenerService.WA || pkg == WaListenerService.WAB -> "wa"
            pkg == host.packageName.lowercase() || pkg.contains("systemui") -> ""
            pkg in launcherPkgs -> "home"
            else -> "other"
        }
        if (fg != "wa") return FloatButtons.screenTags(fg, false, false, null, false)
        val used = list.filter { it.on }.flatMap { it.areas }.toSet()
        val chatAreas = setOf(FloatButtons.AR_CHAT_ONE, FloatButtons.AR_CHAT_GROUP, FloatButtons.AR_NEW_NUMBER, FloatButtons.AR_WAITING)
        if (used.none { it in chatAreas }) return FloatButtons.screenTags("wa", false, false, null, false)
        val noChat = FloatButtons.screenTags("wa", false, false, null, false)
        val acc = a11y ?: return noChat
        val open = acc.readOpenChat() ?: return noChat
        if (!open.name.equals(extrasGroupName, true)) {
            extrasGroupName = open.name
            extrasGroup = acc.isLikelyGroupChat()
        }
        val waiting = FloatButtons.AR_WAITING in used && !extrasGroup &&
            store.waitingUnanswered().any { it.name.equals(open.name, true) }
        return FloatButtons.screenTags("wa", true, extrasGroup, open.name, waiting)
    }

    // [A073] Long press on the main floating button: new button here, show an existing one here, all buttons
    private fun mfbMenu(x: Int, y: Int) {
        if (embedded) return
        if (prefs.locked) { toast("SINNOGRAM is locked"); return }
        val tags = extras.tags
        val area = FloatButtons.mainArea(tags)
        val side = FloatButtons.defaultSide(x, ctx.resources.displayMetrics.widthPixels)
        val list = extras.buttons()
        val rows = mutableListOf<Pair<String, () -> Unit>>()
        if (FloatButtons.canAdd(list.size)) rows.add("＋  New button here" to {
            FloatButtonsActivity.newHere(host, area, FloatButtons.P_MFB, side)
        })
        val hidden = if (area == null) emptyList() else list.filter { !FloatButtons.visible(it, tags) }
        if (area != null && hidden.isNotEmpty()) rows.add("＋  Show an existing button here" to {
            extras.menu("Show here (${FloatButtons.areaLabel(area).replace(" (suggested)", "")})", x, y,
                hidden.map { b ->
                    "${b.icon}  ${b.label.ifBlank { FloatButtons.actionLabel(b.action) }}" to {
                        extras.save(FloatButtons.upsert(extras.buttons(), b.copy(on = true, areas = b.areas + area)))
                        toast("${b.label} now shows here")
                    }
                })
        })
        rows.add("⚙  All floating buttons" to { FloatButtonsActivity.open(host) })
        extras.menu("Floating buttons", x, y, rows)
    }

    // [A073] Long press on an extra button: edit it, create a button next to it, hide it here, remove it
    private fun extraMenu(b: FloatButtons.Btn, x: Int, y: Int) {
        if (prefs.locked) { toast("SINNOGRAM is locked"); return }
        val tags = extras.tags
        val name = b.label.ifBlank { FloatButtons.actionLabel(b.action) }
        val rows = mutableListOf<Pair<String, () -> Unit>>()
        rows.add("⚙  Edit this button" to { FloatButtonsActivity.edit(host, b.id) })
        if (FloatButtons.canAdd(extras.buttons().size)) rows.add("＋  Create a button here" to {
            FloatButtonsActivity.newHere(host, FloatButtons.mainArea(tags), b.pos, b.side)
        })
        rows.add("🙈  Hide in this area" to {
            val left = FloatButtons.hideHere(b.areas, tags)
            if (left.isEmpty()) {
                extras.save(FloatButtons.upsert(extras.buttons(), b.copy(on = false)))
                toast("$name is turned off (it only showed here). Turn it on again in Floating buttons.")
            } else {
                extras.save(FloatButtons.upsert(extras.buttons(), b.copy(areas = left)))
                toast("$name is hidden here")
            }
        })
        rows.add("🗑  Remove" to {
            extras.menu("Remove “$name”? This cannot be undone.", x, y, listOf(
                "Remove" to {
                    extras.save(FloatButtons.remove(extras.buttons(), b.id))
                    toast("$name removed")
                },
                "Cancel" to { }
            ))
        })
        extras.menu(name, x, y, rows)
    }

    // [A073] Tap on an extra button: run its action on the open chat, with the button's own send mode
    private fun runFloatButton(b: FloatButtons.Btn) {
        if (InfoMode.on) return
        if (prefs.locked) { toast("SINNOGRAM is locked"); return }
        val press = FloatButtons.pressSend(b.send, prefs.autoSendScreen)
        when (b.action) {
            FloatButtons.A_REPLY -> withOpenChat { screenReply(courseOnly = false, sendOverride = press, notify = true) }
            FloatButtons.A_COURSE -> withOpenChat { screenReply(courseOnly = true, sendOverride = press, notify = true) }
            FloatButtons.A_INVITE -> {
                if (WaAccessibilityService.instance?.readOpenChat() == null) { toast("Open the customer's chat in WhatsApp first"); return }
                val before = quickStatus
                sendGroupInviteNow()
                val now = quickStatus
                if (now != null && now != before && now.contains("already invited")) toast(now)
            }
            FloatButtons.A_CUSTOMER -> withOpenChat { sendCustomerButtonHere(b.arg, press) }
            FloatButtons.A_TEXT -> withOpenChat { sendTextHere(b.arg, press, "Saved text") }
            FloatButtons.A_INBOX -> { prefs.panelTab = NavShell.TAB_WAITING; openFullScreen() }
            else -> openFullScreen()
        }
    }

    // A customer button's message for the open one-to-one chat (same message as the Customer buttons screen)
    private fun sendCustomerButtonHere(id: String, press: Boolean) {
        val a11y = WaAccessibilityService.instance ?: return toast("Turn on SINNO accessibility first")
        val open = a11y.readOpenChat() ?: return toast("Open a chat in WhatsApp first")
        if (a11y.isLikelyGroupChat()) return toast("Customer buttons are for one-to-one chats")
        val label = CustomerButtons.label(id)
        val key = store.keyForName(open.name, open.pkg)
        val chat = store.chat(key) ?: return toast("SINNOGRAM has no messages from ${open.name} yet, so $label cannot be made")
        if (id == CustomerButtons.LOGIN && !CustomerFlow.loginAllowed(host, prefs, key))
            return toast("Login link: ${open.name} is not registered and matched yet")
        val reply = CustomerFlow.button(host, prefs, chat, id) ?: return toast("$label is not available now (no live course data)")
        sendTextHere(reply.text, press, label, logLine = reply.logLine) {
            if (reply.officer) store.noteOfficer(key, open.name, open.pkg, "", reply.text)
            reply.officerNote?.let { store.noteOfficer(key, open.name, open.pkg, it, reply.text) }
        }
    }

    // Write text into the open chat; press Send when asked. Logged like a quick reply.
    private fun sendTextHere(text: String, press: Boolean, what: String, logLine: String = "", afterSent: (() -> Unit)? = null) {
        val a11y = WaAccessibilityService.instance ?: return toast("Turn on SINNO accessibility first")
        val open = a11y.readOpenChat() ?: return toast("Open a chat in WhatsApp first")
        if (text.isBlank()) return toast("This button has no text")
        if (press) svc?.markSentByName(open.name)
        a11y.fillAndSend(text, press) { msg ->
            toast(if (msg == "Sent") "$what sent to ${open.name}" else msg)
            if (msg == "Sent") {
                val key = store.keyForName(open.name, open.pkg)
                store.add(key, "assistant", text, prefs.historySize)
                store.answeredByName(open.name)
                store.log(open.name, "OUT", "[Floating button] $text")
                store.log(open.name, "INFO", "Floating button: $what" + if (logLine.isNotBlank()) " ($logLine)" else "")
                afterSent?.invoke()
            }
        }
    }

    // What may SINNO draw right now?
    //   FULL   – WhatsApp or SINNO itself is in front: icon or panel
    //   BUBBLE – another normal app is in front and the icon is set to show on all apps: only the
    //            small draggable icon (an open panel folds into it so it cannot block that app)
    //   NONE   – a real installer, permission dialog or share sheet is in front
    private enum class Fit { FULL, BUBBLE, NONE }

    private fun fit(): Fit {
        val a11y = WaAccessibilityService.instance
        // Prefer the accessibility window (live). Usage-stats older than a few seconds are ignored.
        val a11yPkg = a11y?.currentPkg()?.lowercase()
        val cls = a11y?.currentClass() ?: ""
        val usage = freshUsagePkg()
        val pkg = a11yPkg ?: usage
        if (System.currentTimeMillis() < suppressUntil) {
            val blockedNow = (pkg != null && isBlockedWindow(pkg, cls)) ||
                (a11yPkg == null && usage != null && isBlockedWindow(usage, ""))
            if (blockedNow) return Fit.NONE
            // installer already gone: do not keep hiding just because suppressUntil has not expired
        }
        if (pkg != null && isBlockedWindow(pkg, cls)) return Fit.NONE
        // A026: a resumed SINNOGRAM activity is authoritative (not usage stats)
        if (App.inForeground()) return Fit.FULL
        if (pkg == null) return Fit.FULL
        val mine = pkg == WaListenerService.WA || pkg == WaListenerService.WAB || pkg == host.packageName.lowercase()
        if (mine) return Fit.FULL
        return if (prefs.bubbleMode == "all") Fit.BUBBLE else Fit.NONE
    }

    private fun isBlockedWindow(pkg: String, cls: String): Boolean {
        val p = pkg.lowercase()
        if (p.contains("systemui")) return false
        return p.contains("packageinstaller") || p.contains("permissioncontroller") ||
            p.contains("intentresolver") ||
            cls.contains("ChooserActivity") || cls.contains("ResolverActivity")
    }

    private fun freshUsagePkg(): String? {
        val p = fgPkg ?: return null
        if (System.currentTimeMillis() - fgPkgAt > 4_000L) return null
        return p.lowercase()
    }

    // True when we must stay hidden: lock screen, screen off, a real installer/permission/share
    // dialog, or (WhatsApp-only mode) another real app clearly in front.
    private fun clearlyOccupied(): Boolean {
        if (screenLockedOrOff()) return true
        val a11y = WaAccessibilityService.instance
        val a11yPkg = a11y?.currentPkg()?.lowercase()
        val cls = a11y?.currentClass() ?: ""
        if (a11yPkg != null && isBlockedWindow(a11yPkg, cls)) return true
        val usage = freshUsagePkg()
        if (a11yPkg == null && usage != null && isBlockedWindow(usage, "")) return true
        if (prefs.bubbleMode == "whatsapp") {
            val p = a11yPkg ?: usage
            if (p != null && p != WaListenerService.WA && p != WaListenerService.WAB &&
                p != host.packageName.lowercase() && !p.contains("systemui")) return true
        }
        return false
    }

    private fun whatsAppInFront(): Boolean {
        if (WaAccessibilityService.instance?.whatsAppInFront() == true) return true
        val usage = freshUsagePkg()
        return usage == WaListenerService.WA || usage == WaListenerService.WAB
    }

    private fun screenLockedOrOff(): Boolean {
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isKeyguardLocked) return true
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        return !pm.isInteractive
    }

    // Tell the user (once per start) how to grant "Display over other apps" — never crash
    private fun promptOverlayMissing() {
        if (overlayPrompted) return
        overlayPrompted = true
        toast("Allow Display over other apps to show the SINNOGRAM icon — open SINNOGRAM and tap the button")
    }

    // Refresh "SINNO, reply to this chat" as the user enters or leaves a chat
    private fun refreshOpenChat() {
        if (panelView == null || gearOpen || page != null || prefs.locked) return
        val name = WaAccessibilityService.instance?.readOpenChat()?.name
        if (name == lastOpenChatName) return
        lastOpenChatName = name
        renderBody()
    }

    // A039: main quick-action pills stay fully opaque and tappable. While "Writing…" they
    // stay readable (alpha 0.85, not 0.4) but do not take a second tap.
    private fun styleQuickAction(v: View, busy: Boolean) {
        v.isEnabled = !busy
        v.isClickable = !busy
        v.alpha = if (busy) 0.85f else 1f
    }

    // On tap: if Accessibility is off, offer its settings; otherwise read the open chat
    // once more, then run the action or say "Open a WhatsApp chat first, then tap again".
    private fun withOpenChat(then: () -> Unit) {
        if (WaAccessibilityService.instance == null) {
            promptAccessibility()
            return
        }
        val first = WaAccessibilityService.instance?.readOpenChat()
        if (first != null) {
            lastOpenChatName = first.name
            then()
            return
        }
        val again = WaAccessibilityService.instance?.readOpenChat()
        if (again != null) {
            lastOpenChatName = again.name
            then()
            return
        }
        // A041: no chat in front (for example SINNOGRAM is full screen). Bring back the chat
        // that was last open in WhatsApp, wait until it is in front, then run the action.
        val rem = WaAccessibilityService.rememberedChat()
        if (rem == null) {
            toast("Open a WhatsApp chat first, then tap again")
            return
        }
        bringBackChat(rem.first, rem.second) { ok ->
            if (ok) then()
            else toast("Could not reopen ${rem.first}. Open a WhatsApp chat first, then tap again")
        }
    }

    // A041: WhatsApp's launch intent brings its task (usually the same chat) to the front; if a
    // different screen shows, open the chat by number, or tap its row on the chats list by name.
    private fun bringBackChat(name: String, pkg: String, done: (Boolean) -> Unit) {
        val a11y = WaAccessibilityService.instance ?: return done(false)
        toast("Opening $name in WhatsApp…")
        val pm = host.packageManager
        val launch = pm.getLaunchIntentForPackage(pkg.ifBlank { WaListenerService.WAB })
            ?: pm.getLaunchIntentForPackage(WaListenerService.WAB)
            ?: pm.getLaunchIntentForPackage(WaListenerService.WA)
            ?: return done(false)
        startAct(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val number = (store.waiting().firstOrNull { it.name.equals(name, true) }
            ?: store.allPeople().firstOrNull { it.name.equals(name, true) })?.number
            ?: WaOpen.numberFromName(name)
        var step = 0          // 0 = after launch, 1 = after open-by-number / chats row
        var waited = 0L
        val tick = object : Runnable {
            override fun run() {
                if (a11y.isChatInFront(name)) {
                    lastOpenChatName = name
                    main.postDelayed({ done(true) }, 400)
                    return
                }
                waited += 300
                if (step == 0 && waited >= 3_000L) {
                    step = 1; waited = 0
                    if (number != null) WaOpen.open(host, number, pkg.ifBlank { null }, null)
                    else if (!a11y.clickChatsRow(name)) { done(false); return }
                }
                if (step == 1 && waited >= 6_000L) { done(false); return }
                main.postDelayed(this, 300)
            }
        }
        main.postDelayed(tick, 500)
    }

    // Hint under the reply buttons when no chat is in front
    private fun noChatHint(b: LinearLayout) {
        val rem = WaAccessibilityService.rememberedChat()
        val v = text(LastChat.hint(rem?.first), size() - 2f, if (rem != null) INK else MUTED, rem != null)
            .apply { setPadding(dp(4), dp(2), 0, dp(4)) }
        if (rem != null) v.setOnClickListener { bringBackChat(rem.first, rem.second) { ok -> if (!ok) toast("Could not reopen ${rem.first}") } }
        InfoMode.mark(v, "last_chat_hint")
        b.addView(v)
    }

    private fun promptAccessibility() {
        val msg = "Turn on Accessibility for SINNOGRAM so SINNO can see the open chat"
        val openSettings = {
            startAct(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        try {
            val dlg = android.app.AlertDialog.Builder(ctx)
                .setTitle("Turn on Accessibility")
                .setMessage(msg)
                .setPositiveButton("Open Accessibility settings") { _, _ -> openSettings() }
                .setNegativeButton("Later", null)
                .create()
            if (!embedded) dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            dlg.show()
        } catch (_: Exception) {
            toast(msg)
        }
    }

    @Suppress("DEPRECATION")
    private fun readForeground() {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(lastQuery, now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                fgPkg = e.packageName
                fgPkgAt = if (e.timeStamp > 0L) e.timeStamp else now
            }
        }
        lastQuery = now - 500
    }

    private fun attentionCount(): Int = store.officerList().size + store.waitingUnanswered().size

    // A055: the red "⏹ Stop inviting" button right beside the floating icon (a window of its own), shown only
    // while invites or group checks are running or queued. It runs the SAME stopInviting() as the status-card button.
    private var stopFloater: View? = null
    private var stopFloaterLp: WindowManager.LayoutParams? = null

    private fun removeStopFloater() {
        stopFloater?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        stopFloater = null; stopFloaterLp = null
    }

    private fun refreshStopFloater() {
        val icon = bubbleView
        val need = !embedded && icon != null &&
            (GroupAddAfterReply.workActive(ctx) || groupCheck?.running == true)
        if (!need || icon == null) { removeStopFloater(); return }
        val ilp = icon.layoutParams as? WindowManager.LayoutParams ?: return
        val screenW = ctx.resources.displayMetrics.widthPixels
        val w = dp(150)
        val iconW = if (icon.width > 0) icon.width else dp(52)
        val x = if (ilp.x + iconW / 2 > screenW / 2) (ilp.x - w - dp(6)).coerceAtLeast(0) else ilp.x + iconW + dp(6)
        val y = ilp.y + dp(6)
        val existing = stopFloater
        val lp = stopFloaterLp
        if (existing != null && lp != null) {
            if (lp.x != x || lp.y != y) { lp.x = x; lp.y = y; safeUpdate(existing, lp) }
            return
        }
        val btn = TextView(ctx).apply {
            text = STOP_LABEL
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TextScale.sp(ctx, 13f))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply { setColor(RED); cornerRadius = dp(18).toFloat(); setStroke(dp(1), Color.WHITE) }
            elevation = dp(9).toFloat()
            contentDescription = STOP_LABEL
            setOnClickListener { stopInviting() }
        }
        InfoMode.mark(btn, "stop_inviting")
        val nlp = overlayParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply { this.x = x; this.y = y }
        try { wm.addView(btn, nlp); stopFloater = btn; stopFloaterLp = nlp } catch (_: Exception) { }
    }

    private fun refreshBadge() {
        refreshStopFloater()
        val b = badge
        if (b != null) {
            val n = attentionCount()
            b.text = if (n > 99) "99+" else n.toString()
            b.visibility = if (n > 0) View.VISIBLE else View.GONE
        }
        val sleeping = SleepSchedule.isSleeping(prefs)
        bubbleMoon?.visibility = if (sleeping) View.VISIBLE else View.GONE
        (bubbleCircle?.background as? GradientDrawable)?.setColor(
            if (sleeping) 0xFF1B3A4B.toInt() else GREEN_DARK)
        ReplyStatus.refresh(statusChip)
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
            contentDescription = "SINNOGRAM"
        }
        box.addView(circle, FrameLayout.LayoutParams(dp(48), dp(48)).apply { setMargins(dp(3), dp(5), dp(5), dp(3)) })
        bubbleCircle = circle
        val moon = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_moon)
            setColorFilter(0xFFFFE082.toInt())
            contentDescription = "Sleeping"
            visibility = View.GONE
            elevation = dp(9).toFloat()
        }
        box.addView(moon, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.BOTTOM or Gravity.END)
            .apply { setMargins(0, 0, dp(1), dp(1)) })
        bubbleMoon = moon
        val b = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TextScale.sp(ctx, 11f))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(20)
            setPadding(dp(5), 0, dp(5), 0)
            background = GradientDrawable().apply { setColor(RED); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Color.WHITE) }
            elevation = dp(8).toFloat()
        }
        box.addView(b, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(20), Gravity.TOP or Gravity.END))
        badge = b
        // A024: only the root takes touches; children never swallow the tap
        for (child in listOf<View>(circle, moon, b)) {
            child.isClickable = false
            child.isFocusable = false
            child.isLongClickable = false
        }
        box.isClickable = true
        box.isFocusable = false
        box.contentDescription = "SINNOGRAM – tap: full screen, half screen, or close"
        box.setOnClickListener { onIconTap() }   // TalkBack / accessibility click only
        InfoMode.mark(box, "floater_tap")

        val screenW = ctx.resources.displayMetrics.widthPixels
        val lp = overlayParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            x = if (prefs.bubbleX < 0) screenW - dp(58) else prefs.bubbleX
            y = prefs.bubbleY
        }
        dragBubble(box, lp, screenW)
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


    // A021: Messenger-style drag-to-close for the floating icon only (not the panel)
    private fun dragBubble(handle: View, lp: WindowManager.LayoutParams, screenW: Int) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        var downAt = 0L
        val slop = BubbleTap.slopPx(ViewConfiguration.get(ctx).scaledTouchSlop, dp(6))
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = ev.rawX; sy = ev.rawY; ox = lp.x; oy = lp.y
                    moved = false; closeArmed = false; closeVibrated = false
                    downAt = ev.eventTime
                    pointerDown = true; pointerDownAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - sx; val dy = ev.rawY - sy
                    // The close target only appears once this is really a drag, never on DOWN or a shaky tap
                    if (!moved && BubbleTap.startsDrag(dx, dy, ev.eventTime - downAt, slop)) {
                        moved = true
                        showCloseTarget()
                    }
                    if (moved) {
                        lp.x = ox + dx.toInt()
                        lp.y = (oy + dy.toInt()).coerceAtLeast(0)
                        val over = magnetizeIfNearClose(lp, handle)
                        safeUpdate(handle, lp)
                        if (handle === bubbleView) refreshStopFloater()
                        if (handle === bubbleView && !embedded) extras.mfbMoved(lp.x, lp.y)
                        if (over && !closeVibrated) {
                            closeVibrated = true
                            handle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pointerDown = false
                    val isUp = ev.actionMasked == MotionEvent.ACTION_UP
                    val rel = BubbleTap.onRelease(moved, isUp, ev.eventTime - downAt)
                    val dropOnClose = moved && closeArmed && isUp
                    hideCloseTarget()
                    when {
                        dropOnClose -> closeByUser()
                        rel == BubbleTap.Release.TAP -> onIconTap()   // icon → full → half → icon
                        rel == BubbleTap.Release.DRAG_END -> {
                            lp.x = if (lp.x + dp(28) < screenW / 2) 0 else screenW - dp(56)
                            lp.y = lp.y.coerceAtLeast(0)
                            safeUpdate(handle, lp)
                            prefs.bubbleX = lp.x; prefs.bubbleY = lp.y
                            if (!embedded) extras.mfbMoved(lp.x, lp.y)
                        }
                        // A073: a long press without movement opens the floating-buttons menu
                        isUp && !moved && ev.eventTime - downAt > BubbleTap.LONG_PRESS_MS && !embedded -> {
                            handle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            mfbMenu(lp.x, lp.y)
                        }
                        else -> { }   // a cancelled touch: do nothing
                    }
                    if (!isUp && moved) {
                        // cancelled mid-drag: keep the icon where it is, remember the spot
                        prefs.bubbleX = lp.x; prefs.bubbleY = lp.y
                    }
                    true
                }
                else -> false
            }
        }
    }

    // A026: the floating icon cycles icon → full screen → half-screen panel → icon,
    // decided from the real state (resumed activity / overlay panel), not a stored counter.
    private fun onIconTap() {
        if (embedded) return
        val now = System.currentTimeMillis()
        val act = BubbleCycle.onTap(
            activityResumed = App.inForeground(),
            overlayPanelShown = panelView != null,
            launching = HomeLaunch.isLaunching(),
            nowMs = now,
            lastTapMs = lastIconTapAt
        )
        lastIconTapAt = now
        when (act) {
            BubbleCycle.Action.NONE -> { }
            BubbleCycle.Action.OPEN_FULL -> openFullScreen()
            BubbleCycle.Action.TO_HALF -> goHalfScreen()
            BubbleCycle.Action.TO_ICON -> {
                // A037: from full screen, a tap folds everything back to the icon
                if (App.inForeground()) App.moveTaskToBack()
                goIconOnly()
            }
        }
    }

    private fun openFullScreen() {
        cycleHalf = false
        if (panelView != null) foldPanelKeepIcon()
        try { MainActivity.openHome(host) } catch (e: Exception) {
            toast("Could not open SINNOGRAM: " + AutoReplyLog.scrub(e.message))
        }
    }

    private fun goHalfScreen() {
        // Put the full-screen task behind the other app; show the same panel at half-screen over it.
        App.moveTaskToBack()
        cycleHalf = true
        if (panelView == null) openPanel(keepIcon = true) else {
            rebuildPanel()
            raiseIcon()
        }
    }

    // A037: called through the service when the full-screen app's half-screen button is tapped
    fun goHalfFromApp() {
        if (embedded) return
        goHalfScreen()
    }

    private fun goIconOnly() {
        cycleHalf = false
        foldPanelKeepIcon()
    }

    // A028: title-bar minimize. On the overlay, leave only the icon (cycle state ICON).
    // In the full-screen app, leave full screen and return to that same icon-only state
    // without stopping any service. If the floater is off or overlay permission is
    // missing, just send the task to the background.
    private fun minimizeFromHeader() {
        if (!embedded) {
            goIconOnly()
            return
        }
        leaveFullScreenToIcon()
    }

    fun leaveToIcon() {
        if (embedded) return
        goIconOnly()
    }

    private fun leaveFullScreenToIcon() {
        val overlayOk = prefs.bubbleOn && canOverlay(host)
        if (overlayOk) {
            val live = svc ?: WaListenerService.instance
            live?.minimizeOverlayToIcon()
        }
        val act = embedAct
        if (act != null) {
            try { act.moveTaskToBack(true) } catch (_: Exception) { App.moveTaskToBack() }
        } else App.moveTaskToBack()
    }

    private fun foldPanelKeepIcon() {
        panelView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        panelView = null; panelParams = null; body = null
        dropShell()
        cycleHalf = false
        if (bubbleView == null) showBubble()
    }

    private fun raiseIcon() {
        if (embedded) return
        val v = bubbleView
        if (v != null) {
            val lp = v.layoutParams as? android.view.WindowManager.LayoutParams
            if (lp != null) {
                try { wm.removeView(v); wm.addView(v, lp) } catch (_: Exception) { }
            }
        } else showBubble()
    }

    private fun showCloseTarget() {
        if (closeTarget != null) return
        val dm = ctx.resources.displayMetrics
        val size = dp(64)
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xE6C62828.toInt())
            setStroke(dp(3), Color.WHITE)
        }
        closeCircle = circle
        val box = FrameLayout(ctx)
        val icon = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(Color.WHITE)
            contentDescription = "Close floating icon"
        }
        box.background = circle
        box.addView(icon, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        val lp = overlayParams(size, size).apply {
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            x = (dm.widthPixels - size) / 2
            y = dm.heightPixels - size - dp(72)
        }
        try {
            wm.addView(box, lp)
            closeTarget = box
            closeTargetLp = lp
        } catch (_: Exception) {
            closeTarget = null; closeTargetLp = null; closeCircle = null
        }
    }

    // True when the bubble is over the close target (within ~80 dp); then snap to it and enlarge it
    private fun magnetizeIfNearClose(bubbleLp: WindowManager.LayoutParams, bubble: View): Boolean {
        val target = closeTarget ?: return false
        val tLp = closeTargetLp ?: return false
        val dm = ctx.resources.displayMetrics
        val bw = bubble.width.takeIf { it > 0 } ?: dp(56)
        val bh = bubble.height.takeIf { it > 0 } ?: dp(56)
        val bx = bubbleLp.x + bw / 2f
        val by = bubbleLp.y + bh / 2f
        val rest = dp(64)
        val tx = tLp.x + tLp.width / 2f
        val ty = tLp.y + tLp.height / 2f
        val near = hypot((bx - tx).toDouble(), (by - ty).toDouble()) <= dp(80)
        if (near) {
            bubbleLp.x = (tx - bw / 2f).toInt()
            bubbleLp.y = (ty - bh / 2f).toInt().coerceAtLeast(0)
        }
        if (near != closeArmed) {
            closeArmed = near
            val size = if (near) dp(88) else rest
            tLp.width = size
            tLp.height = size
            tLp.x = (dm.widthPixels - size) / 2
            tLp.y = dm.heightPixels - size - dp(72)
            closeCircle?.setColor(if (near) 0xFFB71C1C.toInt() else 0xE6C62828.toInt())
            try { wm.updateViewLayout(target, tLp) } catch (_: Exception) { }
        }
        return near
    }

    private fun hideCloseTarget() {
        closeTarget?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        closeTarget = null; closeTargetLp = null; closeCircle = null
        closeArmed = false; closeVibrated = false
    }

    // [P005] The panel
    private fun openPanel(keepIcon: Boolean = false) {
        compactView = ActionsSheet.VIEW_ACTIONS          // A065: the compact panel always opens on its Actions
        if (!keepIcon) {
            bubbleView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
            bubbleView = null; badge = null; bubbleCircle = null; bubbleMoon = null
            removeStopFloater()
        }
        buildPanel()
        if (!embedded) SetupScanUi.nudge(host)   // A033: floating panel has no pop-up room; a short toast points to Check setup
        if (keepIcon || cycleHalf) raiseIcon()
    }

    private fun minimize() {
        // Fold the overlay panel into the icon (or send the app back). Does not touch auto-reply.
        if (embedded) {
            embedAct?.moveTaskToBack(true)
            return
        }
        panelView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        panelView = null; panelParams = null; body = null
        dropShell()
        showBubble()
    }

    private fun dropShell() {
        shellView = null; headView = null; updateHost = null
        sheetView = null; sheetScrim = null; sheetKind = null
        statusChip = null
    }

    private fun hideAll() {
        pointerDown = false
        cycleHalf = false
        hideCloseTarget()
        bubbleView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        panelView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        bubbleView = null; panelView = null; panelParams = null; body = null; badge = null
        bubbleCircle = null; bubbleMoon = null
        removeStopFloater()
        dropShell()
        if (!embedded) extras.hideAll()
    }

    fun dismiss() { hideAll() }

    // A021/A023: hide the overlay only. Never stop the listener, cancel reply timers,
    // clear waiting chats, or reset sleep/quiet/delay state — those live on WaListenerService.
    fun closeByUser() {
        prefs.bubbleOn = false
        hideCloseTarget()
        hideAll()
        toast("Floating icon closed. Open SINNOGRAM to show it again.")
    }

    // [P008] Panel layout: "float" (movable card), "half" (bottom half, squeezable) or "full"
    private fun mode(): String = if (cycleHalf && !embedded) "half" else prefs.panelMode

    private fun buildPanel() {
        sheetView = null; sheetScrim = null; sheetKind = null
        val dm = ctx.resources.displayMetrics
        val m = mode()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = if (embedded || m == "full") 0f else dp(18).toFloat()
                if (!embedded) setStroke(dp(1), 0x22000000)
            }
            elevation = if (embedded) 0f else dp(12).toFloat()
            clipToOutline = true
        }

        // Header: ☰ modules · ⠿ drag handle · title + version · badge · i · gear · profile · minimize
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(9), dp(2), dp(6))
        }
        val menuBtn = imgBtn(R.drawable.ic_menu, "Modules", sheetKind == "drawer") { toggleDrawer() }
        InfoMode.mark(menuBtn, "header_menu")
        head.addView(menuBtn)
        val handle = text("⠿", 20f, Color.WHITE, true).apply {
            setPadding(dp(2), 0, dp(6), 0)
            contentDescription = if (m == "half") "Drag up or down to resize" else "Drag to move"
        }
        InfoMode.mark(handle, "header_drag")
        if (!embedded) head.addView(handle)
        val titleCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val title = text("SINNOGRAM", minOf(size() + 1f, 16f), Color.WHITE, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        InfoMode.mark(title, "header_drag")
        titleCol.addView(title)
        val ver = text(AppVersion.installedLabel(ctx), 8f, 0xCCFFFFFF.toInt(), false)
        InfoMode.mark(ver, "version")
        titleCol.addView(ver)
        head.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val status = ReplyStatus.badge(ctx, compact = true) { kind ->
            closeSheet()
            when (kind) {
                ReplyStatus.Kind.SLEEPING, ReplyStatus.Kind.QUIET -> openGear("sleep")
                ReplyStatus.Kind.AUTO_OFF, ReplyStatus.Kind.AWAKE -> openGear("send")
            }
        }
        statusChip = status
        head.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { rightMargin = dp(4); leftMargin = dp(2) })
        // A034: 🔔 AI problems bell next to the status (hidden when there are none)
        head.addView(AiAlertsUi.bell(ctx, compact = true) { closeSheet(); openApp { AiAlertsUi.open(host) } },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { rightMargin = dp(4) })
        val iBtn = InfoMode.infoButton(ctx, true, onDark = true, refresh = { applyInfoChrome() },
            onEnter = { InfoMode.enter(body, TabSettings.introKey(shownTab())) })
        (iBtn.layoutParams as? ViewGroup.MarginLayoutParams)?.rightMargin = dp(2)
        InfoMode.mark(iBtn, "info")
        infoBtnView = iBtn
        head.addView(iBtn)
        val gearBtn = imgBtn(R.drawable.ic_gear, "Settings for this tab", false) {
            closeSheet()
            val tab = TabSettings.filterForTab(shownTab())
            openApp { SettingsActivity.openFilter(host, tab) }
        }
        InfoMode.mark(gearBtn, "header_gear")
        head.addView(gearBtn)
        val profBtn = profileButton()
        head.addView(profBtn)
        // A037: half-screen button in the title bar (full screen and the movable card)
        if (embedded || !cycleHalf) {
            val half = imgBtn(R.drawable.ic_half, "Half screen", false) {
                closeSheet()
                if (embedded) {
                    val live = svc ?: WaListenerService.instance
                    if (prefs.bubbleOn && canOverlay(host) && live != null) live.showOverlayHalf()
                    else toast("Half screen needs the floating icon on and \"Display over other apps\" allowed")
                } else goHalfScreen()
            }
            InfoMode.mark(half, "header_half")
            head.addView(half)
        }
        if (cycleHalf && !embedded) {
            val exp = imgBtn(R.drawable.ic_fullscreen, "Expand to full screen", false) { openFullScreen() }
            InfoMode.mark(exp, "header_expand")
            head.addView(exp)
        }
        val minBtn = imgBtn(R.drawable.ic_minimize, "Minimize", false) { minimizeFromHeader() }
        InfoMode.mark(minBtn, "header_min")
        head.addView(minBtn)
        val headWrap = FrameLayout(ctx).apply { setBackgroundColor(GREEN_DARK) }
        headWrap.addView(head, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // A026: double-tap the header of the half-screen panel to restore full screen
        if (cycleHalf && !embedded) {
            headWrap.isClickable = false
            head.setOnTouchListener { _, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_UP) {
                    val now = System.currentTimeMillis()
                    if (lastHeadTapAt > 0L && now - lastHeadTapAt < 400L) {
                        lastHeadTapAt = 0L
                        openFullScreen()
                    } else lastHeadTapAt = now
                }
                false   // do not steal the half-screen resize drag
            }
        }
        headView = headWrap
        root.addView(headWrap)
        // A072: pull-down update panel, directly below the fixed header (height 0 until you pull)
        val pullPanel = UpdatePullPanel(ctx, installCtx = { embedAct ?: host }, textSize = { size() })
        updatePanel = pullPanel
        root.addView(pullPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))
        val upHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        updateHost = upHost
        root.addView(upHost)
        refreshUpdateBanner()

        val banner = TextView(ctx).apply {
            text = "Info mode: a short walkthrough of this tab. Next, Back or Exit, or choose Browse to tap any button."
            setTextColor(0xFF075E54.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 2f)
            setBackgroundColor(0x33128C7E)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = if (InfoMode.on) View.VISIBLE else View.GONE
        }
        infoBanner = banner
        root.addView(banner)

        // A072: pulling down at the top stretches the update panel; releasing only opens or collapses it
        val scroll = UpdatePullScrollView(
            ctx,
            canPull = { !InfoMode.on && !prefs.locked && !updateBusy },
            panel = { updatePanel }
        ).apply { tag = "sinno_panel_scroll" }
        val b = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        scroll.addView(b)
        scroll.setOnScrollChangeListener { _, _, y, _, old -> if (y != old) SwipeRevealRow.closeOpen() }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // A063: Home · Inbox · ＋ Actions pinned at the bottom (app screen and full-height panel only)
        barShown = NavShell.showBar(embedded, m)
        navBar = null
        if (barShown) {
            val bar = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.WHITE)
                elevation = dp(8).toFloat()
                setPadding(dp(6), dp(4), dp(6), dp(4))
                // stay above Android's own navigation buttons / gesture bar
                setOnApplyWindowInsetsListener { v, ins ->
                    @Suppress("DEPRECATION")
                    v.setPadding(dp(6), dp(4), dp(6), dp(4) + ins.systemWindowInsetBottom)
                    ins
                }
            }
            InfoMode.mark(bar, "nav_bar")
            navBar = bar
            root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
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
        // A027: visible 40dp bottom-right grip in the floating card and the half-screen
        // overlay (including the three-state cycle). Full-screen has nothing to squeeze.
        if ((m == "float" || m == "half") && !embedded) {
            grip.setPadding(dp(4), dp(4), dp(4), dp(4))
            val gripRow = LinearLayout(ctx).apply {
                gravity = Gravity.END
                addView(grip, LinearLayout.LayoutParams(dp(40), dp(40)))
            }
            root.addView(gripRow)
        }
        val shell = FrameLayout(ctx)
        shell.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val infoLayer = InfoLayer(ctx)
        shell.addView(infoLayer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        infoLayer.attach(shell, root, overlay = !embedded,
            infoBtn = { infoBtnView },
            scope = { body },
            intro = { TabSettings.introKey(shownTab()) })
        shellView = shell
        applyInfoChrome()
        infoListener?.let { InfoMode.removeOnChange(it) }
        infoListener = { applyInfoChrome() }
        InfoMode.addOnChange(infoListener!!)


        if (embedded) {
            val act = embedAct ?: return
            UiKit.attachRoot(act, shell)
            panelView = shell
            panelParams = null
            return
        }

        // Window size and place for each layout
        val defW = minOf(dp(340), dm.widthPixels - dp(16))
        val defH = (dm.heightPixels * 0.72).toInt()
        val lp = when (m) {
            "full" -> overlayParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            // A037: anchored at the top edge (not the bottom) so the corner grip follows the finger
            "half" -> overlayParams(
                if (prefs.halfW > 0) prefs.halfW else ViewGroup.LayoutParams.MATCH_PARENT,
                if (prefs.halfH > 0) prefs.halfH else dm.heightPixels / 2).apply {
                gravity = Gravity.TOP or Gravity.START
                val h = if (height > 0) height else dm.heightPixels / 2
                y = (if (prefs.halfY >= 0) prefs.halfY else dm.heightPixels - h).coerceIn(0, maxOf(0, dm.heightPixels - dp(220)))
            }
            else -> overlayParams(if (prefs.panelW > 0) prefs.panelW else defW, if (prefs.panelH > 0) prefs.panelH else defH).apply {
                x = (dm.widthPixels - width) / 2
                y = dp(70)
            }
        }
        when (m) {
            "float" -> {
                dragOrTap(handle, lp, onTap = null, onDrop = null, window = shell)
                dragOrTap(title, lp, onTap = null, onDrop = null, window = shell)
                resizeWith(grip, lp, shell, widthToo = true) { prefs.panelW = lp.width; prefs.panelH = lp.height }
            }
            "half" -> {
                // A037: drag the header to move the top edge; drag the ⠿ corner grip to squeeze
                // the height (bottom edge follows the finger) and the width
                resizeWith(handle, lp, shell, widthToo = false, fromTop = true, moveTop = true) { prefs.halfH = lp.height; prefs.halfY = lp.y }
                resizeWith(title, lp, shell, widthToo = false, fromTop = true, moveTop = true) { prefs.halfH = lp.height; prefs.halfY = lp.y }
                resizeWith(grip, lp, shell, widthToo = true) {
                    prefs.halfH = lp.height
                    prefs.halfY = lp.y
                    if (lp.width > 0) prefs.halfW = lp.width
                }
            }
        }
        try {
            wm.addView(shell, lp)
            panelView = shell; panelParams = lp
            if (cycleHalf) raiseIcon()
            if (page == "sleep" || groupGearOpen || sleepNowOpen) setPanelFocusable(true)
        } catch (_: Exception) {
            panelView = null; panelParams = null; body = null
            promptOverlayMissing()
        }
    }

    // Header icons are recoloured when the gear is open/closed
    private fun rebuildHeaderLater() = main.post { rebuildPanel() }

    // [P009] Squeeze: drag the grip (or, in half screen, the header) to change the size
    // A037: moveTop = the top edge follows the finger (window anchored at its top, y changes);
    // the parent is told not to steal the drag, so vertical squeezing is not taken by scrolling.
    private fun resizeWith(h: View, lp: WindowManager.LayoutParams, window: View, widthToo: Boolean,
                           fromTop: Boolean = false, moveTop: Boolean = false, onEnd: () -> Unit) {
        val dm = ctx.resources.displayMetrics
        var sx = 0f; var sy = 0f; var ow = 0; var oh = 0; var oy = 0
        h.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    sx = ev.rawX; sy = ev.rawY
                    ow = if (lp.width > 0) lp.width else window.width
                    oh = if (lp.height > 0) lp.height else window.height
                    oy = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (ev.rawY - sy).toInt()
                    val minH = dp(220)
                    if (moveTop) {
                        val newY = (oy + dy).coerceIn(0, oy + oh - minH)
                        lp.height = (oh - (newY - oy)).coerceIn(minH, dm.heightPixels)
                        lp.y = newY
                    } else {
                        val maxH = if ((lp.gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP)
                            dm.heightPixels - lp.y else dm.heightPixels - dp(40)
                        lp.height = (if (fromTop) oh - dy else oh + dy).coerceIn(minH, maxOf(minH, maxH))
                    }
                    if (widthToo) lp.width = (ow + (ev.rawX - sx).toInt()).coerceIn(dp(240), dm.widthPixels)
                    safeUpdate(window, lp)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { onEnd(); true }
                else -> false
            }
        }
    }

    private fun rebuildPanel() {
        if (!embedded) {
            panelView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
            panelView = null
        }
        buildPanel()
    }

    private fun changeSize(d: Float) {
        val v = TextScale.clamp(size() + d)
        if (prefs.saveTextSize || prefs.savePanelSize) TextScale.commit(ctx, v, persist = true)
        else TextScale.preview(ctx, v)
    }

    fun rebuildFromScale() {
        if (embedded) {
            try { refreshUpdateBanner(); renderBody(); refreshBadge() } catch (_: Exception) {
                rebuildPanel()
            }
            // Full rebuild so paddings and the header follow the new size
            rebuildPanel()
        } else if (panelView != null) {
            rebuildPanel()
        } else if (bubbleView != null) {
            refreshBadge()
        }
    }

    fun applyWindowMode() {
        if (panelView != null || embedded) rebuildPanel()
    }

    // [P010] Main area: gear view, or the tabs Quick actions · Officer · Waiting
    private fun renderBody() {
        val b = body ?: return
        b.removeAllViews()
        paintNav()
        if (prefs.locked) { renderLocked(b); return }
        if (gearOpen) { renderGear(b); return }
        page?.let { renderPage(b, it); return }
        val tabNow = shownTab()
        if (tabNow == NavShell.TAB_HOME) { renderHome(b); applyInfoChrome(); return }
        when (tabNow) {
            NavShell.POSTS -> { CampaignWorkspace.posts(workspaceContext(), b, ::renderBody); applyInfoChrome(); return }
            NavShell.AUDIENCE -> { CampaignWorkspace.audience(workspaceContext(), b); applyInfoChrome(); return }
            NavShell.COLLECTION -> { CampaignWorkspace.collection(workspaceContext(), b, ::renderBody); applyInfoChrome(); return }
        }
        // A065: the small card / half screen open on the compact Actions panel (no tab chips)
        if (!barShown && compactView == ActionsSheet.VIEW_ACTIONS) { renderCompact(b); applyInfoChrome(); return }

        val off = store.officerList()
        val wait = store.waiting()
        val waitRed = store.waitingUnanswered()
        val tabRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val tabs = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val crowdedTabs = NavShell.crowded(ctx.resources.configuration.screenWidthDp, size())
        // A064: on the bar screens the Inbox has three lists in this order: Waiting · Officer · Handled
        val inboxBar = barShown && NavShell.itemFor(tabNow) == NavShell.INBOX
        val handled = if (inboxBar) store.handledRecent() else emptyList()
        val chipDefs = if (inboxBar) listOf(
            NavShell.TAB_WAITING to (InboxLogic.segmentLabel(NavShell.TAB_WAITING, waitRed.size) to "tab_waiting"),
            NavShell.TAB_OFFICER to (InboxLogic.segmentLabel(NavShell.TAB_OFFICER, off.size) to "tab_officer"),
            NavShell.TAB_HANDLED to (InboxLogic.segmentLabel(NavShell.TAB_HANDLED, handled.size) to "tab_handled")
        ) else listOf(
            "quick" to ("⚡ Quick actions" to "tab_quick"),
            "officer" to ("Officer (${off.size})" to "tab_officer"),
            "waiting" to ("Waiting (${waitRed.size})" to "tab_waiting")
        ).filter { (id, _) -> NavShell.itemFor(id) == NavShell.itemFor(tabNow) }
        // A065: compact panel: a "‹ Actions" chip leads back to the Actions panel
        if (!barShown) {
            val back = chip("‹ Actions", false, mint = true) { compactView = ActionsSheet.VIEW_ACTIONS; quickGear = null; SwipeRevealRow.closeOpen(); renderBody() }
            back.minHeight = dp(44)
            back.contentDescription = "Back to Actions"
            InfoMode.mark(back, "compact_back")
            back.minWidth = dp(92)
            tabs.addView(back, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(2), 0, dp(4), 0) })
        }
        chipDefs.forEach { (id, pair) ->
            val (label, help) = pair
            val c = chip(label, tabNow == id, mint = inboxBar || !barShown) { setTab(id); listGearOpen = false; quickGear = null; setPanelFocusable(sleepNowOpen); SwipeRevealRow.closeOpen(); renderBody() }
            InfoMode.mark(c, help)
            // A045: the tab's ⚙ sits small in the chip's top-right corner (no separate gear row)
            c.setPadding(dp(6), dp(9), dp(22), dp(9))
            val tabId = id
            val gid = "tab_$tabId"
            val name = when (tabId) { "quick" -> "Quick actions"; "officer" -> "Officer"; else -> "Waiting" }
            val cell = FrameLayout(ctx)
            cell.addView(c, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val g = gearButton(gid, "$name settings", touch = 36, onChip = tabNow == tabId).apply {
                setPadding(dp(14), dp(4), dp(6), dp(16))
                setOnClickListener {
                    if (tabNow != tabId) { setTab(tabId); listGearOpen = false; quickGear = gid; setPanelFocusable(sleepNowOpen); renderBody() }
                    else toggleQuickGear(gid)
                }
            }
            if (tabId != NavShell.TAB_HANDLED) cell.addView(g, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.END))
            else c.setPadding(dp(6), dp(9), dp(6), dp(9))
            if (crowdedTabs) { c.minWidth = dp(92); tabs.addView(cell, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(2), 0, dp(2), 0) }) }
            else tabs.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        // A066: 360 dp wide or large text: the chips keep their size and the row scrolls sideways instead of squeezing
        if (crowdedTabs) {
            val hs = android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true }
            hs.addView(tabs, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            tabRow.addView(hs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else tabRow.addView(tabs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        b.addView(tabRow)
        addGearPanel(b, "tab_${prefs.panelTab}")
        when (tabNow) {
            "officer" -> {
                if (off.isEmpty()) b.addView(text("Nothing for the Officer.", size(), MUTED, false))
                off.forEach { o ->
                    val joined = store.isJoined(prefs.groupCheckName, o.number, o.name)
                    val unanswered = store.isUnanswered(o.key)
                    b.addView(swipeClearRow(
                        unanswered,
                        "🧑‍💼 " + o.name + if (joined) "  joined" else "",
                        o.question.ifBlank { o.aiReply },
                        onOpen = { WaOpen.open(host, o.number, o.pkg, null) },
                        onClear = { store.officerDone(o.key); renderBody() }
                    ))
                    addReadAloud(b, o.question.ifBlank { o.aiReply })
                    // A064: open the chat, draft a reply (AI, you edit) or resolve the escalation
                    if (barShown) b.addView(inboxActions(o.name,
                        "Open chat" to { WaOpen.open(host, o.number, o.pkg, null) },
                        (if (store.chat(o.key) != null) "Draft reply" to { openApp { UnansweredActivity.openDraft(host, o.key, officer = true) } } else null),
                        clearLabel = "Resolve", help = "inbox_resolve") { store.officerDone(o.key); renderBody() })
                }
            }
            "waiting" -> {
                waitingTools(b, waitRed.size)
                if (wait.isEmpty()) b.addView(text("Nobody is waiting.", size(), MUTED, false))
                wait.forEach { ch ->
                    val joined = store.isJoined(prefs.groupCheckName, ch.number, ch.name)
                    val unanswered = store.isUnanswered(ch.key)
                    val badge = WaitScanState.rowBadge(unanswered, WaitScanState.get(host, ch.key))
                    b.addView(swipeClearRow(
                        unanswered,
                        "$badge " + (if (ch.isNew) "🆕 " else "") + ch.name + if (joined) "  joined" else "",
                        (ch.pending.lastOrNull()?.text ?: "") + " · " + ch.reason,
                        onOpen = { ManualReplyWatch.open(host, ch) },
                        onClear = { store.noteAnswered(ch.key); renderBody() }
                    ))
                    addReadAloud(b, ch.pending.lastOrNull()?.text.orEmpty())
                    // A064: open the chat, review an AI draft, or mark it handled
                    if (barShown && unanswered) b.addView(inboxActions(ch.name,
                        "Open chat" to { ManualReplyWatch.open(host, ch) },
                        "Draft reply" to { openApp { UnansweredActivity.openDraft(host, ch.key) } },
                        clearLabel = "Mark handled", help = "inbox_done") { store.noteAnswered(ch.key); renderBody() })
                    if (ch.reason.isNotBlank()) {
                        val why = text(ch.reason, size() - 2f, UiKit.reasonColor(unanswered), true).apply {
                            typeface = UiKit.reasonTypeface()
                            alpha = 1f
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(dp(8), 0, dp(8), dp(6))
                            setOnClickListener { showFullReason(ch.reason) }
                            setOnLongClickListener { showFullReason(ch.reason); true }
                        }
                        b.addView(why)
                    }
                    if (ch.group) b.addView(groupReplyActions(ch, unanswered))
                }
            }
            NavShell.TAB_HANDLED -> renderHandled(b, handled)
            else -> renderQuick(b)
        }
        applyInfoChrome()
    }

    private fun addReadAloud(b: LinearLayout, message: String) {
        val spokenText = message.trim()
        if (spokenText.isEmpty()) return

        val label = "Read aloud"
        lateinit var button: TextView
        val stop: () -> Unit = {
            val engine = inboxSpeech
            inboxSpeech = null
            stopInboxSpeech = null
            engine?.stop()
            engine?.shutdown()
            button.text = label
        }
        button = pill(label, false) {
            if (!InfoMode.on) {
                val wasReading = stopInboxSpeech === stop
                stopInboxSpeech?.invoke()
                if (!wasReading) {
                    stopInboxSpeech = stop
                    button.text = "Stop reading"
                    inboxSpeech = TextToSpeech(host.applicationContext) { status ->
                        main.post {
                            if (stopInboxSpeech === stop) {
                                val engine = inboxSpeech
                                if (status == TextToSpeech.SUCCESS && engine != null) {
                                    speakInboxMessage(engine, spokenText) { failed ->
                                        if (stopInboxSpeech === stop) {
                                            stop()
                                            if (failed) toast("Could not read this message aloud.")
                                        }
                                    }
                                } else {
                                    stop()
                                    toast("Android text-to-speech is unavailable.")
                                }
                            }
                        }
                    }
                }
            }
        }
        button.minHeight = dp(48)
        button.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                if (stopInboxSpeech === stop) stop()
            }
        })
        b.addView(button)
    }

    private fun speakInboxMessage(engine: TextToSpeech, message: String, finished: (Boolean) -> Unit) {
        val lastId = "inbox-message-end"
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) {
                if (utteranceId == lastId) main.post { finished(false) }
            }
            @Suppress("DEPRECATION")
            override fun onError(utteranceId: String) {
                main.post { finished(true) }
            }
        })

        val limit = TextToSpeech.getMaxSpeechInputLength()
        var start = 0
        while (start < message.length) {
            var end = minOf(start + limit, message.length)
            if (end < message.length) {
                val boundary = message.substring(start, end).indexOfLast { it.isWhitespace() }
                if (boundary > 0) end = start + boundary + 1
                if (Character.isHighSurrogate(message[end - 1])) end--
            }
            val id = if (end == message.length) lastId else "inbox-message-$start"
            if (engine.speak(message.substring(start, end), TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) {
                finished(true)
                return
            }
            start = end
        }
    }

    // A064: one row of Inbox buttons under a chat (each ≥48 dp); the last one clears and asks to confirm
    // when "confirm before clearing" is on (same as Clear / swipe)
    private fun inboxActions(who: String, first: Pair<String, () -> Unit>, second: Pair<String, () -> Unit>?,
                             clearLabel: String, help: String, onClear: () -> Unit): LinearLayout {
        // A066: large text / big system font: the buttons stack (full width) instead of squeezing side by side
        val stack = NavShell.stackButtons(size(), ctx.resources.configuration.fontScale)
        val rowV = LinearLayout(ctx).apply {
            orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(if (stack) dp(8) else dp(28), 0, if (stack) dp(8) else 0, dp(8))
        }
        fun btn(label: String): TextView = TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 2f)
            setTextColor(GREEN_DARK)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply { setColor(MINT); cornerRadius = dp(12).toFloat() }
            contentDescription = "$label, $who"
        }
        val lp = {
            if (stack) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(4)) }
            else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) }
        }
        val a = btn(first.first).apply { setOnClickListener { if (!InfoMode.on) first.second() } }
        InfoMode.mark(a, "inbox_open")
        rowV.addView(a, lp())
        second?.let { (label, act) ->
            val d = btn(label).apply { setOnClickListener { if (!InfoMode.on) act() } }
            InfoMode.mark(d, "inbox_draft")
            rowV.addView(d, lp())
        }
        val c = btn(clearLabel)
        ConfirmClear.bind(c, prefs, clearLabel, overlayHint = !embedded) { onClear() }
        InfoMode.mark(c, help)
        rowV.addView(c, lp())
        return rowV
    }

    // A065: the compact Actions panel (small floating card and half screen): current chat first, then the actions.
    // Every button calls the handler that already exists; only the layout is new.
    private fun renderCompact(b: LinearLayout) {
        val a11y = WaAccessibilityService.instance
        val open = a11y?.readOpenChat()
        val rem = WaAccessibilityService.rememberedChat()?.first
        val chatLine = text(ActionsSheet.chatLine(open?.name, rem), size() + 0.5f, if (open != null) GREEN_DARK else MUTED, true).apply {
            setPadding(dp(4), 0, 0, dp(2))
        }
        InfoMode.mark(chatLine, "compact_chat")
        b.addView(chatLine)
        if (a11y == null) {
            b.addView(pill("Turn on accessibility", true) {
                startAct(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        }
        // one short status line (tap for the details / settings as before)
        val st = AutoReplyLog.statusLine(ctx, prefs, store)
        val sleepNote = SleepSchedule.skipNote(prefs)
        val stLine = text((sleepNote ?: st), size() - 2f, if (sleepNote != null || st.contains("Error:")) RED else MUTED, false).apply {
            setPadding(dp(4), 0, 0, dp(6)); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { if (st.contains("Error:") && prefs.lastAutoErrorText.isNotBlank()) showAutoErrorSheet() else openGear("send") }
        }
        InfoMode.mark(stLine, "auto_reply_status")
        b.addView(stLine)
        val running = GroupAddAfterReply.workActive(ctx) || groupCheck?.running == true
        val waitN = store.waitingUnanswered().size
        val offN = store.officerList().size
        ActionsSheet.items(open != null, running, prefs.quickAction("reply"), prefs.quickAction("course")).forEach { id ->
            val label = if (id == ActionsSheet.REPLY && quickBusy) "Writing…" else ActionsSheet.label(id, waitN, offN, prefs.autoSendScreen)
            val primary = id == ActionsSheet.REPLY || id == ActionsSheet.STOP
            val v = pill(label, primary, dark = true) {
                when (id) {
                    ActionsSheet.STOP -> stopInviting()
                    ActionsSheet.REPLY -> withOpenChat { screenReply(courseOnly = false) }
                    ActionsSheet.COURSE -> withOpenChat { screenReply(courseOnly = true) }
                    ActionsSheet.INBOX -> { compactView = ActionsSheet.VIEW_INBOX; renderBody() }
                    ActionsSheet.MORE -> { compactView = ActionsSheet.VIEW_MORE; renderBody() }
                    else -> openFullScreen()
                }
            }
            v.minHeight = dp(48)
            v.contentDescription = label.replace(Regex("^[^A-Za-z]+"), "")
            if (id == ActionsSheet.STOP) v.background = GradientDrawable().apply { setColor(RED); cornerRadius = dp(12).toFloat() }
            if (id == ActionsSheet.REPLY || id == ActionsSheet.COURSE) styleQuickAction(v, busy = quickBusy)
            InfoMode.mark(v, when (id) {
                ActionsSheet.STOP -> "stop_inviting"
                ActionsSheet.REPLY -> "reply"
                ActionsSheet.COURSE -> "course"
                ActionsSheet.INBOX -> "compact_inbox"
                ActionsSheet.MORE -> "compact_more"
                else -> "compact_open_app"
            })
            b.addView(v)
            if (id == ActionsSheet.COURSE || (id == ActionsSheet.REPLY && !prefs.quickAction("course"))) {
                if (open == null && a11y != null) noChatHint(b)
            }
        }
        // A073: settings for the extra floating buttons (also: long-press the floating icon)
        val fb = pill("⚙  Floating buttons", false, dark = true) { FloatButtonsActivity.open(host) }
        fb.minHeight = dp(44)
        InfoMode.mark(fb, "fb_settings")
        b.addView(fb)
    }

    // A064: Inbox → Handled: what was replied, marked handled or resolved in the last 7 days. Tap opens the chat.
    private fun renderHandled(b: LinearLayout, list: List<InboxLogic.Handled>) {
        if (list.isEmpty()) {
            b.addView(text("Nothing handled in the last ${InboxLogic.HANDLED_DAYS} days.", size(), MUTED, false))
            return
        }
        b.addView(text("Replied, marked handled or resolved in the last ${InboxLogic.HANDLED_DAYS} days. Tap to open the chat.",
            size() - 2f, MUTED, false).apply { setPadding(0, 0, 0, dp(6)) })
        val now = System.currentTimeMillis()
        list.forEach { h ->
            val r = row(h.name, "✓ " + h.how + " · " + InboxLogic.ago(now, h.at), { WaOpen.open(host, h.number, h.pkg, null) }, false)
            r.minimumHeight = dp(48)
            r.contentDescription = h.name + ", " + h.how + ", " + InboxLogic.ago(now, h.at)
            InfoMode.mark(r, "tab_handled")
            b.addView(r)
        }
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
                startAct(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
        addQuietBanner(head)
        // A055: while any invite or group-check work is running or queued, a red "⏹ Stop inviting" button
        if (GroupAddAfterReply.workActive(ctx) || groupCheck?.running == true) {
            val queued = GroupAddAfterReply.queued(ctx)
            val stopBtn = pill(STOP_LABEL, true) { stopInviting() }.apply {
                setBackground(GradientDrawable().apply { setColor(RED); cornerRadius = dp(12).toFloat() })
                contentDescription = "$STOP_LABEL ($queued waiting)"
            }
            InfoMode.mark(stopBtn, "stop_inviting")
            head.addView(stopBtn)
        }
        if (prefs.checkInviteAfterReply) {
            val pauseBtn = pill(if (prefs.invitesPaused) RESUME_LABEL else PAUSE_LABEL, false) {
                if (InfoMode.on) return@pill
                prefs.invitesPaused = !prefs.invitesPaused
                if (!prefs.invitesPaused) GroupAddAfterReply.resume(ctx)
                toast(if (prefs.invitesPaused) "Invites paused: the Group check stays on" else "Invites resumed")
                renderBody()
            }
            InfoMode.mark(pauseBtn, "pause_invites")
            head.addView(pauseBtn)
        }
        // A018: the ONE place that says whether SINNO is sleeping (it used to repeat in three places)
        val sleepingNow = SleepSchedule.skipNote(prefs) != null
        val sleepLine = text(SleepSchedule.statusLine(prefs) ?: "Sleep schedule is off",
            size() - 1f, if (sleepingNow) RED else MUTED, sleepingNow).apply { setPadding(0, dp(6), 0, 0) }
        InfoMode.mark(sleepLine, "sleep_card_gear")
        sleepLine.setOnClickListener { openGear("sleep") }
        head.addView(sleepLine)
        val st = AutoReplyLog.statusLine(ctx, prefs, store)
        // A054: an error on the Auto-reply status line is tappable: it opens the details sheet
        // errors recorded before A054 are not saved separately: take the newest one from the auto-reply log
        if (st.contains("Error:") && prefs.lastAutoErrorText.isBlank()) {
            AutoReplyLog.load(ctx).firstOrNull { it.outcome == "ERR" }?.let { e ->
                prefs.lastAutoErrorText = e.detail
                prefs.lastAutoErrorChat = e.chat
                prefs.noteAutoErrorTime(e.time)
            }
        }
        val autoErr = st.contains("Error:") && prefs.lastAutoErrorText.isNotBlank()
        val autoStale = autoErr && StatusExplain.isStale(prefs.lastAutoErrorAt, prefs.lastAutoErrorVersion,
            AppVersion.installedLabel(ctx), System.currentTimeMillis())
        val stLine = text(st + (if (autoErr) StatusExplain.HINT + (if (autoStale) " " + StatusExplain.staleTag(prefs.lastAutoErrorVersion, AppVersion.installedLabel(ctx)) else "") else ""),
            size() - 1f,
            if (autoStale) MUTED else if (st.contains("Error:")) RED else if (st.contains("Paused") || st.contains("Off")) MUTED else GREEN_DARK,
            false).apply { setPadding(0, dp(6), 0, 0) }
        InfoMode.mark(stLine, if (autoErr) "auto_error_details" else "auto_reply_status")
        stLine.setOnClickListener { if (autoErr) showAutoErrorSheet() else openGear("send") }
        head.addView(stLine)
        quickStatus?.let { head.addView(text(it, size() - 1f, INK, false).apply { setPadding(0, dp(6), 0, 0) }) }
        // A041: what the after-reply group check last did
        // A054: tappable, with a "› Details" hint; an old result is greyed out and marked
        prefs.lastGroupCheckLine.takeIf { it.isNotBlank() }?.let { line ->
            val at = prefs.lastGroupCheckAt
            val cur = AppVersion.installedLabel(ctx)
            val stale = StatusExplain.isStale(at, prefs.lastGroupCheckVersion, cur, System.currentTimeMillis())
            val problem = StatusExplain.groupProblem(StatusExplain.splitGroupLine(line).what)
            val gl = text(line + (if (at > 0) " · " + SleepSchedule.dateTime(at, prefs) else "") + StatusExplain.HINT +
                (if (stale) " " + StatusExplain.staleTag(prefs.lastGroupCheckVersion, cur) else ""), size() - 2f,
                if (stale) MUTED else if (problem) RED else MUTED, false).apply { setPadding(0, dp(6), 0, 0) }
            gl.minHeight = dp(40)
            InfoMode.mark(gl, "group_check_status")
            gl.setOnClickListener { showGroupCheckSheet() }
            head.addView(gl)
        }
        // A049: what the last photo read did, with a one-tap fix when the photo could not be read
        prefs.photoStatusLine.takeIf { it.isNotBlank() }?.let { line ->
            val failed = line.startsWith("Photo not read")
            val pl = text(line + " · " + SleepSchedule.dateTime(prefs.photoStatusAt, prefs), size() - 2f,
                if (failed) RED else MUTED, false).apply { setPadding(0, dp(6), 0, 0) }
            InfoMode.mark(pl, "photo_status")
            head.addView(pl)
            when (prefs.photoStatusFix) {
                ImageUtil.FIX_PERMISSION -> head.addView(pill("Open photo permission settings", false) {
                    startAct(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + host.packageName)))
                })
                ImageUtil.FIX_AUTODOWNLOAD -> head.addView(pill("Open WhatsApp (Settings → Storage and data)", false) {
                    val pm = host.packageManager
                    val i = pm.getLaunchIntentForPackage(prefs.photoStatusPkg)
                        ?: pm.getLaunchIntentForPackage(WaListenerService.WA)
                        ?: pm.getLaunchIntentForPackage(WaListenerService.WAB)
                    if (i != null) startAct(i) else toast("WhatsApp is not installed")
                })
            }
        }
        prefs.lastScanLine.takeIf { it.isNotBlank() }?.let { line ->
            val sl = text(line + " · " + SleepSchedule.dateTime(prefs.lastScanAt, prefs), size() - 2f,
                if (line.contains("failed") || line.contains("couldn't")) RED else MUTED, false).apply { setPadding(0, dp(6), 0, 0) }
            InfoMode.mark(sl, "scan_chats")
            head.addView(sl)
        }
        addPostCheckViews(head)
        // A053: the status card's ⚙ (top right) opens its settings: quiet hours windows, random delay, sleep, send mode
        b.addView(cardWithGear(head, "status", "Status, quiet hours and sleep settings"),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, 0, 0, dp(10)) })
        addGearPanel(b, "status")
        // A070: Customer buttons (the menu customers reply to with a number) – its own screen, separate from these Quick actions
        val cbBtn = pill("🧾 Customer buttons" + (if (prefs.cbOn) " · on" else " · off"), false) {
            if (InfoMode.on) return@pill
            startAct(Intent(ctx, CustomerButtonsActivity::class.java))
        }
        cbBtn.contentDescription = "Customer buttons, " + (if (prefs.cbOn) "on" else "off")
        InfoMode.mark(cbBtn, "customer_buttons")
        b.addView(cbBtn)
        b.addView(checkInviteQuickCard(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, 0, 0, dp(10)) })
        addGearPanel(b, "groupcard")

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
                withOpenChat { screenReply(courseOnly = false) }
            }
            styleQuickAction(reply, busy = quickBusy)
            reply.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, dp(4), 0) }
            // (A053: the ⚙ for both reply buttons is inside Reply now, top right)
            InfoMode.mark(reply, "reply")
            replyRow.addView(reply)
            val replyNow = pill(if (quickBusy) "Writing…" else "Reply now", true) {
                withOpenChat { replyNowOpen() }
            }
            val waitingOpen = open != null && store.waitingUnanswered().any { it.name.equals(open.name, true) }
            styleQuickAction(replyNow, busy = quickBusy)
            InfoMode.mark(replyNow, "reply_now")
            replyRow.addView(withGear(replyNow, "reply", "SINNO reply and Reply now settings", onDark = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            b.addView(replyRow)
            addGearPanel(b, "reply")
            if (waitingOpen) {
                b.addView(text("This chat is waiting. Reply now writes the answer into WhatsApp.",
                    size() - 2f, INK, false).apply { setPadding(dp(4), dp(2), 0, dp(4)) })
            }
            if (!chatOpen) {
                // A039: buttons stay full-opacity; a muted hint explains why a tap may ask you to open a chat
                noChatHint(b)
                if (embedded && WaAccessibilityService.rememberedChat() == null) b.addView(pill("Open WhatsApp", false) { openWhatsApp() })
            }
        }
        if (prefs.quickAction("course")) {
            val course = pill("🔗  Send course link", false) { withOpenChat { screenReply(courseOnly = true) } }
            styleQuickAction(course, busy = quickBusy)
            InfoMode.mark(course, "course")
            b.addView(gearRow(course, "course", "Send course link settings"))
            addGearPanel(b, "course")
            if (open == null && !prefs.quickAction("reply")) {
                noChatHint(b)
            }
        }
        if (prefs.quickAction("pause")) {
            val mins = PauseLen.minutesNow(prefs)
            val pauseBtn = pill("⏸  " + PauseLen.buttonLabel(prefs), false) {
                    val name = openChatName() ?: return@pill toast("Open a chat in WhatsApp first")
                    svc?.pauseByName(name, mins)
                    quickStatus = "AI paused ${PauseLen.label(prefs.pauseChatMinutes)} for $name"
                    renderBody()
                }
            InfoMode.mark(pauseBtn, "pause")
            b.addView(gearRow(pauseBtn, "pause", "Pause AI settings"))
            addGearPanel(b, "pause")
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
            b.addView(gearRow(wake, "sleep", "Sleep and quiet hours settings"))
        } else {
            val slp = pill("😴  Sleep now until…", false) {
                sleepNowOpen = !sleepNowOpen
                setPanelFocusable(sleepNowOpen)
                renderBody()
            }
            InfoMode.mark(slp, "sleep_now")
            b.addView(gearRow(slp, "sleep", "Sleep and quiet hours settings"))
        }
        addGearPanel(b, "sleep")
        if (sleepNowOpen && !SleepSchedule.overrideActive(prefs)) b.addView(sleepNowPicker())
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
            b.addView(gearRow(offBtn, "officer", "Officer list settings"))
            addGearPanel(b, "officer")
        }
        if (prefs.quickAction("scan")) {
            val scanning = ChatScan.busy
            val scanBtn = pill(if (scanning) "🔎  Scanning chats…" else "🔎  Scan unanswered chats", false) { startScan() }
            InfoMode.mark(scanBtn, "scan_chats")
            b.addView(gearRow(scanBtn, "scan", "Scan unanswered chats settings"))
            addGearPanel(b, "scan")
            scanProgress?.let { b.addView(progressView(it)) }
            if (scanning) b.addView(pill("■  Stop scan", false) { scanRun?.requestStop(); scanProgress = ChatScan.Progress(0, 0, "Stopping…"); renderBody() })
            else if (prefs.lastScanLine.startsWith("⚠")) b.addView(pill("▶  Continue scan", false) { startScan() })
        }
        // Check WhatsApp group
        val groupBtn = pill(if (groupCheck?.running == true) "👥  Checking group…" else "👥  Check WhatsApp group", false) {
                startGroupCheck()
            }
        InfoMode.mark(groupBtn, "group_check")
        b.addView(gearRow(groupBtn, "group", "Check WhatsApp group settings"))
        addGearPanel(b, "group")
        // A050: send the group invite (our text with the link) to the open chat, on demand
        val inviteNowBtn = pill("✉  Send group invite now", false) { sendGroupInviteNow() }
        InfoMode.mark(inviteNowBtn, "group_invite_now")
        b.addView(inviteNowBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), 0, 0) })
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
                setOnCheckedChangeListener { _, on -> prefs.enabled = on; toast(if (on) "Auto-reply ON" else "Auto-reply OFF"); svc?.onAutoReplyToggled() }
            }
            InfoMode.mark(sw, "auto_reply")
            val swRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            swRow.addView(sw, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            swRow.setPadding(0, 0, dp(30), 0)
            box.addView(swRow)
            if (quickGear == "auto") box.addView(gearPanels.build("auto"))
            b.addView(cardWithGear(box, "auto", "Auto-reply settings"), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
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
        wrap.addView(replyDelayCard())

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

    // A053: the Group check card only SHOWS the state: on or off, and "Invitation only · 2 groups".
    // The on/off switch, the two tick boxes and the group list are inside its ⚙ (top right).
    private fun checkInviteQuickCard(): FrameLayout {
        val card = card()
        val on = prefs.checkInviteAfterReply
        val title = text("👥  Group check: " + if (on) "On" else "Off", size(), if (on) GREEN_DARK else MUTED, true)
        title.contentDescription = GroupInvitePolicy.SWITCH_LABEL + ": " + if (on) "on" else "off"
        InfoMode.mark(title, "check_invite_after_reply")
        card.addView(title)
        val summary = GroupList.summary(on, prefs.inviteIfNotJoined == GroupInvitePolicy.LINK,
            prefs.inviteIfNotJoined == GroupInvitePolicy.ADD, prefs.inviteGroups)
        val sumLine = text(summary, size() - 1f, MUTED, false).apply { setPadding(0, dp(4), 0, 0) }
        InfoMode.mark(sumLine, "group_card_summary")
        card.addView(sumLine)
        if (on && GroupInvitePolicy.needsInviteLink(true, prefs.inviteIfNotJoined) &&
            GroupList.withLink(GroupList.selected(prefs.inviteGroups)).isEmpty()
        ) {
            card.addView(text("Add the group invite link — required to send an invite.",
                size() - 2f, RED, true).apply { setPadding(0, dp(6), 0, dp(4)) })
            val add = pill("Add invite link", true) { toggleQuickGear("groupcard") }
            InfoMode.mark(add, "invite_link_warning")
            card.addView(add)
        }
        return cardWithGear(card, "groupcard", "Group check settings")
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
            "invited" -> {
                val note = postCheckNote ?: "Invite already sent"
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
        // A040: the one after-each-reply switch queues the check/invite (delays, sleep, quiet hours)
        if (prefs.checkInviteAfterReply) {
            when (val skip = skipPostReplyReason(name, pkg)) {
                "joined" -> {
                    val g = store.joinedGroupName(postCheckNumber, name, prefs.groupCheckName)
                        ?: prefs.groupCheckName
                    postCheckPhase = "joined"
                    postCheckNote = "Already in $g"
                    GroupAddAfterReply.status(ctx, name, InviteGuard.onePersonLine(g))
                }
                "group", "info" -> {
                    postCheckPhase = null
                    postCheckNote = null
                    GroupAddAfterReply.status(ctx, name,
                        if (skip == "group") "skipped – group chat" else "skipped – Info mode is on")
                }
                else -> {
                    if (store.invitedGroupName(postCheckNumber, name) != null) {      // A057: invited to ANY group
                        postCheckPhase = "invited"
                        postCheckNote = "Invite already sent"
                        GroupAddAfterReply.status(ctx, name, InviteGuard.invitedLine(store.invitedGroupName(postCheckNumber, name) ?: "a SINNOVATE group"))
                        return
                    }
                    val key = store.keyForName(name, pkg)
                    GroupAddAfterReply.enqueue(
                        ctx, prefs, store, key, name, postCheckNumber, pkg, isGroup = false
                    )
                    postCheckPhase = "checking"
                    postCheckNote = "Will check ${prefs.groupCheckName} and invite if not joined…"
                }
            }
            return
        }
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
        if (!prefs.checkInviteAfterReply && prefs.postReplyGroupCheck == "off") return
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
                        svc?.markSentByName(name)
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

    // A055: "⏹ Stop inviting": cancel the running step safely, clear the queue, log "stopped by user"
    private fun stopInviting() {
        if (InfoMode.on) return
        groupCheck?.requestStop()
        val dropped = GroupAddAfterReply.stopAll(ctx)
        inviteResendFor = null
        quickStatus = "⏹ Stopped by user: the current step was cancelled and $dropped waiting check(s) were cleared"
        toast("Stopped inviting")
        refreshStopFloater()
        if (body != null) renderBody()
    }

    // A055: after a manual tap that was refused ("already in the group" / "saved contact"), the next tap forces it
    private fun askSecondTap(name: String, row: GroupCheck.Row): Boolean {
        val why = when (row.outcome) {
            "already in group" -> "$name is already in ${row.detail.ifBlank { "the group" }} – no invite."
            SavedContact.OUTCOME -> "$name is a saved contact – no invite."
            "already invited" -> "$name: ${row.detail.ifBlank { "invite already sent – no invite (one group per person)" }}."
            else -> return false
        }
        inviteResendFor = name
        quickStatus = "$why Tap Send group invite now again to send it anyway."
        store.log(name, "INFO", if (row.outcome == SavedContact.OUTCOME) SavedContact.LINE else "already in group – no invite")
        GroupAddAfterReply.status(ctx, name, if (row.outcome == SavedContact.OUTCOME) SavedContact.LINE else "already in ${row.detail} – no invite")
        toast(why)
        renderBody()
        return true
    }

    // A050: manual "Send group invite now" for the open 1-to-1 chat. Asks before inviting twice.
    private var inviteResendFor: String? = null
    private val STOP_LABEL = "⏹ Stop inviting"
    private val PAUSE_LABEL = "⏸ Pause invites"
    private val RESUME_LABEL = "▶ Resume invites"

    private fun sendGroupInviteNow() {
        if (InfoMode.on) return
        if (groupCheck?.running == true || GroupCheck.busy) { toast("A group check is already running"); return }
        val a11y = WaAccessibilityService.instance ?: return toast("Turn on SINNO accessibility first")
        val chat = a11y.readOpenChat() ?: return toast("Open the customer's chat in WhatsApp first")
        if (a11y.isLikelyGroupChat()) return toast("This is a group chat – open the customer's 1-to-1 chat")
        val ticked = GroupList.selected(prefs.inviteGroups)
        if (GroupList.withLink(ticked).isEmpty()) {
            toast("Add the group invite link first")
            quickGear = "groupcard"; setPanelFocusable(true); renderBody()
            return
        }
        val name = chat.name
        val fromStore = store.waiting().firstOrNull { it.name.equals(name, true) }
            ?: store.allPeople().firstOrNull { it.name.equals(name, true) }
        val number = fromStore?.number ?: WaOpen.numberFromName(name)
        val group = GroupList.names(ticked)
        val force = inviteResendFor.equals(name, true)
        if (!force && GroupAddAfterReply.pendingGroups(prefs, store, number, name).isEmpty()) {
            inviteResendFor = name
            quickStatus = "$name was already invited to $group. Tap Send group invite now again to send it once more."
            renderBody()
            return
        }
        inviteResendFor = null
        quickStatus = "Sending the group invite to $name…"
        renderBody()
        val run = GroupCheck(host, prefs, store, onProgress = { }, onDone = { })
        groupCheck = run
        run.sendInviteNow(name, number, chat.pkg, force) { row ->
            groupCheck = null
            if (askSecondTap(name, row)) return@sendInviteNow
            val line = if (row.outcome == "invite sent") "Group invite sent to $name"
                else "Group invite NOT sent to $name: ${row.detail.ifBlank { row.outcome }}"
            quickStatus = line
            store.log(name, "INFO", line)
            GroupAddAfterReply.status(ctx, name, if (row.outcome == "invite sent") "invite sent (you tapped Send group invite now)"
                else "invite NOT sent – ${row.detail.ifBlank { row.outcome }}")
            toast(line)
            renderBody()
        }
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
        postCheckNote = if (add) "Adding to ${GroupList.names(prefs.inviteGroups)}…" else "Checking WhatsApp group…"
        renderBody()
        val run = GroupCheck(host, prefs, store, onProgress = { }, onDone = { })
        groupCheck = run
        run.startOne(name, postCheckNumber, pkg, checkOnly = !add, alreadyOpen = true, forceAdd = add) { row ->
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
                    postCheckNote = "Added to ${GroupList.names(prefs.inviteGroups)}"
                }
                "invite sent" -> {
                    postCheckPhase = "joined"
                    postCheckNote = "Invite sent for ${GroupList.names(prefs.inviteGroups)}" +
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
        WaAccessibilityService.instance?.readOpenChat()?.name ?: svc?.lastChat()?.second

    // [P012] AI reply (or course link) for the open chat → typed into WhatsApp → sent if allowed
    // A073: sendOverride = a floating button's own send mode (null = SINNOGRAM's setting); notify = also toast the result
    private fun screenReply(courseOnly: Boolean, sendOverride: Boolean? = null, notify: Boolean = false) {
        if (quickBusy) { if (notify) toast("SINNO is still writing – wait a moment"); return }
        val autoSend = sendOverride ?: prefs.autoSendScreen
        val a11y = WaAccessibilityService.instance ?: return toast("Turn on SINNO accessibility first")
        val chat = a11y.readOpenChat() ?: return toast("Open a chat in WhatsApp first")
        if (prefs.apiKey(prefs.provider).isBlank()) return toast("Add an API key in Settings first")
        var hist = chat.messages.map { AiClient.Msg(if (it.first) "assistant" else "user", it.second) }
        if (hist.none { it.role == "user" }) {
            hist = store.history(store.keyForName(chat.name, chat.pkg))
            if (hist.isEmpty()) return toast("No customer message visible – scroll to the latest messages")
        } else {
            // A018: include earlier unanswered messages SINNO stored that have scrolled off screen
            hist = FollowUp.mergeVisible(hist, store.history(store.keyForName(chat.name, chat.pkg)))
        }
        quickBusy = true
        val sleepNote = SleepSchedule.skipNote(prefs)
        quickStatus = if (sleepNote != null)
            "$sleepNote – you tapped reply, so SINNO will still write for ${chat.name}."
        else "SINNO is writing for ${chat.name}…"
        renderBody()
        if (notify) toast("SINNO is writing for ${chat.name}…")
        io.execute {
            try {
                CourseData.refreshIfStale(prefs)
                val system = AiClient.systemFor(prefs, chat.name, false, hist) +
                    FollowUp.directive(FollowUp.trailing(hist)) + if (courseOnly)
                    "\nTASK NOW: reply with one or two short sentences and the single most relevant course link " +
                    "from the knowledge base (the course the customer asks about or the advert they came from)." else ""
                val (prov, raw) = AiClient.askWithFallback(prefs, system, hist)
                val (text0, officer) = AiClient.splitOfficer(raw)
                val text = Profile.withSignature(prefs, text0)
                main.post {
                    val key = store.keyForName(chat.name, chat.pkg)
                    if (officer) store.noteOfficer(key, chat.name, chat.pkg,
                        chat.messages.lastOrNull { !it.first }?.second ?: "", text)
                    if (autoSend) svc?.markSentByName(chat.name)
                    // A041: quote the customer's message if it is not the newest bubble
                    val answering = chat.messages.lastOrNull { !it.first }?.second
                    a11y.fillAndSend(text, autoSend, quote = answering) { msg ->
                        quickBusy = false
                        quickStatus = "$msg: $text"
                        if (notify) toast(if (msg == "Sent") "Sent to ${chat.name}" else msg)
                        if (msg == "Sent") {
                            store.add(key, "assistant", text, prefs.historySize)
                            store.answeredByName(chat.name)
                            store.log(chat.name, "OUT", "[open chat] $text")
                            onReplyActuallySent(chat.name, chat.pkg, text)
                            ReplyReview.record(ctx, chat.name, null, chat.pkg, hist, text, prov, "quick reply on screen")
                        } else if (!autoSend && msg.startsWith("Reply written")) {
                            beginWatchManualSend(chat.name, chat.pkg, text, key)
                        }
                        renderBody()
                    }
                }
            } catch (e: Exception) {
                main.post {
                    quickBusy = false; quickStatus = "AI failed: ${e.message}"; renderBody()
                    if (notify) toast("AI failed: " + AutoReplyLog.scrub(e.message))
                }
            }
        }
    }

    // A027: start the shared install flow at once (spinner + notification), from any
    // overlay or embedded button. Does not wait for Settings to come to the front.
    private fun beginInstall(retry: Boolean = false) {
        val act = embedAct
        val ctx = act ?: host
        UpdateProgress.requestNotifications(ctx)
        if (retry) UpdateProgress.retry(ctx) else UpdateProgress.installLatest(ctx)
        refreshUpdateBanner()
        renderBody()
    }

    // A027: Reply now on the open chat — uses the listener's on-screen path (guards,
    // draft vs send, no double-send). Visible status: "SINNO is replying…".
    private fun replyNowOpen() {
        val a11y = WaAccessibilityService.instance ?: return toast("Turn on SINNO accessibility first")
        val chat = a11y.readOpenChat() ?: return toast("Open a chat in WhatsApp first")
        val listener = svc ?: WaListenerService.instance
        if (listener == null) return toast("Grant notification access so SINNO can reply")
        quickBusy = true
        quickStatus = "SINNO is replying…"
        renderBody()
        listener.replyNowOnScreen { msg ->
            main.post {
                quickBusy = false
                quickStatus = msg
                renderBody()
            }
        }
    }

    fun noteScreenReply(msg: String) {
        main.post {
            quickStatus = msg
            renderBody()
        }
    }

    // [P013] Gear: everything that used to be on the panel, plus quick-action settings
    // A019: open the one main gear sheet, optionally scrolled to a section or with search focused
    fun openGear(section: String? = null, focusSearch: Boolean = false) {
        closeSheet()
        gearOpen = false
        page = null
        if (focusSearch || section == "search") openApp { SettingsActivity.openSearch(host) }
        else {
            val filter = section?.let { TabSettings.filterOwning(it) } ?: TabSettings.filterForTab(shownTab())
            openApp { SettingsActivity.open(host, section, filter) }
        }
    }

    private fun scrollPanelTo(v: View) {
        var p: Any? = v.parent
        while (p != null && p !is ScrollView) p = (p as? View)?.parent
        val sc = p as? ScrollView ?: return
        sc.post {
            val a = IntArray(2); val b = IntArray(2)
            v.getLocationOnScreen(a)
            sc.getLocationOnScreen(b)
            sc.smoothScrollTo(0, (sc.scrollY + a[1] - b[1] - dp(8)).coerceAtLeast(0))
        }
    }

    // One clearly divided, optionally collapsible section in the main gear
    private fun addGearSection(
        parent: LinearLayout, id: String, icon: String, title: String, help: String, keywords: String,
        query: String, fill: (LinearLayout) -> Unit
    ): LinearLayout? {
        val box = card()
        box.tag = "gear_$id"
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        head.addView(text(icon, size() + 2f, GREEN, true).apply { setPadding(0, 0, dp(8), 0) })
        head.addView(text(title, size() + 1f, GREEN, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val collapsed = id in gearCollapsed && query.isBlank()
        val chev = text(if (collapsed) "▸" else "▾", size(), GREEN_DARK, true)
        head.addView(chev)
        InfoMode.mark(head, help)
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fill(body)
        head.setOnClickListener {
            if (gearQuery.isNotBlank()) return@setOnClickListener
            if (id in gearCollapsed) gearCollapsed.remove(id) else gearCollapsed.add(id)
            renderBody()
        }
        box.addView(head)
        box.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                .apply { setMargins(0, 0, 0, dp(10)) }
            setBackgroundColor(0x33128C7E)
        })
        box.addView(body)
        if (collapsed) body.visibility = View.GONE
        parent.addView(box)
        return box
    }

    // [P013] The one settings sheet: every option the small gears used to open, in clear sections
    private fun renderGear(b: LinearLayout) {
        b.addView(pill("‹  Back to tabs", false) { gearOpen = false; gearFocus = null; rebuildPanel() })
        val empty = text("No settings match. Clear the search (✕) or try another word.",
            size() - 1f, MUTED, true).apply {
            setPadding(0, dp(16), 0, dp(12))
            visibility = View.GONE
        }
        InfoMode.mark(empty, "search_empty")

        val searchRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0x55128C7E)
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(0, dp(8), 0, dp(8)) }
        }
        val input = EditText(ctx).apply {
            hint = "Search settings"
            setText(gearQuery)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size())
            setBackgroundColor(Color.TRANSPARENT)
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            tag = "sinno_gear_search"
        }
        val clear = text("✕", size() + 1f, GREEN_DARK, true).apply {
            setPadding(dp(10), dp(4), dp(4), dp(4))
            contentDescription = "Clear search"
            visibility = if (gearQuery.isBlank()) View.GONE else View.VISIBLE
        }
        InfoMode.mark(input, "settings_search")
        InfoMode.mark(clear, "search_clear")
        searchRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(clear)
        b.addView(searchRow)
        b.addView(empty)

        val sections = mutableListOf<View>()
        val q = gearQuery
        fun add(id: String, icon: String, title: String, help: String, keys: String, fill: (LinearLayout) -> Unit) {
            addGearSection(b, id, icon, title, help, keys, q, fill)?.let { sections.add(it) }
        }

        add("send", "🤖", "Auto-reply / Send mode", "send_mode",
            "auto-reply auto reply send mode automatic manual draft course link after replying") { body ->
            body.addView(Switch(ctx).apply {
                text = "Auto-reply"
                isChecked = prefs.enabled
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size())
                typeface = Typeface.DEFAULT_BOLD
                setOnCheckedChangeListener { _, on -> prefs.enabled = on; toast(if (on) "Auto-reply ON" else "Auto-reply OFF"); svc?.onAutoReplyToggled() }
            })
            if (prefs.coexistActive) body.addView(text("Backup mode: Cloud API bot is active", size() - 2f, RED, false))
            val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
            listOf("openai" to "ChatGPT", "claude" to "Claude", "gemini" to "Gemini").forEach { (id, label) ->
                chips.addView(chip(label, prefs.provider == id) {
                    prefs.provider = id
                    if (prefs.apiKey(id).isBlank()) toast("No API key for $label – add it in Settings")
                    renderBody()
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
            }
            body.addView(chips)
            body.addView(pill("Which chats to answer (Settings)", false) {
                openApp { SettingsActivity.open(host, "chats") }
            })
            body.addView(sendModePicker())
        }

        add("ai_jobs", "🧠", "AI jobs", "ai_jobs",
            "ai jobs auto-reply follow-up officer group check course answers photos role") { body ->
            body.addView(text(AutoReplyLog.statusLine(ctx, prefs, store), size() - 1f, INK, false))
            body.addView(pill("Open AI jobs", true) { openGear("ai_jobs") })
        }

        add("ai", "🔑", "AI setup", "ai_setup",
            "ai setup provider api key connect openai chatgpt claude gemini model fallback") { body ->
            for (pv in AiClient.PROVIDERS) {
                val has = prefs.apiKey(pv).isNotBlank()
                val ok = has && prefs.keyVerified(pv)
                body.addView(text(AiClient.label(pv) + ": " + (if (ok) "Connected ✓" else if (has) "key saved" else "not connected"),
                    size() - 1f, if (ok) GREEN_DARK else MUTED, false))
            }
            body.addView(pill("Open AI setup / Connect API", true) { openGear("ai") })
        }

        add("timing", "⏱", "Reply & timing", "reply_delay",
            "reply delay timing wait shortest longest pause") { body ->
            body.addView(replyDelayCard())
            body.addView(pausePicker())
        }

        add("sleep", "😴", "Sleep & quiet hours", "settings_sleep",
            "sleep sleeping night schedule bedtime wake quiet hours mute dnd time format") { body ->
            body.addView(sleepPicker())
            val fmt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            fmt.addView(text("Time format", size(), GREEN_DARK, true).apply { setPadding(0, dp(6), 0, dp(4)) })
            InfoMode.mark(fmt, "time_format")
            val is24 = SleepSchedule.use24h(prefs)
            fmt.addView(radioCard("12-hour (6:29 AM)", "Shows AM / PM", !is24, "time_format") {
                prefs.timeFormat = "12h"; renderBody()
            })
            fmt.addView(radioCard("24-hour (06:29)", "Shows 00:00 – 23:59", is24, "time_format") {
                prefs.timeFormat = "24h"; renderBody()
            })
            body.addView(fmt)
            body.addView(text("Quiet hours", size(), GREEN_DARK, true).apply { setPadding(0, dp(8), 0, dp(4)) })
            body.addView(text("Older setting: no automatic replies between these hours (hour of the clock only).",
                size() - 2f, MUTED, false))
            body.addView(Switch(ctx).apply {
                text = "Quiet hours on"
                isChecked = prefs.quietOn
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
                setOnCheckedChangeListener { _, on -> prefs.quietOn = on }
            })
            val qrow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val qs = EditText(ctx).apply {
                hint = "Start (0–23)"; setText(prefs.quietStart.toString())
                inputType = InputType.TYPE_CLASS_NUMBER; setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            }
            val qe = EditText(ctx).apply {
                hint = "End (0–23)"; setText(prefs.quietEnd.toString())
                inputType = InputType.TYPE_CLASS_NUMBER; setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            }
            qrow.addView(qs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) })
            qrow.addView(qe, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(qrow)
            body.addView(pill("Save quiet hours", false) {
                prefs.quietStart = qs.text.toString().toIntOrNull()?.coerceIn(0, 23) ?: 22
                prefs.quietEnd = qe.text.toString().toIntOrNull()?.coerceIn(0, 23) ?: 7
                toast(if (prefs.quietOn) "Quiet hours %02d:00–%02d:00".format(prefs.quietStart, prefs.quietEnd) else "Quiet hours off")
            })
            if (SleepSchedule.overrideActive(prefs)) {
                val wake = pill("☀  Wake now", false) {
                    prefs.sleepOverrideUntil = 0L
                    toast("Woken – the one-off sleep is cleared")
                    renderBody()
                }
                InfoMode.mark(wake, "wake_now")
                body.addView(wake)
            } else {
                body.addView(sleepNowPicker())
            }
        }

        add("group", "👥", "Group check", "group_gear",
            "group check whatsapp group invite joined add to groups default group") { body ->
            body.addView(groupPicker())
        }

        add("lists", "📑", "Tabs & lists", "tab_gear",
            "tabs lists waiting officer confirm clear answered quick actions") { body ->
            body.addView(text("Show these quick actions:", size() - 1f, MUTED, false))
            listOf("reply" to "SINNO, reply to this chat", "course" to "Send course link",
                "pause" to "Pause AI for this chat", "officer" to "Send to Officer list",
                "scan" to "Scan unanswered chats",
                "toggle" to "Auto-reply ON/OFF").forEach { (id, label) ->
                body.addView(CheckBox(ctx).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, size())
                    isChecked = prefs.quickAction(id)
                    setOnCheckedChangeListener { _, on -> prefs.setQuickAction(id, on) }
                })
            }
            body.addView(listOptionsCard())
        }

        add("text", "Aa", "Text size", "text_size",
            "text size font zoom save size small medium large extra large presets preview") { body ->
            body.addView(text("Makes the text on every SINNOGRAM screen and on this panel larger or smaller. The number is the size in sp, scaled from the default of 16.",
                size() - 2f, MUTED, false))
            val sizeRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val sizeLabel = text("Text size", size() - 1f, MUTED, false)
            InfoMode.mark(sizeLabel, "text_size")
            sizeRow.addView(sizeLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val smaller = iconBtn("▼", "Smaller", GREEN_DARK) { changeSize(-1f) }
            val bigger = iconBtn("▲", "Bigger", GREEN_DARK) { changeSize(1f) }
            InfoMode.mark(smaller, "text_size"); InfoMode.mark(bigger, "text_size")
            sizeRow.addView(smaller)
            sizeRow.addView(text(size().toInt().toString(), size(), INK, true))
            sizeRow.addView(bigger)
            body.addView(sizeRow)
            val preRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            TextScale.PRESETS.forEach { pre ->
                val on = kotlin.math.abs(size() - pre.size) < 0.4f
                val b = pill(pre.label, on) { changeSize(pre.size - size()) }
                InfoMode.mark(b, "text_size_presets")
                preRow.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, dp(4), 0) })
            }
            body.addView(preRow)
            body.addView(text("Preview at ${size().toInt()} sp (scale ${"%.2f".format(size() / TextScale.DEFAULT)}×).",
                size() - 2f, MUTED, false))
            val saveSize = CheckBox(ctx).apply {
                text = "Save size"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
                isChecked = prefs.saveTextSize
                setOnCheckedChangeListener { _, on ->
                    prefs.saveTextSize = on
                    prefs.savePanelSize = on
                    if (on) TextScale.commit(ctx, size(), persist = true)
                }
            }
            InfoMode.mark(saveSize, "save_size")
            body.addView(saveSize)
            body.addView(pill("Reset to Medium (16)", false) {
                if (prefs.saveTextSize) TextScale.commit(ctx, TextScale.DEFAULT, persist = true)
                else TextScale.preview(ctx, TextScale.DEFAULT)
            }.also { InfoMode.mark(it, "text_size") })
        }

        add("window", "▢", "Window size", "window_layout",
            "window size layout half full floating card panel resize") { body ->
            body.addView(text("How the floating panel over other apps is sized. The full-screen view inside the app is unchanged.",
                size() - 2f, MUTED, false))
            listOf(
                "float" to "Floating card",
                "half" to "Half screen",
                "full" to "Full screen"
            ).forEach { (id, label) ->
                val on = prefs.panelMode == id
                body.addView(pill((if (on) "●  " else "○  ") + label, on) {
                    prefs.panelMode = id
                    applyWindowMode()
                })
            }
        }

        add("floating", "◉", "Floating icon", "floater_toggle",
            "floating icon overlay bubble lock screen accessibility display over other apps") { body ->
            body.addView(text("Show on all apps (default), or only while WhatsApp is open.", size() - 2f, MUTED, false))
            listOf("all" to "Show on all apps", "whatsapp" to "WhatsApp only").forEach { (id, label) ->
                val on = prefs.bubbleMode == id
                body.addView(pill((if (on) "●  " else "○  ") + label, on) {
                    prefs.bubbleMode = id
                    renderBody()
                })
            }
            val over = canOverlay(host)
            body.addView(text((if (over) "✔" else "✖") + " Display over other apps", size() - 1f, if (over) GREEN else RED, true)
                .apply { setPadding(0, dp(6), 0, 0) })
            if (!over) {
                body.addView(text("This permission is needed to show the icon over other apps.", size() - 2f, RED, false))
                body.addView(pill("Allow display over other apps", true) { openOverlaySettings() })
            }
            if (prefs.bubbleMode == "whatsapp") {
                val usage = hasUsageAccess(host)
                body.addView(text((if (usage) "✔" else "✖") + " Usage access (to know when WhatsApp is open)", size() - 1f, if (usage) GREEN else RED, true)
                    .apply { setPadding(0, dp(6), 0, 0) })
                if (!usage) body.addView(pill("Allow usage access", true) { openUsageSettings() })
            }
            body.addView(Switch(ctx).apply {
                text = "Also on lock screen"
                isChecked = prefs.bubbleLockScreen
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
                setOnCheckedChangeListener { _, on ->
                    prefs.bubbleLockScreen = on
                    if (on && !LockNotify.canNotify(host)) {
                        toast("Allow notifications so the lock-screen controls can appear")
                        NotifyPrompt.prompt(host, LockNotify.CHANNEL_ID, triggered = true)
                    }
                    LockNotify.sync(host)
                    renderBody()
                }
            })
            body.addView(text("Android will not draw the floating icon over the lock screen. When this is on, a notification on the lock screen opens a SINNO panel there. Customer messages are never shown on the lock screen.",
                size() - 2f, MUTED, false))
            if (prefs.bubbleLockScreen && !LockNotify.canNotify(host)) {
                body.addView(text("✖ Notifications are off — the lock-screen controls cannot appear.", size() - 1f, RED, true))
                body.addView(pill("Allow notifications", true) { NotifyPrompt.prompt(host, LockNotify.CHANNEL_ID, triggered = true) })
            }
            val a11yOn = WaAccessibilityService.instance != null
            body.addView(text((if (a11yOn) "✔" else "✖") + " SINNO accessibility (reply to open chat)", size() - 1f,
                if (a11yOn) GREEN else RED, true).apply { setPadding(0, dp(6), 0, 0) })
            if (!a11yOn) body.addView(pill("Turn on accessibility", true) {
                startAct(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        }

        add("profile", "👤", "Profile", "profile_setup",
            "profile pin lock backup restore export signature photo") { body ->
            body.addView(text(Profile.summary(prefs), size() - 1f, MUTED, false))
            body.addView(pill("Open profile, PIN lock and backup", false) {
                openApp { ProfileActivity.open(host) }
            })
        }

        add("updates", "⬆", "Updates", "update_mode",
            "update version automatic manual check for update") { body ->
            body.addView(text("Installed: SINNOGRAM " + Updater.installedVersion(host), size() - 1f, INK, false))
            updateStatus?.let { msg ->
                body.addView(text(msg, size() - 1f, if (msg.startsWith("Could not")) RED else MUTED, false)
                    .apply { setPadding(0, dp(4), 0, 0) })
            }
            updateModeRows(body)
            val inst = pill(if (UpdateProgress.isBusy) "Installing…" else "Install / Update now", true) {
                if (!UpdateProgress.isBusy) beginInstall()
            }
            inst.isEnabled = !UpdateProgress.isBusy
            body.addView(inst)
            val prog = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            UpdateProgress.attachUi(host, prog, installBtn = null)
            body.addView(prog)
            body.addView(pill(if (updateBusy) "Checking…" else "Check for updates", true) { checkForUpdates() })
        }

        add("shortcuts", "💬", "Latest chat", "tab_quick",
            "draft latest chat pause copy") { body ->
            val last = svc?.lastChat()
            body.addView(text("Latest chat" + (last?.let { ": ${it.second}" } ?: ""), size(), GREEN_DARK, true))
            if (last == null) {
                body.addView(text("No messages yet since the app started.", size() - 1f, MUTED, false))
            } else {
                val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                btns.addView(pill(if (draftBusy) "Writing…" else "✍ Draft reply", true) { draft(last.first, last.second) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) })
                btns.addView(pill("⏸ " + PauseLen.buttonLabel(prefs), false) {
                    val m = PauseLen.minutesNow(prefs)
                    svc?.pauseChat(last.first, m); toast("AI paused ${PauseLen.label(prefs.pauseChatMinutes)} for ${last.second}")
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                body.addView(btns)
                draftText?.let { d ->
                    body.addView(text(d, size(), INK, false).apply {
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        background = GradientDrawable().apply { setColor(GREEN_LIGHT); cornerRadius = dp(10).toFloat() }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { setMargins(0, dp(8), 0, 0) })
                    val r2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
                    r2.addView(pill("📋 Copy", true) {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("reply", d)); toast("Copied – paste it in the chat")
                        minimize()
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) })
                    r2.addView(pill("Clear", false) { draftText = null; renderBody() },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    body.addView(r2)
                }
            }
        }

        add("info", "ℹ", "Info", "info",
            "info help about info mode") { body ->
            body.addView(text("Info mode: the i in the title bar turns this on. Then tap any control to read what it does. Nothing is changed until you leave Info mode.",
                size() - 1f, MUTED, false))
            body.addView(pill(if (InfoMode.on) "Leave Info mode" else "Turn on Info mode", false) {
                if (InfoMode.on) InfoMode.exit() else InfoMode.enter(body, TabSettings.introKey(shownTab()))
                renderBody()
            })
            body.addView(pill("About", false) { openPage("about") })
            if (!embedded) body.addView(pill("Open SINNOGRAM", false) {
                openFullScreen()
            })
        }

        empty.visibility = if (sections.isEmpty() && q.isNotBlank()) View.VISIBLE else View.GONE

        fun applyFilter(query: String) {
            gearQuery = query
            clear.visibility = if (query.isBlank()) View.GONE else View.VISIBLE
            var any = false
            for (s in sections) {
                val hay = SettingsQuery.haystack(s)
                val ok = SettingsQuery.matches(query, hay)
                s.visibility = if (ok) View.VISIBLE else View.GONE
                if (ok) {
                    any = true
                    // keep headers visible: the section header is inside the card; show the whole card
                    if (query.isNotBlank()) {
                        val body = (s as LinearLayout).getChildAt(2)
                        body?.visibility = View.VISIBLE
                    }
                }
            }
            empty.visibility = if (!any && query.isNotBlank()) View.VISIBLE else View.GONE
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { applyFilter(s?.toString() ?: "") }
        })
        clear.setOnClickListener { input.setText(""); input.requestFocus() }
        applyFilter(q)

        if (gearFocus == "search") {
            input.requestFocus()
            setPanelFocusable(true)
        } else if (gearFocus != null) {
            sections.find { it.tag == "gear_${gearFocus}" }?.let { scrollPanelTo(it) }
        }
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
                val mine = Updater.installedVersion(host)
                main.post {
                    updateBusy = false
                    if (Updater.versionNumber(rel.version) <= Updater.versionNumber(mine)) {
                        updateStatus = "You're on the latest version ($mine)"
                        toast(updateStatus!!)
                    } else {
                        updateStatus = "New version available: ${rel.version}"
                        toast(updateStatus!!)
                        SettingsActivity.launchCheck(host)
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
        // unanswered is passed through to the reason/sub line so it stays high-contrast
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
        front.addView(row(title, sub, onOpen, unanswered), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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
        setPadding(dp(6), dp(7), dp(6), dp(7))
        if (active) background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(8).toFloat() }
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(36))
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
            setOnCheckedChangeListener { _, on -> prefs.enabled = on; toast(if (on) "Auto-reply ON" else "Auto-reply OFF"); svc?.onAutoReplyToggled() }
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
            oc.addView(row(o.name, o.question.ifBlank { o.aiReply }, { WaOpen.open(host, o.number, o.pkg, null) }))
        }
        b.addView(oc)

        // Waiting
        val wait = store.waiting()
        val wc = card()
        wc.addView(section("Waiting (${wait.size})", if (wait.isEmpty()) MUTED else GREEN_DARK))
        if (wait.isEmpty()) wc.addView(text("Nobody is waiting.", size() - 1f, MUTED, false))
        wait.take(5).forEach { ch ->
            wc.addView(row(
                (if (ch.isNew) "🆕 " else "") + ch.name,
                ch.pending.lastOrNull()?.text ?: "",
                { WaOpen.open(host, ch.number, ch.pkg, null) }
            ))
        }
        b.addView(wc)

        // Latest chat: draft + pause
        val last = svc?.lastChat()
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
                svc?.pauseChat(last.first, m); toast("AI paused ${PauseLen.label(prefs.pauseChatMinutes)} for ${last.second}")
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
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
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

        if (!embedded) b.addView(pill("Open SINNOGRAM", false) {
            openFullScreen()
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
                val hist = FollowUp.window(store.history(chatKey), prefs.historySize)
                val (_, raw) = AiClient.askWithFallback(prefs,
                    AiClient.systemFor(prefs, name, false, hist) + FollowUp.directive(FollowUp.trailing(hist)), hist)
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
        setTextSize(TypedValue.COMPLEX_UNIT_SP, TextScale.sp(ctx, 18f))
        gravity = Gravity.CENTER
        minWidth = TextScale.space(ctx, 40); minHeight = TextScale.space(ctx, 36)
        setOnClickListener { onClick() }
    }

    private fun card() = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = GradientDrawable().apply {
            setColor(0xFFF7F9FA.toInt()); cornerRadius = dp(14).toFloat(); setStroke(dp(1), 0x33128C7E)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(4), 0, dp(16)) }
    }

    // A066: section titles are headings for TalkBack (jump by heading)
    private fun section(s: String, color: Int) = text(s, size() + 0.5f, color, true).apply {
        setPadding(0, 0, 0, dp(4))
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun row(title: String, sub: String, onClick: () -> Unit, unanswered: Boolean? = null) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(10).toFloat() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(3), 0, dp(3)) }
        addView(text("💬 $title", size(), INK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (sub.isNotBlank()) {
            val col = if (unanswered != null) UiKit.reasonColor(unanswered) else MUTED
            val line = text(sub, size() - 2f, col, unanswered != null).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                alpha = 1f
                if (unanswered != null) typeface = UiKit.reasonTypeface()
            }
            addView(line)
        }
        setOnClickListener { onClick(); minimize() }
    }

    private fun groupReplyActions(ch: ChatStore.Chat, unanswered: Boolean): LinearLayout {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), dp(6))
        }
        val needs = unanswered && (ch.reason == GroupGuard.NEEDS_APPROVAL ||
            (prefs.groupApprovalRequired && !prefs.isGroupAutoAllowed(ch.key, ch.name)))
        if (needs) {
            box.addView(pill("Approve & send", true) {
                val svc = this@FloatingBubble.svc
                if (svc == null || !svc.answerNow(ch.key, { msg -> toast(msg); renderBody() }, approvedByTap = true)) {
                    toast("No live WhatsApp notification – use Draft reply")
                }
            })
            box.addView(pill("Edit", false) {
                WaOpen.open(host, ch.number, ch.pkg, ch.pending.lastOrNull()?.text)
                ManualReplyWatch.start(host, ch.key, ch.name)
            })
            box.addView(pill("Dismiss", false) { store.noteAnswered(ch.key); renderBody() })
        }
        val allowed = prefs.isGroupAutoAllowed(ch.key, ch.name)
        val lab = if (allowed) "Don't auto-reply in this group" else "Allow auto-reply for this group"
        box.addView(pill(lab, false) {
            if (!allowed) {
                android.app.AlertDialog.Builder(host)
                    .setTitle("Allow auto-reply in this group?")
                    .setMessage("SINNO will automatically reply in “${ch.name}” without asking each time (still subject to quiet hours, the ignore list and other rules). “Reply in group chats” must also be on.")
                    .setPositiveButton("Allow") { _, _ ->
                        prefs.setGroupAutoAllowed(ch.key, ch.name, true)
                        toast("Auto-reply allowed for this group")
                        renderBody()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                prefs.setGroupAutoAllowed(ch.key, ch.name, false)
                toast("This group needs approval again")
                renderBody()
            }
        })
        return box
    }

    // A066: mint = the selected state of the new screens (dark teal text on pale mint)
    private fun chip(label: String, on: Boolean, mint: Boolean = false, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
        setTextColor(if (on && !mint) Color.WHITE else GREEN_DARK)
        typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setPadding(dp(6), dp(7), dp(6), dp(7))
        minHeight = dp(44)
        isSelected = on
        background = GradientDrawable().apply {
            setColor(if (on) (if (mint) MINT else GREEN) else Color.WHITE); cornerRadius = dp(18).toFloat()
            setStroke(dp(if (on && mint) 2 else 1), if (mint) GREEN_DARK else GREEN)
        }
        setOnClickListener { onClick() }
    }

    // A066: dark = dark teal for the primary action of the new screens
    private fun pill(label: String, primary: Boolean, dark: Boolean = false, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
        setTextColor(if (primary) Color.WHITE else GREEN_DARK)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(8), dp(9), dp(8), dp(9))
        background = GradientDrawable().apply {
            setColor(if (primary) (if (dark) GREEN_DARK else GREEN) else Color.WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), if (dark) GREEN_DARK else GREEN)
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
        startAct(Intent.createChooser(i, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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

    // A044: "Scan unanswered chats" – opens WhatsApp's chats list and queues what nobody answered
    // A045: determinate progress bar + "Scanning 3 of 12…" (indeterminate while the total is unknown)
    private fun progressView(p: ChatScan.Progress): LinearLayout {
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(4)) }
        val bar = android.widget.ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = p.total <= 0
            max = maxOf(1, p.total)
            progress = p.done.coerceAtMost(maxOf(1, p.total))
            progressTintList = android.content.res.ColorStateList.valueOf(GREEN)
            contentDescription = p.text
        }
        box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)))
        box.addView(text(p.text + if (p.total > 0) "   ${p.done}/${p.total}" else "", size() - 1f, INK, false))
        return box
    }

    private fun startWaitScan(only: List<String>? = null) {
        if (WaitingScan.busy || ChatScan.busy) return
        if (WaAccessibilityService.instance == null) { toast("Turn on SINNO accessibility first"); return }
        waitProgress = ChatScan.Progress(0, 0, "Starting…")
        replyAllLine = null
        val run = WaitingScan(host, prefs, store,
            onProgress = { waitProgress = it; renderBody() },
            onDone = { line, _ -> waitProgress = null; waitScan = null; toast(line); setPanelFocusable(false); renderBody() })
        waitScan = run
        renderBody()
        run.start(only)
    }

    private fun startReplyAll() {
        if (WaitingScan.replying) return
        val run = WaitingScan(host, prefs, store,
            onProgress = { waitProgress = it; renderBody() },
            onDone = { _, _ -> })
        waitScan = run
        waitProgress = ChatScan.Progress(0, 0, "Starting replies…")
        renderBody()
        run.replyAll { line -> waitProgress = null; waitScan = null; replyAllLine = line; toast(line); renderBody() }
    }

    // A045: top of the Waiting tab – Scan Waiting list, progress, final state, Continue, Reply to all now
    private fun waitingTools(b: LinearLayout, unansweredN: Int) {
        val busy = WaitingScan.busy || WaitingScan.replying
        val scanBtn = pill(if (WaitingScan.busy) "🔎  Scanning Waiting list…" else "🔎  Scan Waiting list", true) { startWaitScan() }
        InfoMode.mark(scanBtn, "wait_scan")
        b.addView(scanBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(6)) })
        if (!busy && !ChatScan.busy) {
            // A048: one clear button that checks old chats (from before SINNO) and new ones
            val rescanBtn = pill("🔄  Rescan all chats (old and new)", true) { startScan(rescan = true) }
            InfoMode.mark(rescanBtn, "rescan_all")
            rescanBtn.contentDescription = "Rescan all WhatsApp chats, old and new, for unanswered messages"
            b.addView(rescanBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(2)) })
            b.addView(text("Reads WhatsApp's chats list for the last ${ChatScan.RESCAN_HOURS / 24} days, so chats from before SINNO are included. Only what WhatsApp shows in the chat list can be checked: older or archived chats are not.",
                size() - 2f, MUTED, false).apply { setPadding(dp(4), 0, dp(4), dp(6)) })
            val chatsBtn = pill("Quick scan (last ${prefs.scanHours} h)", false) { startScan() }
            InfoMode.mark(chatsBtn, "scan_chats")
            b.addView(chatsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(6)) })
        }
        scanProgress?.takeIf { ChatScan.busy }?.let {
            b.addView(progressView(it))
            b.addView(pill("■  Stop scan", false) { scanRun?.requestStop(); scanProgress = ChatScan.Progress(0, 0, "Stopping…"); renderBody() })
        }
        waitProgress?.let { b.addView(progressView(it)) }
        if (busy) {
            b.addView(pill("■  Stop", false) { waitScan?.requestStop(); waitProgress = ChatScan.Progress(0, 0, "Stopping…"); renderBody() })
            return
        }
        prefs.lastWaitScanLine.takeIf { it.isNotBlank() }?.let { line ->
            val warn = line.startsWith("⚠")
            val t = text(line + " · " + SleepSchedule.dateTime(prefs.lastWaitScanAt, prefs), size() - 1f,
                if (warn) RED else GREEN_DARK, true).apply { setPadding(0, dp(4), 0, dp(4)) }
            InfoMode.mark(t, "wait_scan")
            b.addView(t)
            if (warn && WaitingScan.notChecked.isNotEmpty())
                b.addView(pill("▶  Continue (${WaitingScan.notChecked.size} not checked)", false) { startWaitScan(WaitingScan.notChecked) })
        }
        prefs.lastScanLine.takeIf { it.isNotBlank() }?.let { line ->
            b.addView(text(line + " · " + SleepSchedule.dateTime(prefs.lastScanAt, prefs), size() - 2f,
                if (line.startsWith("⚠")) RED else MUTED, false).apply { setPadding(0, 0, 0, dp(4)) })
        }
        replyAllLine?.let { b.addView(text(it, size() - 1f, INK, false)) }
        if (unansweredN > 0 && prefs.lastWaitScanLine.isNotBlank()) {
            val all = pill("↩  Reply to all now ($unansweredN)", true) {
                startReplyAll()
            }
            InfoMode.mark(all, "reply_all_now")
            all.contentDescription = "Reply to all $unansweredN unanswered chats now, also in quiet hours"
            b.addView(all, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), 0, dp(8)) })
            if (SleepSchedule.inQuietHours(prefs))
                b.addView(text("Quiet hours: this tap replies anyway, with the normal delay between chats.", size() - 2f, MUTED, false))
        }
    }

    private fun startScan(rescan: Boolean = false) {
        if (ChatScan.busy) return
        if (WaAccessibilityService.instance == null) { toast("Turn on SINNO accessibility first"); return }
        scanProgress = ChatScan.Progress(0, 0, "Starting…")
        val run = ChatScan(host, prefs, store,
            onProgress = { scanProgress = it; renderBody() },
            onDone = { line -> scanProgress = null; scanRun = null; quickStatus = line; toast(line); setPanelFocusable(false); renderBody() },
            windowHoursOverride = if (rescan) ChatScan.RESCAN_HOURS else null,
            maxOpens = if (rescan) ChatScan.RESCAN_MAX_OPENS else ChatScan.MAX_OPENS
        )
        scanRun = run
        renderBody()
        run.start()
    }

    // A044: quiet hours are shown on the main screen: when replies are held, with a toggle link.
    // The stored start/end hours are never changed here.
    private fun quietWindow(): String {
        val ws = prefs.quietWindows
        return if (ws.size == 1)
            listOf(ws[0].start, ws[0].end).joinToString("–") { SleepSchedule.display(it % 1440, prefs).replace(":00 ", " ") }
        else "${ws.size} windows"
    }

    private fun addQuietBanner(head: LinearLayout) {
        val on = prefs.quietOn
        val holding = SleepSchedule.inQuietHours(prefs)
        val label = when {
            holding -> "🌙  Quiet hours ${SleepSchedule.quietLabel(prefs).removePrefix("quiet hours ")} – replies held"
            on -> "🌙  " + QuietWindows.summary(true, prefs.quietWindows) +
                (if (prefs.quietWindows.size == 1) " (${quietWindow()})" else "") + " – replies are held then"
            else -> "Quiet hours are off – replies are sent any time"
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        val msg = text(label, size() - 1f, if (holding) RED else MUTED, holding)
        InfoMode.mark(msg, "quiet_banner")
        row.addView(msg, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val link = text(if (on) "Turn off" else "Turn on", size() - 1f, GREEN_DARK, true).apply {
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, 0, 0)
            contentDescription = if (on) "Turn quiet hours off" else "Turn quiet hours on"
            setOnClickListener {
                prefs.quietOn = !prefs.quietOn
                toast(if (prefs.quietOn) "Quiet hours on" else "Quiet hours off")
                svc?.catchUpWaiting("quiet hours toggled")
                renderBody()
            }
        }
        InfoMode.mark(link, "quiet_banner")
        row.addView(link)
        head.addView(row)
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
        if (prefs.groupInviteOnFail && !prefs.groupCheckOnly && GroupList.withLink(GroupList.selected(prefs.inviteGroups)).isEmpty()) {
            toast("Set the invite link (or turn off send-invite-on-fail)")
            quickGear = "groupcard"; setPanelFocusable(true); renderBody()
            return
        }
        groupReport = null
        groupProgress = "Starting…"
        val run = GroupCheck(host, prefs, store,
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
        val save = SectionSave(ctx)                    // A062: the same Saved / edited states as in Settings
        fun which() = if (rb2.isChecked) "g2" else if (rb1.isChecked) "g1" else "custom"
        save.track("which", which())
        val name = EditText(ctx).apply {
            hint = "Custom group name (exact, as shown in WhatsApp)"
            setText(if (!isG1 && !isG2) cur else "")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size() - 1f)
            isEnabled = rbC.isChecked
        }
        radios.setOnCheckedChangeListener { _, _ -> name.isEnabled = rbC.isChecked; save.set("which", which()) }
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
        box.addView(text(InvitePreview.HEADING, size() - 2f, MUTED, false).apply { setPadding(0, dp(6), 0, 0) })
        box.addView(InvitePreview.view(ctx, tpl, { GroupList.selected(prefs.inviteGroups) }, link, { prefs.inviteGroups }))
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
        val linkInit = link.text.toString()
        val tplInit = tpl.text.toString()
        save.watch("name", name, "bubble_group_name").watch("link", link, "bubble_group_link").watch("tpl", tpl, "bubble_group_tpl")
            .watch("dmin", dmin, "bubble_group_dmin").watch("dmax", dmax, "bubble_group_dmax")
        box.addView(save.button {
            val chosen = when {
                rb2.isChecked -> GroupFlow.GROUP_2
                rb1.isChecked -> GroupFlow.GROUP_1
                else -> name.text.toString().trim()
            }
            if (chosen.isBlank() || GroupFlow.isStatusRow(chosen)) {
                save.fail("Not saved: type a valid group name (not My status)")
                return@button false
            }
            val newLink = link.text.toString()
            if (newLink != linkInit && newLink.isNotBlank() && !GroupList.cleanLink(newLink).startsWith("http", ignoreCase = true)) {
                save.fail("Not saved: the invite link must be a web address (https://chat.whatsapp.com/…)")
                return@button false
            }
            prefs.groupCheckName = chosen
            // A062: only the boxes that were changed are written (an older open copy never puts old text back)
            if (newLink != linkInit) { prefs.groupInviteLink = newLink; link.setText(prefs.groupInviteLink) }
            if (tpl.text.toString() != tplInit) prefs.groupInviteTemplate = tpl.text.toString()
            prefs.groupDelayMin = dmin.text.toString().toIntOrNull() ?: 8
            prefs.groupDelayMax = dmax.text.toString().toIntOrNull() ?: 12
            true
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
        box.addView(times)
        val fmtBtn = pill("12 / 24-hour time format", false) {
            SleepSchedule.showFormatChooser(ctx, prefs, overlay = true) { renderBody() }
        }
        InfoMode.mark(fmtBtn, "time_format")
        box.addView(fmtBtn)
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

    // ======================= A018: drawer, menus, pages =======================

    private fun headHeight(): Int = headView?.height?.takeIf { it > 0 } ?: dp(46)

    // Install prompt strip under the title bar when the automatic check found a newer version
    private fun refreshUpdateBanner() {
        val h = updateHost ?: return
        h.removeAllViews()
        if (prefs.locked) return
        // A022: compact reopen strip on the launcher when the floating icon is closed
        if (embedded && !prefs.bubbleOn) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(0x33128C7E)
                setPadding(dp(10), dp(4), dp(6), dp(4))
            }
            row.addView(text("Floating icon is closed", size() - 1f, GREEN_DARK, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val open = chip("Open floating icon", true) {
                prefs.bubbleOn = true
                if (!canOverlay(host)) {
                    toast("Allow Display over other apps, then tap Open floating icon again")
                    requestOverlayPermission(host)
                } else {
                    svc?.ensureBubble()
                        ?: toast("Grant notification access so SINNOGRAM can show the floating icon")
                }
                refreshUpdateBanner()
            }
            InfoMode.mark(open, "floater_open")
            InfoMode.mark(row, "floater_open")
            row.addView(open)
            h.addView(row)
        }
        val tag = UpdateCheck.pending(host)
        if (tag != null) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(0x33128C7E)
                setPadding(dp(10), dp(4), dp(6), dp(4))
            }
            row.addView(text("⬆  Update $tag is ready", size() - 1f, GREEN_DARK, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(chip("Install", true) {
                if (UpdateProgress.isBusy) return@chip
                beginInstall()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(dp(4), 0, 0, 0) })
            row.addView(chip("Later", false) {
                UpdateCheck.later(host)
                refreshUpdateBanner()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(dp(4), 0, 0, 0) })
            InfoMode.mark(row, "update_banner")
            h.addView(row)
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(4), dp(6), dp(6))
        }
        UpdateProgress.attachUi(host, row)
        if (row.childCount > 0) h.addView(row)
    }

    // A small panel over the body: left = modules drawer, right = a dropdown menu. Tap outside to close.
    private fun openSheet(
        kind: String, left: Boolean, widthDp: Int, topPx: Int, bottomPx: Int? = null,
        build: (LinearLayout) -> Unit
    ) {
        val sh = shellView ?: return
        val same = sheetKind == kind
        closeSheet()
        if (same) return
        sheetKind = kind
        val scrim = View(ctx).apply {
            setBackgroundColor(0x44000000)
            setOnClickListener { closeSheet() }
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0x22000000)
            }
            elevation = dp(16).toFloat()
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        build(box)
        val scroll = ScrollView(ctx).apply { addView(box) }
        val maxW = (sh.width.takeIf { it > 0 } ?: dp(340)) - dp(16)
        val gravity = if (bottomPx != null) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            else (if (left) Gravity.START else Gravity.END) or Gravity.TOP
        val lp = FrameLayout.LayoutParams(minOf(dp(widthDp), maxW), ViewGroup.LayoutParams.WRAP_CONTENT, gravity).apply {
            setMargins(dp(6), topPx + dp(4), dp(6), (bottomPx ?: 0) + dp(6))
        }
        // A020: add the sheet on top of the info-mode catcher so taps reach the menu
        sh.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            .apply { topMargin = topPx })
        sh.addView(scroll, lp)
        sheetScrim = scrim
        sheetView = scroll
        applyInfoChrome()
    }

    private fun closeSheet() {
        val sh = shellView
        if (sh != null) {
            sheetScrim?.let { sh.removeView(it) }
            sheetView?.let { sh.removeView(it) }
        }
        sheetScrim = null; sheetView = null; sheetKind = null
    }

    private fun menuItem(label: String, help: String, enabled: Boolean = true, sub: String? = null,
                         onTap: () -> Unit): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(9), dp(10), dp(9))
        minimumHeight = dp(48)
        isFocusable = true
        addView(text(label, size(), if (enabled) INK else MUTED, true))
        if (sub != null) addView(text(sub, size() - 3f, MUTED, false))
        alpha = if (enabled) 1f else 0.7f
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        InfoMode.mark(this, help)
        setOnClickListener { closeSheet(); onTap() }
    }

    private fun menuHeading(s: String): TextView =
        text(s, size() - 2f, GREEN_DARK, true).apply { setPadding(dp(10), dp(8), dp(10), dp(2)) }

    // --- navigation ---
    // A063: the tab shown now. Without the bottom bar (small card / half screen) Home shows Quick actions.
    // A065: the compact panel shows Quick actions under "More actions" and Waiting / Officer under "Inbox".
    private fun shownTab(): String = if (barShown) prefs.panelTab.ifBlank { NavShell.TAB_HOME } else when (compactView) {
        ActionsSheet.VIEW_INBOX -> ActionsSheet.inboxTab(if (prefs.panelTab == NavShell.TAB_OFFICER || prefs.panelTab == NavShell.TAB_WAITING) prefs.panelTab else prefs.inboxTab)
        else -> NavShell.TAB_QUICK
    }

    // A063: one place that changes the tab; Officer / Waiting are remembered so Inbox reopens the same list
    private fun setTab(id: String) {
        prefs.panelTab = id
        if (id in NavShell.INBOX_TABS) prefs.inboxTab = id
    }

    // A063: the bottom bar, repainted with every body render (selected button, Inbox count)
    private fun paintNav() {
        val bar = navBar ?: return
        bar.removeAllViews()
        val sel = NavShell.itemFor(shownTab())
        val waitN = try { store.waitingUnanswered().size } catch (_: Exception) { 0 }
        NavShell.BAR.forEach { item ->
            val on = item == sel
            val raised = item == NavShell.ACTIONS
            val badge = if (item == NavShell.INBOX) NavShell.inboxBadge(waitN) else ""
            val btn = TextView(ctx).apply {
                text = NavShell.icon(item) + "\n" + NavShell.label(item) + (if (badge.isNotEmpty()) " ($badge)" else "")
                gravity = Gravity.CENTER
                maxLines = 3
                minHeight = dp(52)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, minOf(size() - 1f, 13f))
                typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (raised) Color.WHITE else if (on) GREEN_DARK else MUTED)
                contentDescription = NavShell.label(item) + (if (badge.isNotEmpty()) ", $badge waiting" else "")
                isSelected = on                      // A066: TalkBack says "selected"
                isFocusable = true
                background = GradientDrawable().apply {
                    cornerRadius = dp(if (raised) 26 else 14).toFloat()
                    setColor(if (raised) (if (on) GREEN else GREEN_DARK) else if (on) 0xFFDDF3EC.toInt() else Color.TRANSPARENT)
                }
                if (raised) elevation = dp(6).toFloat()
                setOnClickListener { navTap(item) }
            }
            InfoMode.mark(btn, when (item) { NavShell.HOME -> "nav_home"; NavShell.INBOX -> "nav_inbox"; else -> "nav_actions" })
            bar.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), if (raised) 0 else dp(2), dp(4), dp(2))
            })
        }
    }

    private fun navTap(item: String) {
        if (InfoMode.on || prefs.locked) return
        if (item == NavShell.ACTIONS) {
            showQuickActionsSheet()
            return
        }
        closeSheet()
        quickGear = null
        val target = NavShell.tabFor(item, prefs.inboxTab)
        if (target == shownTab() && !gearOpen && page == null) { renderBody(); return }
        goTab(target)
    }

    private fun workspaceContext(): Context = embedAct ?: ctx

    private fun showQuickActionsSheet() {
        val bar = navBar ?: return
        openSheet("quick_actions", left = false, widthDp = 480, topPx = 0, bottomPx = bar.height) { box ->
            box.addView(section("Quick actions", GREEN_DARK))
            val automatic = prefs.autoSendScreen
            if (prefs.quickAction("reply")) {
                box.addView(menuItem(
                    if (automatic) "Reply with SINNO" else "Draft reply", "reply",
                    sub = if (automatic) "Writes and sends to the WhatsApp chat" else "Writes a reply for you to send"
                ) { withOpenChat { screenReply(courseOnly = false) } })
            }
            if (prefs.quickAction("course")) {
                box.addView(menuItem(
                    "Send course link", "course",
                    sub = if (automatic) "Sends the relevant course link" else "Prepares a course link for you to send"
                ) { withOpenChat { screenReply(courseOnly = true) } })
            }
            box.addView(menuItem("Create post", "nav_actions") {
                goTab(NavShell.POSTS)
                CampaignWorkspace.createPost(workspaceContext(), ::renderBody)
            })
            box.addView(menuItem("Select & Sender", "nav_actions", sub = "Review saved posts and share to WhatsApp") {
                goTab(NavShell.COLLECTION)
            })
            box.addView(menuItem("More actions", "compact_more", sub = "Pause AI, sleep schedule and group tools") {
                goTab(NavShell.TAB_QUICK)
            })
            box.addView(menuItem("Floating buttons", "fb_settings", sub = "Extra buttons inside WhatsApp chats and other screens") {
                FloatButtonsActivity.open(workspaceContext())
            })
            box.addView(menuItem("Close", "nav_actions") {})
        }
    }

    // Back dismisses menus before changing the current screen.
    // Returns false when Back should do what it did before (leave the app).
    fun navBack(): Boolean {
        if (!barShown) return false
        if (sheetKind != null) { closeSheet(); return true }
        if (gearOpen || page != null) { goTab(shownTab()); return true }
        val to = NavShell.backTarget(shownTab(), barShown) ?: return false
        goTab(to)
        return true
    }

    // A063: Home – what needs attention, Auto-reply status and recent results. Every line opens the place to act.
    private fun renderHome(b: LinearLayout) {
        b.addView(section("Home", GREEN_DARK))
        // tone: 0 = normal, 1 = active / fine (pale mint), 2 = needs attention (amber, can be fixed)
        fun homeCard(title: String, sub: String, color: Int, help: String, tone: Int = 0, onTap: () -> Unit): LinearLayout {
            val c = card()
            c.minimumHeight = dp(56)
            c.background = GradientDrawable().apply {
                setColor(when (tone) { 2 -> AMBER_BG; 1 -> 0xFFEAF7F2.toInt(); else -> 0xFFF7F9FA.toInt() })
                cornerRadius = dp(14).toFloat()
                setStroke(dp(if (tone == 2) 2 else 1), if (tone == 2) AMBER else 0x33128C7E)
            }
            c.addView(text(title, size() + 0.5f, if (tone == 2) AMBER_TEXT else color, true))
            if (sub.isNotBlank()) c.addView(text(sub, size() - 2f, if (tone == 2) INK else MUTED, false).apply { setPadding(0, dp(2), 0, 0) })
            c.isClickable = true
            c.isFocusable = true
            c.contentDescription = (if (tone == 2) "Needs attention. " else "") + "$title. $sub"
            c.setOnClickListener { if (!InfoMode.on) onTap() }
            InfoMode.mark(c, help)
            b.addView(c)
            return c
        }
        // a small action under an amber card: dark teal = the one fix, plain = dismiss
        fun cardButtons(card: LinearLayout, vararg acts: Triple<String, Boolean, () -> Unit>) {
            val stack = NavShell.stackButtons(size(), ctx.resources.configuration.fontScale)
            val row = LinearLayout(ctx).apply {
                orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            acts.forEach { (label, primary, act) ->
                val v = pill(label, primary, dark = true) { if (!InfoMode.on) act() }
                v.minHeight = dp(48)
                v.contentDescription = label
                row.addView(v, if (stack) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), 0, 0) }
                    else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) })
            }
            card.addView(row)
        }
        // 1. Auto-reply
        val st = AutoReplyLog.statusLine(ctx, prefs, store)
        val autoErr = st.contains("Error:") && prefs.lastAutoErrorText.isNotBlank()
        homeCard(NavShell.autoLine(prefs.enabled, prefs.autoSendScreen), st + "  ·  Pause or change settings",
            if (!prefs.enabled) MUTED else if (autoErr) RED else GREEN_DARK, "home_auto", tone = if (prefs.enabled && !autoErr) 1 else 0) {
            if (autoErr) showAutoErrorSheet() else openGear("send")
        }
        // 2. Waiting and Officer (the Inbox)
        val waitN = store.waitingUnanswered().size
        homeCard(NavShell.waitingLine(waitN), if (waitN > 0) "Review waiting chats" else "Open Waiting",
            if (waitN > 0) INK else MUTED, "home_waiting") { goTab(NavShell.TAB_WAITING); prefs.inboxTab = NavShell.TAB_WAITING }
        val offN = store.officerList().size
        homeCard(NavShell.officerLine(offN), if (offN > 0) "Open the Officer list" else "Open Officer",
            if (offN > 0) INK else MUTED, "home_officer") { goTab(NavShell.TAB_OFFICER); prefs.inboxTab = NavShell.TAB_OFFICER }
        // 3. Needs attention (amber = can be fixed; each with its cause, date and ONE next action)
        b.addView(section("Needs attention", AMBER_TEXT).apply { setPadding(dp(2), dp(6), 0, dp(2)) })
        var issues = 0
        if (GroupAddAfterReply.workActive(ctx) || groupCheck?.running == true) {
            issues++
            val c = homeCard("Invites are running", "${GroupAddAfterReply.queued(ctx)} waiting", AMBER_TEXT, "stop_inviting", tone = 2) { }
            cardButtons(c, Triple("⏹  Stop inviting", true, { stopInviting() }))
        }
        val photoAt = prefs.photoStatusAt
        if (prefs.photoStatusLine.startsWith("Photo not read") && IssueLog.isOpen(photoAt, prefs.issueDismissedAt(IssueLog.PHOTO))) {
            issues++
            val fix = prefs.photoStatusFix
            val line = prefs.photoStatusLine
            val c = homeCard("Photo could not be read",
                IssueLog.photoCause(line) + " · " + SleepSchedule.dateTime(photoAt, prefs), AMBER_TEXT, "photo_status", tone = 2) { showFullReason(line) }
            cardButtons(c,
                Triple(IssueLog.photoFixLabel(fix), true, { runPhotoFix(fix, line) }),
                Triple("Dismiss", false, { prefs.dismissIssue(IssueLog.PHOTO); renderBody() }))
        }
        val alerts = AiAlerts.count(ctx)
        if (alerts > 0) {
            issues++
            homeCard(if (alerts == 1) "1 AI problem" else "$alerts AI problems", "Open the 🔔 list", AMBER_TEXT, "home_alerts", tone = 2) {
                openApp { AiAlertsUi.open(host) }
            }
        }
        prefs.lastGroupCheckLine.takeIf { it.isNotBlank() }?.let { line ->
            val stale = StatusExplain.isStale(prefs.lastGroupCheckAt, prefs.lastGroupCheckVersion, AppVersion.installedLabel(ctx), System.currentTimeMillis())
            if (!stale && StatusExplain.groupProblem(StatusExplain.splitGroupLine(line).what) &&
                IssueLog.isOpen(prefs.lastGroupCheckAt, prefs.issueDismissedAt(IssueLog.GROUP))) {
                issues++
                val c = homeCard("Group check needs a look", line + " · " + SleepSchedule.dateTime(prefs.lastGroupCheckAt, prefs), AMBER_TEXT, "group_check_status", tone = 2) { showGroupCheckSheet() }
                cardButtons(c,
                    Triple("Show details", true, { showGroupCheckSheet() }),
                    Triple("Dismiss", false, { prefs.dismissIssue(IssueLog.GROUP); renderBody() }))
            }
        }
        if (issues == 0) b.addView(text("Nothing needs attention.", size() - 1f, MUTED, false).apply { setPadding(dp(4), 0, 0, dp(6)) })
        val hist = text("Show old issues in history  ›", size() - 1f, GREEN_DARK, true).apply {
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(8))
            contentDescription = "Show old issues in history"
            setOnClickListener { if (!InfoMode.on) { page = "issues"; renderBody() } }
        }
        InfoMode.mark(hist, "home_history")
        b.addView(hist)
        // 4. Recent results
        val today = try { Stats.day(ctx, 0).replies } catch (_: Exception) { 0 }
        val week = try { Stats.repliesLast7Days(ctx) } catch (_: Exception) { 0 }
        homeCard("Recent results", NavShell.resultsLine(today, week), INK, "home_results") { openGear("log") }
        // 5. The raised ＋ opens Actions (the quick actions for the open WhatsApp chat)
        b.addView(pill("＋  Actions: reply, course link, group check…", true, dark = true) { navTap(NavShell.ACTIONS) }.apply {
            minHeight = dp(48)
            InfoMode.mark(this, "nav_actions")
        })
    }

    // A066: the one fix for "Photo could not be read" (same actions as the Quick actions card)
    private fun runPhotoFix(fix: String, line: String) {
        when (fix) {
            ImageUtil.FIX_PERMISSION -> startAct(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + host.packageName)))
            ImageUtil.FIX_AUTODOWNLOAD -> {
                val pm = host.packageManager
                val i = pm.getLaunchIntentForPackage(prefs.photoStatusPkg)
                    ?: pm.getLaunchIntentForPackage(WaListenerService.WA)
                    ?: pm.getLaunchIntentForPackage(WaListenerService.WAB)
                if (i != null) startAct(i) else toast("WhatsApp is not installed")
            }
            else -> showFullReason(line)
        }
    }

    // A066: Home → Show old issues in history: every recorded problem, newest first; "Open" = still on Home
    private fun renderIssues(b: LinearLayout) {
        b.addView(section("Issue history", GREEN_DARK))
        val list = IssueLog.parse(prefs.issueHistory)
        if (list.isEmpty()) {
            b.addView(text("No problems recorded yet. Photo, Group check and Auto-reply problems are listed here from now on.", size(), MUTED, false))
            return
        }
        val dismissed = mapOf(IssueLog.PHOTO to prefs.issueDismissedAt(IssueLog.PHOTO), IssueLog.GROUP to prefs.issueDismissedAt(IssueLog.GROUP),
            IssueLog.AUTO to prefs.issueDismissedAt(IssueLog.AUTO))
        val current = mapOf(IssueLog.PHOTO to (if (prefs.photoStatusLine.startsWith("Photo not read")) prefs.photoStatusAt else -1L),
            IssueLog.GROUP to prefs.lastGroupCheckAt, IssueLog.AUTO to prefs.lastAutoErrorAt)
        list.forEach { e ->
            // an entry is the current one when it is the newest of its kind; times are written within a second of the pref time
            val newestOfKind = list.first { it.kind == e.kind }
            val isCurrent = e === newestOfKind && kotlin.math.abs(e.at - (current[e.kind] ?: -1L)) < 5_000L
            val tag = if (isCurrent && IssueLog.isOpen(current[e.kind] ?: 0L, dismissed[e.kind] ?: 0L)) "Open" else "Old"
            val c = card()
            c.background = GradientDrawable().apply {
                setColor(if (tag == "Open") AMBER_BG else 0xFFF7F9FA.toInt()); cornerRadius = dp(14).toFloat()
                setStroke(dp(if (tag == "Open") 2 else 1), if (tag == "Open") AMBER else 0x33128C7E)
            }
            c.addView(text((if (tag == "Open") "● " else "✓ ") + e.title + " · " + tag, size(), if (tag == "Open") AMBER_TEXT else GREEN_DARK, true))
            c.addView(text(e.text, size() - 2f, INK, false).apply { setPadding(0, dp(2), 0, 0) })
            c.addView(text(SleepSchedule.dateTime(e.at, prefs), size() - 3f, MUTED, false).apply { setPadding(0, dp(2), 0, 0) })
            c.contentDescription = "$tag issue. ${e.title}. ${e.text}. ${SleepSchedule.dateTime(e.at, prefs)}"
            InfoMode.mark(c, "home_history")
            b.addView(c)
        }
    }

    private fun goTab(id: String) {
        val was = gearOpen || page != null
        gearOpen = false; page = null
        // A065: on the compact panel the drawer's Quick actions / Officer / Waiting open the matching view
        if (!barShown) compactView = when (id) {
            NavShell.TAB_QUICK -> ActionsSheet.VIEW_MORE
            NavShell.TAB_OFFICER, NavShell.TAB_WAITING, NavShell.TAB_HANDLED -> ActionsSheet.VIEW_INBOX
            else -> ActionsSheet.VIEW_ACTIONS
        }
        setTab(id)
        listGearOpen = false
        SwipeRevealRow.closeOpen()
        sleepNowOpen = false
        setPanelFocusable(false)
        if (was) rebuildPanel() else renderBody()
    }

    private fun openPage(name: String) {
        val was = gearOpen
        gearOpen = false
        page = name
        sleepNowOpen = false
        setPanelFocusable(name == "sleep")
        if (was) rebuildPanel() else renderBody()
    }

    // Our own screens would sit under the panel, so fold the panel into the icon first
    // ---------------- A054: details sheets for the Group check and Auto-reply status lines ----------------
    private var detailsDialog: android.app.AlertDialog? = null

    private fun sheetLabel(s: String, muted: Boolean = false, bold: Boolean = false, color: Int? = null) =
        text(s, size() - (if (muted) 2f else 1f), color ?: if (muted) MUTED else INK, bold)
            .apply { setPadding(0, dp(4), 0, dp(2)) }

    private fun sheetHeading(s: String) =
        text(s, size() - 1f, GREEN_DARK, true).apply { setPadding(0, dp(10), 0, dp(2)) }

    private fun actionPill(label: String, help: String, primary: Boolean = false, onTap: () -> Unit): View {
        val b = pill(label, primary) { detailsDialog?.dismiss(); onTap() }
        InfoMode.mark(b, help)
        return b
    }

    private fun showDetailsSheet(title: String, build: (LinearLayout) -> Unit) {
        detailsDialog?.dismiss()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        build(box)
        val scroll = ScrollView(ctx).apply { addView(box) }
        try {
            val d = android.app.AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("Close", null)
                .create()
            if (!embedded) d.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            d.show()
            detailsDialog = d
        } catch (_: Exception) { toast("Could not open the details") }
    }

    // customer name -> phone number, from the stored chats or from a name that is itself a number
    private fun customerNumber(name: String): String? {
        val fromStore = store.waiting().firstOrNull { it.name.equals(name, true) }
            ?: store.allPeople().firstOrNull { it.name.equals(name, true) }
        return fromStore?.number ?: WaOpen.numberFromName(name)
    }

    private fun versionLine(version: String): String =
        if (version.isNotBlank()) "Recorded by $version" else "Recorded by an earlier version (before A054)"

    private fun staleNote(at: Long, version: String): String? {
        val cur = AppVersion.installedLabel(ctx)
        if (!StatusExplain.isStale(at, version, cur, System.currentTimeMillis())) return null
        val tag = StatusExplain.staleTag(version, cur)
        return "This result is $tag. It may be out of date; a newer check replaces it."
    }

    private fun logLines(box: LinearLayout, want: (String) -> Boolean, max: Int = 5) {
        val rows = try { store.readLog(300) } catch (_: Exception) { emptyList() }
        val hits = rows.filter { want(it.optString("text")) || want(it.optString("kind")) }.take(max)
        if (hits.isEmpty()) {
            box.addView(sheetLabel("No earlier entries in the Activity log.", muted = true))
            return
        }
        hits.forEach { e ->
            box.addView(sheetLabel("• " + SleepSchedule.dateTime(e.optLong("time"), prefs) + "  " + e.optString("text"), muted = true))
        }
    }

    // ---- Group check details ----
    private fun showGroupCheckSheet() {
        val line = prefs.lastGroupCheckLine
        if (line.isBlank()) return
        val split = StatusExplain.splitGroupLine(line)
        val customer = split.customer
        val groups = GroupList.names(prefs.inviteGroups).ifBlank { prefs.groupCheckName }
        val ex = StatusExplain.group(split.what, groups)
        val at = prefs.lastGroupCheckAt
        val ver = prefs.lastGroupCheckVersion
        val number = if (customer.isNotBlank()) customerNumber(customer) else null
        showDetailsSheet("Group check details") { box ->
            box.addView(sheetLabel("Customer: " + customer.ifBlank { "unknown" }, bold = true))
            box.addView(sheetLabel("Group: " + groups.ifBlank { "none ticked" }))
            box.addView(sheetLabel("Time: " + (if (at > 0) SleepSchedule.dateTime(at, prefs) else "unknown")))
            box.addView(sheetLabel(versionLine(ver)))
            staleNote(at, ver)?.let { box.addView(sheetLabel(it, color = MUTED, bold = true)) }
            box.addView(sheetHeading("Result"))
            box.addView(sheetLabel(split.what))
            val rh = sheetHeading("Why"); InfoMode.mark(rh, "group_details_reason"); box.addView(rh)
            box.addView(sheetLabel(ex.reason))
            box.addView(sheetHeading("What to do"))
            box.addView(sheetLabel(ex.todo))
            box.addView(sheetHeading("Actions"))
            if (customer.isBlank()) {
                box.addView(sheetLabel("The customer is not named in this result, so only Clear is available.", muted = true))
            } else {
                box.addView(actionPill("✉ Send invite now", "details_send_invite", primary = true) { sheetSendInvite(customer, number) })
                box.addView(actionPill("🔁 Retry check", "details_retry_check") { sheetRetryCheck(customer, number) })
                box.addView(actionPill("💬 Open chat", "details_open_chat") {
                    WaOpen.open(ctx, number ?: customer, null, null)
                })
            }
            box.addView(actionPill("✖ Clear", "details_clear") {
                prefs.clearGroupCheckLine(); renderBody()
            })
            val lh = sheetHeading("Last group-check entries (Activity log)")
            InfoMode.mark(lh, "details_log"); box.addView(lh)
            logLines(box, { StatusExplain.isGroupLogLine(it) })
        }
    }

    private fun sheetSendInvite(customer: String, number: String?) {
        // A055: the first tap checks membership and the saved-contact rule; a second tap sends anyway
        val force = inviteResendFor.equals(customer, true)
        if (force) inviteResendFor = null
        if (groupCheck?.running == true || GroupCheck.busy) { toast("A group check is already running"); return }
        if (WaAccessibilityService.instance == null) { toast("Turn on SINNO accessibility first"); return }
        if (GroupList.withLink(GroupList.selected(prefs.inviteGroups)).isEmpty()) {
            toast("Add the group invite link first (Group check gear)")
            quickGear = "groupcard"; setPanelFocusable(true); renderBody()
            return
        }
        quickStatus = "Sending the group invite to $customer…"
        renderBody()
        val run = GroupCheck(host, prefs, store, onProgress = { }, onDone = { })
        groupCheck = run
        run.sendInviteNow(customer, number, null, force) { row ->
            groupCheck = null
            if (askSecondTap(customer, row)) return@sendInviteNow
            val line = if (row.outcome == "invite sent") "Group invite sent to $customer"
                else "Group invite NOT sent to $customer: ${row.detail.ifBlank { row.outcome }}"
            quickStatus = line
            store.log(customer, "INFO", line)
            GroupAddAfterReply.status(ctx, customer, if (row.outcome == "invite sent") "invite sent (you tapped ✉ Send invite now)"
                else "invite NOT sent – ${row.detail.ifBlank { row.outcome }}")
            toast(line)
            renderBody()
        }
    }

    private fun sheetRetryCheck(customer: String, number: String?) {
        if (groupCheck?.running == true || GroupCheck.busy) { toast("A group check is already running"); return }
        if (WaAccessibilityService.instance == null) { toast("Turn on SINNO accessibility first"); return }
        quickStatus = "Retrying the group check for $customer…"
        GroupAddAfterReply.status(ctx, customer, "retrying (you tapped 🔁 Retry check)")
        renderBody()
        val run = GroupCheck(host, prefs, store, onProgress = { }, onDone = { })
        groupCheck = run
        run.startOne(customer, number, null, checkOnly = prefs.groupCheckOnly, alreadyOpen = false, afterReply = true) { row ->
            groupCheck = null
            val detail = row.detail.ifBlank { row.outcome }
            val what = when (row.outcome) {
                "invite sent" -> "invited (you tapped 🔁 Retry check)"
                "added" -> "added"
                "already in group" -> "joined"
                else -> if (row.outcome == "no invite link") "no invite sent – no invite link set (open Group check and paste it)"
                else "${row.outcome} – $detail"
            }
            GroupAddAfterReply.status(ctx, customer, what)
            quickStatus = "Group check: $customer – $what"
            renderBody()
        }
    }

    // ---- Auto-reply error details ----
    private fun showAutoErrorSheet() {
        val detail = prefs.lastAutoErrorText
        if (detail.isBlank()) return
        val customer = prefs.lastAutoErrorChat.takeIf { it.isNotBlank() && it != "-" } ?: ""
        val at = prefs.lastAutoErrorAt
        val ver = prefs.lastAutoErrorVersion
        val ex = StatusExplain.auto(detail)
        val number = if (customer.isNotBlank()) customerNumber(customer) else null
        showDetailsSheet("Auto-reply error details") { box ->
            box.addView(sheetLabel("Customer: " + customer.ifBlank { "unknown" }, bold = true))
            box.addView(sheetLabel("Time: " + (if (at > 0) SleepSchedule.dateTime(at, prefs) else "unknown")))
            box.addView(sheetLabel(versionLine(ver)))
            staleNote(at, ver)?.let { box.addView(sheetLabel(it, color = MUTED, bold = true)) }
            box.addView(sheetHeading("Error"))
            box.addView(sheetLabel(detail))
            val rh = sheetHeading("Why"); InfoMode.mark(rh, "auto_error_reason"); box.addView(rh)
            box.addView(sheetLabel(ex.reason))
            box.addView(sheetHeading("What to do"))
            box.addView(sheetLabel(ex.todo))
            box.addView(sheetHeading("Actions"))
            if (customer.isNotBlank()) {
                box.addView(actionPill("💬 Open chat to reply", "details_open_chat", primary = true) { WaOpen.open(ctx, number ?: customer, null, null) })
                box.addView(actionPill("↩ Reply now", "details_reply_now") { sheetReplyNow(customer, number) })
                box.addView(actionPill("🔁 Retry", "details_retry_reply") { sheetReplyNow(customer, number) })
            }
            when (ex.fix) {
                "notification" -> box.addView(actionPill("🔔 Notification access settings", "details_notif_settings") {
                    startAct(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                })
                "accessibility" -> box.addView(actionPill("♿ Accessibility settings", "details_a11y_settings") {
                    startAct(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                })
            }
            box.addView(actionPill("✖ Clear", "details_clear") {
                prefs.clearAutoError()
                AutoReplyLog.lastError = null
                AutoReplyLog.lastOutcome = null
                renderBody()
            })
            val lh = sheetHeading("Last auto-reply entries (Activity log)")
            InfoMode.mark(lh, "details_log"); box.addView(lh)
            logLines(box, { t -> t.contains("AUTO_ERR") || t.contains("Notification gone") || t.contains("Send failed") || t.contains("AI failed") })
        }
    }

    // Reply now for a customer who may not be on screen: open the chat, then reply on screen
    private fun sheetReplyNow(customer: String, number: String?) {
        if (WaAccessibilityService.instance == null) { toast("Turn on SINNO accessibility first"); return }
        val listener = svc ?: WaListenerService.instance ?: return toast("Grant notification access so SINNO can reply")
        val open = WaAccessibilityService.instance?.readOpenChat()
        val go = {
            quickBusy = true
            quickStatus = "SINNO is replying to $customer…"
            renderBody()
            listener.replyNowOnScreen { msg ->
                main.post { quickBusy = false; quickStatus = msg; renderBody() }
            }
        }
        if (open != null && open.name.equals(customer, true)) { go(); return }
        WaOpen.open(ctx, number ?: customer, null, null)
        quickStatus = "Opening $customer's chat… tap ↩ Reply now again when it is open."
        renderBody()
    }

    private fun showFullReason(reason: String) {
        val dlg = android.app.AlertDialog.Builder(ctx)
            .setTitle("Reason")
            .setMessage(reason)
            .setPositiveButton("OK", null)
            .create()
        if (!embedded) {
            dlg.window?.setType(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        }
        runCatching { dlg.show() }
    }

        private fun openApp(block: () -> Unit) {
        if (embedded) { block(); return }
        main.post { minimize(); block() }
    }

    private fun toggleDrawer() = openSheet("drawer", left = true, widthDp = 250, topPx = headHeight()) { box ->
        box.addView(text("SINNOGRAM", size() + 1f, GREEN_DARK, true).apply { setPadding(dp(10), dp(4), dp(10), 0) })
        box.addView(text("Version " + AppVersion.installedLabel(ctx), size() - 3f, MUTED, false)
            .apply { setPadding(dp(10), 0, dp(10), dp(6)) })
        if (prefs.locked) {
            box.addView(menuItem("🔒  Locked – unlock with PIN", "drawer_unlock") { openApp { ProfileActivity.open(host) } })
            return@openSheet
        }
        box.addView(menuItem("🔎  Search app settings", "settings_search") { openApp { SettingsActivity.openSearch(host) } })
        box.addView(menuItem("⚡  Quick actions", "drawer_quick") { goTab("quick") })
        box.addView(menuItem("🧑‍💼  Officer list", "drawer_officer") { goTab("officer") })
        box.addView(menuItem("⏳  Waiting", "drawer_waiting") { goTab("waiting") })
        box.addView(menuItem("👥  Group check", "drawer_group") { openGear("group") })
        box.addView(menuItem("🤖  Auto-reply / Send mode", "drawer_send") { openGear("send") })
        box.addView(menuItem("📚  Knowledge / courses", "drawer_knowledge") { openGear("knowledge") })
        box.addView(menuItem("👤  Profile (app-wide settings)", "header_profile") { openProfileMenu() })
        box.addView(menuItem("⚙  App settings", "drawer_settings") { openApp { SettingsActivity.open(host) } })
        box.addView(menuItem("🛠  Check setup", "drawer_check_setup",
            sub = "Finds anything SINNOGRAM still needs") { openApp { SetupScanUi.openManual(host) } })
        box.addView(menuItem("ℹ  Help / Info", "drawer_help", sub = "Turns on Info mode: tap any control to read what it does") {
            InfoMode.enter(body, TabSettings.introKey(shownTab()))
        })
        box.addView(menuItem("About", "drawer_about") { openPage("about") })
    }

    // --- profile icon ---
    private fun profileButton(): View {
        val bmp = Profile.loadPhoto(host)
        if (bmp == null) {
            val b = imgBtn(R.drawable.ic_profile, if (prefs.locked) "Profile (locked)" else "Profile", sheetKind == "profile") { openProfileMenu() }
            InfoMode.mark(b, "header_profile")
            return b
        }
        val d = dp(28)
        return ImageView(ctx).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Profile"
            layoutParams = LinearLayout.LayoutParams(d, d).apply { setMargins(dp(4), 0, dp(4), 0) }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) { outline.setOval(0, 0, view.width, view.height) }
            }
            clipToOutline = true
            setOnClickListener { openProfileMenu() }
            InfoMode.mark(this, "header_profile")
        }
    }

    // A025: the profile icon opens app-wide settings (text size, updates, AI, sleep, PIN…)
    private fun openAppProfile() {
        closeSheet()
        if (prefs.locked) openApp { ProfileActivity.open(host) }
        else openApp { SettingsActivity.openProfile(host) }
    }

    private fun openProfileMenu() = openSheet("profile", left = false, widthDp = 270, topPx = headHeight()) { box ->
        box.addView(text(prefs.profName.ifBlank { "Profile" }, size() + 1f, GREEN_DARK, true)
            .apply { setPadding(dp(10), dp(4), dp(10), 0) })
        box.addView(text(Profile.summary(prefs), size() - 3f, MUTED, false).apply { setPadding(dp(10), 0, dp(10), dp(6)) })
        if (prefs.locked) {
            box.addView(menuItem("🔓  Unlock with PIN", "profile_lock", sub = "Sign back in on this phone") {
                openApp { ProfileActivity.open(host) }
            })
            return@openSheet
        }
        box.addView(menuItem("👤  Profile setup", "profile_setup", sub = "Name, role, office, phone, photo, signature") {
            openApp { ProfileActivity.open(host, "profile") }
        })
        if (Profile.hasPin(prefs)) {
            box.addView(menuItem("🔒  Lock (sign out)", "profile_lock", sub = "Asks for your PIN to open SINNO again") {
                prefs.locked = true
                lastLocked = true
                toast("Locked")
                renderBody()
                refreshUpdateBanner()
            })
        } else {
            box.addView(menuItem("🔒  Lock with a PIN", "profile_lock", sub = "Set a PIN first (sign in / sign out on this phone)") {
                openApp { ProfileActivity.open(host, "pin") }
            })
        }
        box.addView(menuItem("☁  Sign in to SINNOVATE account", "profile_signin", enabled = false,
            sub = "Coming soon – not available yet") {
            toast("Coming soon: there is no SINNOVATE account service yet. Nothing is sent anywhere.")
        })
        box.addView(menuItem("⚙  General settings", "app_settings",
            sub = "Text size, window, floating icon, sleep, AI, updates and other app-wide settings") {
            // A052: General settings opens the full App settings screen (not the Profile steps list)
            openApp { SettingsActivity.openAppSettings(host) }
        })
        box.addView(menuHeading("Tools"))
        box.addView(menuItem("📊  Daily stats", "profile_stats", sub = "Replies sent, waiting, answered today") { openPage("stats") })
        box.addView(menuItem("🕒  Working hours summary", "profile_hours", sub = "When SINNO answers and when it sleeps") { openPage("hours") })
        box.addView(menuItem("📄  Export Waiting / answered (CSV)", "profile_export", sub = "Saved to Downloads/SINNO") { exportCsvNow() })
        box.addView(menuItem("💾  Back up settings to a file", "profile_backup", sub = "No AI keys or PIN inside") { backupNow() })
        box.addView(menuItem("♻  Restore settings from a file", "profile_restore", sub = "Opens a file picker") {
            openApp { ProfileActivity.open(host, "backup") }
        })
        box.addView(menuHeading("Coming soon"))
        box.addView(menuItem("👥  Team / several officers", "profile_soon", enabled = false, sub = "Coming soon") { toast("Coming soon") })
        box.addView(menuItem("📈  Weekly report", "profile_soon", enabled = false, sub = "Coming soon") { toast("Coming soon") })
    }

    private fun exportCsvNow() {
        toast("Exporting…")
        io.execute {
            val msg = try { "Saved to " + Exports.exportCsv(host) } catch (e: Exception) { "Export failed: ${e.message}" }
            main.post { toast(msg) }
        }
    }

    private fun backupNow() {
        io.execute {
            val msg = try { "Saved to " + Exports.exportBackup(host) } catch (e: Exception) { "Backup failed: ${e.message}" }
            main.post { toast(msg) }
        }
    }

    // --- locked / pages ---
    private fun renderLocked(b: LinearLayout) {
        val box = card()
        box.addView(text("🔒  SINNO is locked", size() + 2f, GREEN_DARK, true))
        box.addView(text("The lists and quick actions are hidden until you enter your PIN. Auto-replies keep running unless you switch Auto-reply off in the app.",
            size() - 1f, MUTED, false).apply { setPadding(0, dp(6), 0, dp(6)) })
        val unlock = pill("Unlock with PIN", true) { openApp { ProfileActivity.open(host) } }
        InfoMode.mark(unlock, "profile_lock")
        box.addView(unlock)
        b.addView(box)
    }

    private fun backPill(): TextView = pill(if (page == "issues") "‹  Back to Home" else "‹  Back to tabs", false) {
        page = null
        sleepNowOpen = false
        setPanelFocusable(false)
        renderBody()
    }

    private fun renderPage(b: LinearLayout, name: String) {
        b.addView(backPill())
        when (name) {
            "sleep" -> renderSleepPage(b)
            "stats" -> renderStats(b)
            "hours" -> renderHours(b)
            "about" -> renderAbout(b)
            "issues" -> renderIssues(b)
            else -> { page = null; renderBody() }
        }
        applyInfoChrome()
    }

    // Sleep editor opened by the gear on the top card: schedule on/off, start/end, 12/24-hour, Sleep now
    private fun renderSleepPage(b: LinearLayout) {
        b.addView(sleepPicker())
        val fmt = card()
        fmt.addView(section("Time format", GREEN_DARK))
        InfoMode.mark(fmt, "time_format")
        val is24 = SleepSchedule.use24h(prefs)
        fmt.addView(radioCard("12-hour (6:29 AM)", "Shows AM / PM", !is24, "time_format") {
            prefs.timeFormat = "12h"; renderBody()
        })
        fmt.addView(radioCard("24-hour (06:29)", "Shows 00:00 – 23:59", is24, "time_format") {
            prefs.timeFormat = "24h"; renderBody()
        })
        b.addView(fmt)
        if (SleepSchedule.overrideActive(prefs)) {
            val wake = pill("☀  Wake now", false) {
                prefs.sleepOverrideUntil = 0L
                toast("Woken – the one-off sleep is cleared")
                renderBody()
            }
            InfoMode.mark(wake, "wake_now")
            b.addView(wake)
        } else {
            b.addView(sleepNowPicker())
        }
    }

    private fun statLine(box: LinearLayout, name: String, value: String, color: Int = INK) {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(text(name, size() - 1f, MUTED, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text(value, size() + 1f, color, true))
        box.addView(row)
    }

    private fun renderStats(b: LinearLayout) {
        val today = Stats.day(host, 0)
        val yest = Stats.day(host, 1)
        val red = store.waitingUnanswered().size
        val box = card()
        box.addView(section("Daily stats", GREEN_DARK))
        InfoMode.mark(box, "profile_stats")
        box.addView(text("Counted on this phone only. Today so far:", size() - 2f, MUTED, false))
        statLine(box, "Replies sent today", today.replies.toString(), GREEN_DARK)
        statLine(box, "Messages received today", today.incoming.toString())
        statLine(box, "Chats answered today", today.chatsAnswered.toString())
        statLine(box, "Waiting now (not yet answered)", red.toString(), if (red > 0) RED else INK)
        statLine(box, "Officer list now", store.officerList().size.toString())
        box.addView(text("Earlier", size() - 2f, MUTED, true).apply { setPadding(0, dp(8), 0, 0) })
        statLine(box, "Replies sent yesterday", yest.replies.toString())
        statLine(box, "Replies sent in the last 7 days", Stats.repliesLast7Days(host).toString())
        b.addView(box)
    }

    private fun hm(mins: Int): String {
        val h = mins / 60
        val m = mins % 60
        return if (h == 0) "$m min" else if (m == 0) "$h h" else "$h h $m min"
    }

    private fun renderHours(b: LinearLayout) {
        val box = card()
        box.addView(section("Working hours summary", GREEN_DARK))
        InfoMode.mark(box, "profile_hours")
        fun line(s: String, color: Int = INK) = box.addView(text(s, size() - 1f, color, false).apply { setPadding(0, dp(4), 0, 0) })
        line("Auto-reply: " + if (prefs.enabled) "ON" else "OFF", if (prefs.enabled) GREEN_DARK else RED)
        val note = SleepSchedule.skipNote(prefs)
        line("Right now: " + (note ?: "active – SINNO answers"), if (note != null) RED else GREEN_DARK)
        if (prefs.sleepEnabled) {
            val s = SleepSchedule.minutes(prefs.sleepStart)
            val e = SleepSchedule.minutes(prefs.sleepEnd)
            val sleepLen = SleepSchedule.windowMinutes(s, e)
            line("Sleeps (silent): ${SleepSchedule.display(s, prefs)} → ${SleepSchedule.display(e, prefs)}  (${hm(sleepLen)})")
            line("Answers: ${SleepSchedule.display(e, prefs)} → ${SleepSchedule.display(s, prefs)}  (${hm((1440 - sleepLen).coerceAtLeast(0))})")
        } else {
            line("Sleep schedule: off – SINNO can answer all day")
        }
        if (prefs.quietOn) {
            line("Quiet hours: " + prefs.quietWindows.joinToString("; ") { QuietWindows.label(it) }.ifBlank { "no windows" })
        }
        line("Reply delay: ${prefs.replyDelayMin}–${prefs.replyDelayMax} s" + if (prefs.replyDelayRandom) ", random for each reply" else ", always the shortest wait")
        line("Pause AI for a chat: " + PauseLen.label(prefs.pauseChatMinutes))
        line("Most replies per chat per hour: ${prefs.maxPerHour}")
        line("Send mode: " + if (prefs.autoSendScreen) "Automatic" else "Manual")
        line("Times shown in " + if (SleepSchedule.use24h(prefs)) "24-hour form" else "12-hour form")
        if (prefs.profName.isNotBlank()) line("Officer: " + Profile.summary(prefs))
        b.addView(box)
    }

    private fun renderAbout(b: LinearLayout) {
        val box = card()
        box.addView(section("About SINNOGRAM", GREEN_DARK))
        box.addView(text("Version " + AppVersion.installedLabel(ctx) + "  (build ${AppVersion.installedCode(ctx)})", size(), INK, true))
        box.addView(text("Reads WhatsApp customer messages and writes or sends replies for SINNOVATE, using the AI provider you chose in Settings and the website knowledge in the app.",
            size() - 1f, MUTED, false).apply { setPadding(0, dp(6), 0, 0) })
        box.addView(text("Your settings, lists, profile and PIN stay on this phone. The app only talks to your AI provider and to the public releases list (to look for updates).",
            size() - 1f, MUTED, false).apply { setPadding(0, dp(6), 0, 0) })
        b.addView(box)
    }

    // Reply delay: one random wait per reply, min..max seconds. Same two prefs everywhere.
    private fun replyDelayCard(): LinearLayout {
        val box = card()
        box.addView(section("Reply delay", GREEN_DARK))
        InfoMode.mark(box, "reply_delay")
        val note = text("", size() - 2f, MUTED, false)
        val minV = text("", size(), INK, true).apply { gravity = Gravity.CENTER; minWidth = dp(56) }
        val maxV = text("", size(), INK, true).apply { gravity = Gravity.CENTER; minWidth = dp(56) }
        fun refresh() {
            minV.text = "${prefs.replyDelayMin} s"
            maxV.text = "${prefs.replyDelayMax} s"
            note.text = "Each automatic reply waits a random time between ${prefs.replyDelayMin} and ${prefs.replyDelayMax} seconds (a new random time every reply). Reading, writing and typing all happen inside that wait. SINNO cannot show WhatsApp's \"typing…\" to the customer while it waits."
        }
        fun line(name: String, v: TextView, step: (Int) -> Unit): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(name, size() - 1f, INK, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(iconBtn("▼", "Shorter", GREEN_DARK) { step(-5) })
            addView(v)
            addView(iconBtn("▲", "Longer", GREEN_DARK) { step(5) })
        }
        box.addView(line("Shortest", minV) { d ->
            prefs.replyDelayMin = (prefs.replyDelayMin + d).coerceIn(0, prefs.replyDelayMax)
            refresh()
        })
        box.addView(line("Longest", maxV) { d ->
            prefs.replyDelayMax = (prefs.replyDelayMax + d).coerceIn(prefs.replyDelayMin, 600)
            refresh()
        })
        box.addView(note)
        box.addView(pill("Reset to 10 s – 1 min", false) {
            prefs.setReplyDelay(10, 60)
            refresh()
        })
        refresh()
        return box
    }

    // "Check for updates: Automatic / Manual" inside the App updates card
    private fun updateModeRows(c: LinearLayout) {
        val t = text("Check for updates", size() - 1f, GREEN_DARK, true).apply { setPadding(0, dp(8), 0, 0) }
        InfoMode.mark(t, "update_mode")
        c.addView(t)
        c.addView(text("Automatic looks when SINNO or this icon starts and shows an Install prompt. Manual only checks when you tap the button below.",
            size() - 2f, MUTED, false))
        listOf("auto" to "Automatic", "manual" to "Manual").forEach { (id, label) ->
            val on = prefs.updateCheck == id
            val r = pill((if (on) "●  " else "○  ") + label, on) {
                prefs.updateCheck = id
                renderBody()
            }
            InfoMode.mark(r, if (id == "auto") "update_auto" else "update_manual")
            c.addView(r)
        }
    }

    private fun applyInfoChrome() {
        infoBtnView?.let { if (it is TextView) InfoMode.paintInfoButton(it) }
        infoBanner?.visibility = if (InfoMode.on) View.VISIBLE else View.GONE
        panelView?.let { InfoMode.outlineTree(it, InfoMode.on) }
        if (!InfoMode.on) SwipeRevealRow.closeOpen()
    }

    private fun openOverlaySettings() {
        try {
            startAct(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + host.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            toast("Open Settings and allow Display over other apps")
        }
    }

    private fun openUsageSettings() {
        try {
            startAct(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            toast("Open Settings and allow Usage access")
        }
    }

    private fun toast(s: String) = Toast.makeText(host, s, Toast.LENGTH_SHORT).show()
}
