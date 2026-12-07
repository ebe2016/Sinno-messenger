/*
 * File: SetupScanUi.kt
 * Purpose: The "Finish setting up SINNOGRAM" reminder and the manual "Check setup" screen (A033).
 * What it does: One pop-up (never two at once) lists every incomplete check from SetupScan, each
 *               row with its own fix button that jumps to the exact Android screen (or flips the
 *               setting directly for "Turn on" / "Turn on Auto-reply"). When the user comes back,
 *               onResume refreshes the list, so it shrinks and closes by itself once everything
 *               passes (no "All set" pop-up on normal opens). It opens on every app open while
 *               anything is incomplete (MainActivity, after the restore card and the sign-up
 *               offer). "Later" only closes it until the next open. Required rows cannot be
 *               hidden; optional rows have "Skip, don't show again" (hides that row only). Check setup
 *               (Settings, floating-icon menu) shows all rows again and ends with "All set ✔"
 *               when nothing is missing. Every startActivity is wrapped and falls back to App info.
 *               A047: header uses "1 step left" / "2 steps left"; optional rows are tagged
 *               Recommended once; each row has Info-mode help; Accessibility buttons are ordered
 *               with Allow restricted settings first on Android 13+.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

object SetupScanUi {

    const val EXTRA_MANUAL = "tz.sinnovate.messenger.CHECK_SETUP"
    const val TITLE = "Finish setting up SINNOGRAM"
    const val TITLE_OK = "All set ✔"
    const val TITLE_CHECK = "Check setup"

    private var dialog: AlertDialog? = null
    private var owner: Activity? = null
    private var content: LinearLayout? = null
    private var host: InfoHost? = null
    private var titleView: android.widget.TextView? = null
    private var infoFromDialog = false
    private var manual = false

    private val helpKey = mapOf(
        "notif_access" to "setup_notif_access",
        "watch_business" to "setup_watch_business",
        "ai_key" to "setup_ai_key",
        "battery" to "setup_battery",
        "auto_reply" to "setup_auto_reply",
        "notifications" to "setup_notifications",
        "overlay" to "setup_overlay",
        "accessibility" to "setup_accessibility",
        "account" to "setup_account",
        "invite_link" to "setup_invite_link"
    )

    fun showing(): Boolean = dialog?.isShowing == true

    // Called on every open of the main screen (after the first-run dialogs) and by Check setup intents.
    fun onOpen(act: Activity) {
        if (act.isFinishing) return
        if (act.intent?.getBooleanExtra(EXTRA_MANUAL, false) == true) {
            act.intent.removeExtra(EXTRA_MANUAL)
            runManual(act)
            return
        }
        if (refresh(act)) return
        try {
            if (Prefs(act).locked) return   // the PIN screen is up: no setup pop-up over it
            SetupScan.maybeTestKey(act) { refresh(act) }
            if (SetupScan.incomplete(act, SetupScan.scan(act)).isEmpty()) return
        } catch (_: Exception) { return }
        show(act, false)
    }

    // "Check setup" menu entries: show every row again and finish with All set ✔ when nothing is missing
    fun runManual(act: Activity) {
        if (act.isFinishing) return
        SetupScan.unhideAll(act)
        try { SetupScan.maybeTestKey(act) { refresh(act) } } catch (_: Exception) { }
        if (showing() && owner === act) { manual = true; render(act); return }
        show(act, true)
    }

    // From a menu that may be on the overlay (floating panel, no Activity): open the main screen with the scan.
    fun openManual(ctx: Context) {
        if (ctx is Activity) { runManual(ctx); return }
        try {
            ctx.startActivity(Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_MANUAL, true))
        } catch (_: Exception) { }
    }

    // Returning from a settings screen: re-check and shrink the list. True if the pop-up is showing for act.
    fun refresh(act: Activity): Boolean {
        if (!showing()) { release(null); return false }
        if (owner !== act) {
            if (owner?.isFinishing == true || owner?.isDestroyed == true) release(null)
            return true   // still visible in another screen: do not open a second one
        }
        render(act)
        return true
    }

    // Floating panel opened over another app: no safe place for the pop-up, so say it with a toast
    // (at most once every 2 minutes) and point to the drawer entry. The full pop-up shows on the main screen.
    private var lastNudge = 0L
    fun nudge(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - lastNudge < 120_000L) return
        try {
            val n = SetupScan.incomplete(ctx, SetupScan.scan(ctx)).size
            if (n == 0) return
            lastNudge = now
            Toast.makeText(ctx.applicationContext,
                "SINNOGRAM setup: ${SetupScan.stepsLeft(n)}. Open ☰ → Check setup.", Toast.LENGTH_LONG).show()
        } catch (_: Exception) { }
    }

    // The screen that owns the pop-up is going away
    fun release(act: Activity?) {
        if (act != null && owner !== act) return
        if (infoFromDialog) { InfoMode.exit(); infoFromDialog = false }
        try { dialog?.dismiss() } catch (_: Exception) { }
        dialog = null; owner = null; content = null; host = null; titleView = null
    }

    private fun show(act: Activity, asManual: Boolean) {
        if (showing()) return
        manual = asManual
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.space(act, 16)
            setPadding(p, p / 2, p, 0)
            setBackgroundColor(android.graphics.Color.WHITE)
        }
        val scroll = ScrollView(act).apply { addView(box, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        val infoHost = InfoHost(act)
        lateinit var iBtn: android.widget.TextView
        iBtn = InfoMode.infoButton(act, overlay = false, onDark = false,
            onEnter = { infoFromDialog = true; InfoMode.enterLayer(infoHost.layer, box, "setup_dialog") }
        ) { InfoMode.paintInfoButton(iBtn) }
        InfoMode.mark(iBtn, "info")
        infoHost.infoBtn = iBtn
        infoHost.contentRoot = box
        val wrap = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.WHITE)
            val head = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val p = UiKit.space(act, 16)
                setPadding(p, p, p / 2, 0)
            }
            val title = UiKit.label(act, if (asManual) TITLE_CHECK else TITLE, 1.1f, true, UiKit.GREEN_DARK)
            titleView = title
            head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(iBtn)
            addView(head)
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        infoHost.addView(wrap, FrameLayoutParams(act))
        val d = AlertDialog.Builder(act)
            .setView(infoHost)
            .setNegativeButton(if (asManual) "Close" else "Later", null)
            .create()
        d.setOnDismissListener {
            if (dialog === d) {
                if (InfoMode.on) InfoMode.exit()
                dialog = null; owner = null; content = null; host = null; titleView = null
            }
        }
        dialog = d; owner = act; content = box; host = infoHost
        render(act)
        if (dialog !== d) return   // nothing to show after all
        try { d.show() } catch (_: Exception) { dialog = null; owner = null; content = null; host = null; titleView = null }
    }

    private fun FrameLayoutParams(act: Activity) =
        android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun render(act: Activity) {
        val d = dialog ?: return
        val box = content ?: return
        val checks = try { SetupScan.scan(act) } catch (_: Exception) { return }
        val rows = if (manual) checks.filter { !it.ok } else SetupScan.incomplete(act, checks)
        if (rows.isEmpty() && !manual) { release(act); return }   // all done: stop showing
        box.removeAllViews()
        if (rows.isEmpty()) {
            titleView?.text = TITLE_OK
            box.addView(UiKit.label(act, "Everything SINNOGRAM needs is set up.", 1f, true, UiKit.GREEN_DARK))
        } else {
            titleView?.text = if (manual) TITLE_CHECK else TITLE
            val req = rows.count { it.required }
            val head = UiKit.label(act,
                SetupScan.stepsLeft(rows.size) + (if (req > 0) " · $req required" else "") +
                    ". Tap a button to fix it; this list updates when you come back.", 0.9f, false, UiKit.MUTED)
            InfoMode.mark(head, "setup_intro")
            box.addView(head)
            rows.forEach { addRow(act, box, it) }
        }
        if (manual) {
            val ok = checks.filter { it.ok }
            if (ok.isNotEmpty()) {
                box.addView(UiKit.divider(act))
                ok.forEach { c ->
                    box.addView(UiKit.label(act, if (c.note.isNotBlank()) c.note else "✔ ${c.title}", 0.9f, false,
                        if (c.note.isNotBlank()) UiKit.MUTED else UiKit.GREEN))
                }
            }
        }
        val h = host
        if (h != null && InfoMode.on && !InfoMode.browse) h.layer.startWalkthrough(box, "setup_dialog")
    }

    private fun addRow(act: Activity, box: LinearLayout, c: SetupScan.Check) {
        box.addView(UiKit.divider(act))
        val tag = if (c.required) "" else " · Recommended"
        val title = UiKit.label(act, (if (c.required) "✖ " else "○ ") + c.title + tag,
            1f, true, if (c.required) UiKit.RED else UiKit.GREEN_DARK).apply { setPadding(0, UiKit.space(act, 8), 0, 0) }
        helpKey[c.id]?.let { InfoMode.mark(title, it) }
        box.addView(title)
        if (c.detail.isNotBlank()) box.addView(UiKit.label(act, c.detail, 0.85f, false, UiKit.MUTED))
        c.actions.forEachIndexed { i, a ->
            box.addView(UiKit.button(act, a.label, primary = i == 0) { perform(act, a.kind) })
        }
        if (!c.required) {
            box.addView(UiKit.button(act, SetupScan.hideLabel(c.id), primary = false) {
                SetupScan.hide(act, c.id)
                render(act)
            })
        }
    }

    // ---- fixes ----

    private fun perform(act: Activity, kind: SetupScan.Kind) {
        when (kind) {
            SetupScan.Kind.WATCH_BUSINESS_ON -> { Prefs(act).watchBusiness = true; render(act) }
            SetupScan.Kind.AUTO_REPLY_ON -> { Prefs(act).enabled = true; render(act) }
            SetupScan.Kind.NOTIF_ACCESS -> openNotificationAccess(act)
            SetupScan.Kind.RESTRICTED_SETTINGS -> {
                Toast.makeText(act, "Tap ⋮ (top right) → Allow restricted settings, confirm with your PIN or fingerprint, then come back.",
                    Toast.LENGTH_LONG).show()
                openAppInfo(act)
            }
            SetupScan.Kind.APP_INFO -> {
                Toast.makeText(act, "Open Battery and choose Unrestricted, then come back.", Toast.LENGTH_LONG).show()
                openAppInfo(act)
            }
            SetupScan.Kind.BATTERY_OPT -> openBattery(act)
            SetupScan.Kind.OVERLAY -> start(act, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${act.packageName}")))
            SetupScan.Kind.ACCESSIBILITY -> start(act, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            SetupScan.Kind.SIGN_IN -> try { SignUpActivity.open(act) } catch (_: Exception) { openAppInfo(act) }
            SetupScan.Kind.ADD_AI_KEY -> try { SettingsActivity.open(act, "ai") } catch (_: Exception) { openAppInfo(act) }
            SetupScan.Kind.ADD_INVITE_LINK -> try { SettingsActivity.open(act, "group") } catch (_: Exception) { openAppInfo(act) }
            SetupScan.Kind.ALLOW_NOTIFICATIONS -> try { NotifyPrompt.allow(act) } catch (_: Exception) { openAppInfo(act) }
        }
    }

    private fun openNotificationAccess(act: Activity) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                act.startActivity(Intent("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS")
                    .putExtra("android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME", SetupScan.listenerComponent(act)))
                return
            } catch (_: Exception) { }
        }
        start(act, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun openBattery(act: Activity) {
        try {
            act.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${act.packageName}")))
            return
        } catch (_: Exception) { }
        start(act, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    fun openAppInfo(act: Activity) {
        try {
            act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${act.packageName}")))
        } catch (_: Exception) { }
    }

    // startActivity that never crashes: falls back to App info
    private fun start(act: Activity, i: Intent) {
        try { act.startActivity(i) } catch (_: Exception) { openAppInfo(act) }
    }
}
