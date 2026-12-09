/*
 * File: ReplyReviewUi.kt
 * Purpose: Screens of "Reply review (Claude)" (A060).
 * What it does: The reply-review part of the 🔔 list (material findings and new daily reports), the finding
 *               sheet (customer message, reply, why it is wrong, better reply, Open WhatsApp chat, Copy, Dismiss),
 *               the daily report sheet (counts, mistakes, patterns, suggested instruction lines each with
 *               "Add to instructions" and "Dismiss", Share as text), the list of past reports, opening a sheet
 *               from a notification, and the "Reply review (Claude)" row in AI jobs (on/off, report time,
 *               Claude model, status, Run review now, Past reports). A suggested line is added to
 *               "Instructions for the AI" ONLY when "Add to instructions" is tapped. Opening the chat never
 *               types or sends anything.
 * Created: 2026-12-09 (A060)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

object ReplyReviewUi {

    private val main = Handler(Looper.getMainLooper())

    private fun sheet(act: Activity, title: String, fill: (LinearLayout, () -> Unit) -> Unit): AlertDialog? {
        if (act.isFinishing) return null
        val b = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.space(act, 16)
            setPadding(p, p / 2, p, p / 2)
        }
        val d = AlertDialog.Builder(act).setTitle(title).setView(ScrollView(act).apply { addView(b) })
            .setNegativeButton("Close", null).create()
        fill(b) { d.dismiss() }
        return try { d.show(); d } catch (_: Exception) { null }
    }

    private fun section(act: Activity, box: LinearLayout, head: String, body: String) {
        if (body.isBlank()) return
        box.addView(UiKit.label(act, head, 0.9f, true, UiKit.INK).apply { setPadding(0, UiKit.space(act, 8), 0, 0) })
        box.addView(UiKit.label(act, body, 0.95f, false, UiKit.INK).apply { setTextIsSelectable(true) })
    }

    // [P001] The reply-review rows inside the 🔔 list
    fun bellSection(act: Activity, box: LinearLayout, rerender: () -> Unit) {
        val findings = ReplyReview.openFindings(act)
        val reports = ReplyReview.unseenReports(act)
        if (findings.isEmpty() && reports.isEmpty()) return
        box.addView(UiKit.divider(act))
        box.addView(UiKit.label(act, "🔎 Reply review (Claude)", 1f, true, UiKit.INK).apply { setPadding(0, UiKit.space(act, 8), 0, 0) })
        val prefs = Prefs(act)
        findings.sortedByDescending { it.item.time }.forEach { f ->
            val m = f.item
            box.addView(UiKit.label(act, "⚠ Material mistake · " + ReplyReviewLogic.categoryLabel(m.category), 0.95f, true, UiKit.RED))
            box.addView(UiKit.label(act, m.chat + " · " + SleepSchedule.dateTime(m.time, prefs) + "\n" + m.why, 0.85f, false, UiKit.MUTED))
            box.addView(UiKit.button(act, "Open") { showFinding(act, m.id, rerender) })
            box.addView(UiKit.button(act, "Dismiss", primary = false) { ReplyReview.dismissFinding(act, m.id); rerender() })
        }
        reports.forEach { r ->
            box.addView(UiKit.label(act, "📋 Daily report " + r.day, 0.95f, true, UiKit.INK))
            box.addView(UiKit.label(act, "${r.reviewed} reviewed · ${r.ok} OK · ${r.minor} minor · ${r.material} material", 0.85f, false, UiKit.MUTED))
            box.addView(UiKit.button(act, "Open report") { showReport(act, r.day, rerender) })
        }
    }

    // [P002] One material finding
    fun showFinding(act: Activity, id: String, after: () -> Unit = {}) {
        val f = ReplyReview.finding(act, id) ?: run { Toast.makeText(act, "This finding is no longer kept.", Toast.LENGTH_LONG).show(); return }
        val m = f.item
        val prefs = Prefs(act)
        sheet(act, "Material mistake") { b, close ->
            b.addView(UiKit.label(act, ReplyReviewLogic.categoryLabel(m.category), 1f, true, UiKit.RED))
            b.addView(UiKit.label(act, m.chat + " · " + SleepSchedule.dateTime(m.time, prefs) + " · " + m.provider +
                " (" + m.model + ") · " + m.source, 0.85f, false, UiKit.MUTED))
            section(act, b, "Customer wrote (" + m.lang + ")", m.customer)
            section(act, b, "SINNOGRAM replied", m.reply)
            section(act, b, "Why it is wrong", m.why)
            section(act, b, "Better reply", m.corrected)
            section(act, b, "Suggested instruction line", m.suggestion)
            b.addView(UiKit.button(act, "Open WhatsApp chat") {
                // opens the chat only; nothing is typed or sent
                if (m.number != null) WaOpen.open(act, m.number, m.pkg, null) else WaOpen.openByName(act, m.chat)
            })
            if (m.corrected.isNotBlank()) b.addView(UiKit.button(act, "Copy better reply", primary = false) {
                try {
                    (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("Better reply", m.corrected))
                    Toast.makeText(act, "Copied", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) { }
            })
            if (!f.dismissed) b.addView(UiKit.button(act, "Dismiss", primary = false) {
                ReplyReview.dismissFinding(act, m.id); close(); after()
            })
        }
    }

    // [P003] One daily report: suggestions are added to the instructions only on tap
    fun showReport(act: Activity, day: String, after: () -> Unit = {}) {
        val r = ReplyReview.report(act, day) ?: run { Toast.makeText(act, "This report is no longer kept.", Toast.LENGTH_LONG).show(); return }
        ReplyReview.markSeen(act, day)
        after()
        sheet(act, "Daily reply review – $day") { b, _ ->
            val text = ReplyReviewLogic.reportText(r)
            b.addView(UiKit.label(act, text, 0.9f, false, UiKit.INK).apply { setTextIsSelectable(true) })
            r.mistakes.forEach { m ->
                b.addView(UiKit.button(act, "Open: " + ReplyReviewLogic.clock(m.time) + " " + m.chat, primary = false) { showFinding(act, m.id) })
            }
            if (r.suggestions.isNotEmpty()) {
                b.addView(UiKit.divider(act))
                b.addView(UiKit.label(act, "Teach ChatGPT: add a line to Instructions for the AI", 0.95f, true, UiKit.INK))
                r.suggestions.forEachIndexed { i, s -> suggestionRow(act, b, day, i, s) }
            }
            b.addView(UiKit.button(act, "Share as text", primary = false) { share(act, text) })
        }
    }

    private fun suggestionRow(act: Activity, b: LinearLayout, day: String, i: Int, s: ReplyReviewLogic.Suggestion) {
        val state = UiKit.label(act, "", 0.85f, true, UiKit.MUTED)
        val line = UiKit.label(act, "${i + 1}. " + s.text, 0.95f, false, UiKit.INK).apply { setTextIsSelectable(true) }
        b.addView(line)
        b.addView(state)
        val add = UiKit.button(act, "Add to instructions") { }
        val dismiss = UiKit.button(act, "Dismiss", primary = false) { }
        fun paint(st: String) {
            state.text = when (st) { "added" -> "✔ Added to Instructions for the AI"; "dismissed" -> "Dismissed"; else -> "" }
            add.visibility = if (st == "new") android.view.View.VISIBLE else android.view.View.GONE
            dismiss.visibility = add.visibility
        }
        add.setOnClickListener {
            // [A060] the ONLY place a suggestion changes the instructions: the user's tap
            val prefs = Prefs(act)
            val before = prefs.systemPrompt
            val updated = ReplyReviewLogic.withSuggestion(before, s.text)
            if (updated != before && !prefs.setSystemPromptNow(updated)) {
                Toast.makeText(act, "Couldn't save the instructions. Try again.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            ReplyReview.setSuggestion(act, day, i, "added")
            paint("added")
            Toast.makeText(act, if (updated == before) "Already in the instructions" else "Added to Instructions for the AI", Toast.LENGTH_LONG).show()
        }
        dismiss.setOnClickListener {
            ReplyReview.setSuggestion(act, day, i, "dismissed")
            paint("dismissed")
        }
        b.addView(add)
        b.addView(dismiss)
        paint(s.state)
    }

    private fun share(act: Activity, text: String) {
        try {
            act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "SINNOGRAM reply review").putExtra(Intent.EXTRA_TEXT, text), "Share report"))
        } catch (_: Exception) { }
    }

    // [P004] Past reports (kept 40 days)
    fun showReports(act: Activity) {
        val list = ReplyReview.reports(act)
        sheet(act, "Reply review reports") { b, close ->
            if (list.isEmpty()) b.addView(UiKit.label(act, "No reports yet. The first one is made at the report time.", 0.9f, false, UiKit.MUTED))
            list.forEach { r ->
                b.addView(UiKit.button(act, r.day + " · ${r.reviewed} reviewed · ${r.material} material", primary = false) {
                    close(); showReport(act, r.day)
                })
            }
        }
    }

    // [P005] From a notification: MainActivity.onResume
    fun handleIntent(act: Activity): Boolean {
        val i = act.intent ?: return false
        i.getStringExtra(ReplyReview.EXTRA_FINDING)?.let { id ->
            i.removeExtra(ReplyReview.EXTRA_FINDING); showFinding(act, id); return true
        }
        i.getStringExtra(ReplyReview.EXTRA_REPORT)?.let { day ->
            i.removeExtra(ReplyReview.EXTRA_REPORT); showReport(act, day); return true
        }
        return false
    }

    // [P006] The "Reply review (Claude)" row in AI jobs
    fun addJobBlock(act: Activity, card: LinearLayout, rebuild: () -> Unit) {
        val prefs = Prefs(act)
        val hasKey = prefs.apiKey("claude").isNotBlank()
        val on = prefs.reviewOn
        val mark = if (on && hasKey) "✔ " else "✖ "
        val head = UiKit.label(act, mark + "Reply review (Claude)", 0.95f, true, if (on && hasKey) UiKit.GREEN else UiKit.MUTED)
        InfoMode.mark(head, "reply_review")
        card.addView(head)
        card.addView(UiKit.label(act,
            "Claude checks every sent AI reply each hour, puts material mistakes on the 🔔 bell and writes a daily report " +
                "with instruction lines that teach ChatGPT not to repeat them. It never writes to customers.", 0.85f, false, UiKit.MUTED))
        val status = UiKit.label(act, "Status: " + ReplyReviewLogic.jobStatus(on, hasKey, prefs.reviewLastLine), 0.85f, true,
            if (!hasKey) UiKit.RED else UiKit.INK)
        card.addView(status)
        if (!hasKey) {
            card.addView(UiKit.button(act, ReplyReviewLogic.NO_KEY) { UiKit.scrollToSection(act, "ai") })
        }
        card.addView(UiKit.switch(act, "Review replies with Claude (hourly) and send a daily report", on) { v ->
            prefs.reviewSwitch = if (v) 1 else 0          // written only by this tap
            ReplyReview.schedule(act)
            main.post { rebuild() }
        })
        card.addView(UiKit.label(act, "Daily report time (Tanzania time, HH:MM)", 0.85f, false, UiKit.MUTED))
        val time = UiKit.input(act, "21:00", ReplyReviewLogic.formatClock(prefs.reviewReportMinutes))
        card.addView(time)
        card.addView(UiKit.button(act, "Save report time", primary = false) {
            val m = ReplyReviewLogic.parseClock(time.text.toString())
            if (m == null) {
                Toast.makeText(act, "Type a time like 21:00", Toast.LENGTH_LONG).show()
            } else {
                prefs.reviewReportMinutes = m
                ReplyReview.schedule(act, reportTimeChanged = true)
                Toast.makeText(act, "Daily report at " + ReplyReviewLogic.formatClock(m) + " Tanzania time", Toast.LENGTH_LONG).show()
            }
        })
        card.addView(UiKit.label(act, "Claude model for the review", 0.85f, false, UiKit.MUTED))
        card.addView(UiKit.dropdown(act, ReplyReviewLogic.MODELS, prefs.reviewModel) { id ->
            if (id != prefs.reviewModel) prefs.reviewModel = id
        })
        card.addView(UiKit.button(act, "Run review now", primary = false) {
            if (!hasKey) { Toast.makeText(act, ReplyReviewLogic.NO_KEY, Toast.LENGTH_LONG).show(); return@button }
            if (!prefs.reviewOn) { Toast.makeText(act, "Turn Reply review on first", Toast.LENGTH_LONG).show(); return@button }
            status.text = "Status: reviewing…"
            ReplyReview.runNow(act) { line -> main.post { status.text = "Status: $line" } }
        })
        card.addView(UiKit.button(act, "Past reports", primary = false) { showReports(act) })
    }
}
