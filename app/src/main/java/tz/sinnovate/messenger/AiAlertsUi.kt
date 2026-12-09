/*
 * File: AiAlertsUi.kt
 * Purpose: The 🔔 bell with a count of AI problems, and the list it opens (A034).
 * What it does: bell() is a small red "🔔 2" pill for the main-screen header (floating panel title
 *               bar) and every Settings screen's title bar; it is hidden when there are no
 *               problems and updates live (AiAlerts.changed). Tapping it opens a list in the same
 *               style as "Finish setting up SINNOGRAM" (but never shown by itself): each problem
 *               with the AI's name, what went wrong, when (last time, first time, how many times)
 *               and buttons: Fix AI key (Settings → AI setup), Test again (a quick check in the
 *               background with ProviderConnect.test) and Dismiss. Key values are never shown.
 *               From the floating panel over other apps the list opens on the main screen.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

object AiAlertsUi {

    const val EXTRA_SHOW = "tz.sinnovate.messenger.SHOW_AI_ALERTS"
    const val TITLE = "AI problems"
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var box: LinearLayout? = null

    fun bell(ctx: Context, compact: Boolean, onTap: () -> Unit): TextView {
        val d = ctx.resources.displayMetrics.density
        val tv = TextView(ctx).apply {
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TextScale.sp(ctx, if (compact) 11f else 12f))
            setPadding((6 * d).toInt(), (2 * d).toInt(), (7 * d).toInt(), (2 * d).toInt())
            background = GradientDrawable().apply {
                setColor(0xFFC0392B.toInt())
                cornerRadius = 10 * d
            }
            visibility = View.GONE
            setOnClickListener { onTap() }
            setOnLongClickListener { onTap(); true }
        }
        InfoMode.mark(tv, "ai_bell")
        AiAlerts.watch(tv) {
            // A060: plus material reply mistakes found by Claude and new daily reply-review reports
            val n = AiAlerts.count(ctx) + ReplyReview.bellCount(ctx)
            tv.text = "🔔 $n"
            tv.contentDescription = "AI problems and reply review: $n"
            tv.visibility = if (n > 0) View.VISIBLE else View.GONE
        }
        return tv
    }

    // From the overlay (no Activity): open the main screen with the list
    fun open(ctx: Context) {
        if (ctx is Activity) { show(ctx); return }
        try {
            ctx.startActivity(Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_SHOW, true))
        } catch (_: Exception) { }
    }

    // MainActivity.onResume: true when the list was asked for (the setup reminder then waits)
    fun handleIntent(act: Activity): Boolean {
        if (act.intent?.getBooleanExtra(EXTRA_SHOW, false) != true) return false
        act.intent.removeExtra(EXTRA_SHOW)
        show(act)
        return true
    }

    fun show(act: Activity) {
        if (act.isFinishing) return
        if (dialog?.isShowing == true) { render(act); return }
        val b = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.space(act, 16)
            setPadding(p, p / 2, p, 0)
            setBackgroundColor(Color.WHITE)
        }
        val d = AlertDialog.Builder(act)
            .setTitle(TITLE)
            .setView(ScrollView(act).apply { addView(b) })
            .setNegativeButton("Close", null)
            .create()
        d.setOnDismissListener { if (dialog === d) { dialog = null; box = null } }
        dialog = d; box = b
        render(act)
        try { d.show() } catch (_: Exception) { dialog = null; box = null }
    }

    private fun render(act: Activity) {
        val b = box ?: return
        b.removeAllViews()
        val list = AiAlerts.list(act)
        if (list.isEmpty()) {
            b.addView(UiKit.label(act, "No AI problems ✔", 1f, true, UiKit.GREEN_DARK))
            b.addView(UiKit.label(act, "The bell comes back when an AI key is rejected or the AI service cannot be reached.",
                0.85f, false, UiKit.MUTED))
            ReplyReviewUi.bellSection(act, b) { render(act) }     // A060
            return
        }
        val prefs = Prefs(act)
        b.addView(UiKit.label(act, "${list.size} problem(s). Auto-replies can fail until they are fixed.", 0.9f, false, UiKit.MUTED))
        list.forEach { a ->
            b.addView(UiKit.divider(act))
            val who = AiClient.label(a.provider) + if (a.provider == prefs.provider) " (main AI)" else " (fallback)"
            b.addView(UiKit.label(act, "✖ $who", 1f, true, UiKit.RED).apply { setPadding(0, UiKit.space(act, 8), 0, 0) })
            b.addView(UiKit.label(act, a.title + if (a.test) "  — test alert" else "", 0.95f, true, UiKit.INK))
            val whenText = if (a.last > 0L) {
                "Last: " + SleepSchedule.dateTime(a.last, prefs) +
                    (if (a.count > 1) " · ${a.count} times since " + SleepSchedule.dateTime(a.first, prefs) else "")
            } else "Found by checking the saved key."
            b.addView(UiKit.label(act, whenText, 0.85f, false, UiKit.MUTED))
            if (a.kind == AiAlerts.Kind.KEY) b.addView(UiKit.button(act, "Fix AI key") { fixKey(act) })
            b.addView(UiKit.button(act, "Test again", primary = a.kind != AiAlerts.Kind.KEY) { testAgain(act, a.provider) })
            if (a.stored) b.addView(UiKit.button(act, "Dismiss", primary = false) {
                AiAlerts.dismiss(act, a.provider); render(act)
            })
        }
        ReplyReviewUi.bellSection(act, b) { render(act) }     // A060
    }

    private fun fixKey(act: Activity) {
        try { SettingsActivity.open(act, "ai") } catch (_: Exception) { }
    }

    private fun testAgain(act: Activity, p: String) {
        val app = act.applicationContext
        val key = Prefs(app).apiKey(p)
        if (key.isBlank()) {
            Toast.makeText(act, "No API key saved for ${AiClient.label(p)}. Tap Fix AI key.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(act, "Testing ${AiClient.label(p)}…", Toast.LENGTH_SHORT).show()
        io.execute {
            val err = try { ProviderConnect.test(p, key.trim()) } catch (_: Exception) { "Could not reach" }
            if (err == null) {
                AiAlerts.ok(p)
                try { Prefs(app).setKeyVerified(p, true); SetupScan.clearRejected(app) } catch (_: Exception) { }
            } else {
                AiAlerts.failedMessage(p, key, err)
            }
            main.post {
                Toast.makeText(app, err ?: "${AiClient.label(p)} works ✓", Toast.LENGTH_LONG).show()
                if (dialog?.isShowing == true && !act.isFinishing) render(act)
            }
        }
    }
}
