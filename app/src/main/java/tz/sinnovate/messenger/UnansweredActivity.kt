/*
 * File: UnansweredActivity.kt
 * Purpose: Shows every chat whose customer is still waiting for a reply.
 * What it does: Lists waiting chats (newest first) with NEW / Imported / Group tags, how long they
 *               have waited, why the app did not reply, and the waiting messages. For each chat:
 *               "Let AI answer now" (when its WhatsApp notification is still there), "Draft reply"
 *               (the AI writes a reply you can edit, then it opens in WhatsApp ready to send),
 *               "Open in WhatsApp" and "Mark handled". A "New customers only" switch filters the list.
 *               ver004: second tab "Officer to respond" (chats the AI handed over to the Officer);
 *               tapping a name or number opens that chat in WhatsApp.
 * Created: 2026-12-05 (ver003; ver004 changes 2026-12-05)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

class UnansweredActivity : Activity() {

    companion object {
        // A064: Inbox → Draft reply: open this screen and start the AI draft for one chat (same draft flow as here)
        const val EXTRA_DRAFT_KEY = "draft_key"
        fun openDraft(ctx: android.content.Context, chatKey: String, officer: Boolean = false) {
            val i = Intent(ctx, UnansweredActivity::class.java).putExtra(EXTRA_DRAFT_KEY, chatKey).putExtra("officer", officer)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }
    }
    private var draftKey: String? = null

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var store: ChatStore
    private lateinit var prefs: Prefs
    private var newOnly = false
    private var officerTab = false

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!InfoMode.consumeBack()) super.onBackPressed()
    }

    override fun onDestroy() {
        TextScale.removeListener(this)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TextScale.bind(this) { if (!isFinishing) build() }
        store = ChatStore(this)
        prefs = Prefs(this)
        officerTab = intent?.getBooleanExtra("officer", false) ?: false
        draftKey = intent?.getStringExtra(EXTRA_DRAFT_KEY)
    }

    override fun onResume() {
        super.onResume()
        build()
        // A064: started from Inbox → Draft reply: write the draft once
        draftKey?.let { k ->
            draftKey = null
            val ch = store.chat(k)
            if (ch != null) draft(ch) else Toast.makeText(this, "This chat has no saved messages to draft from", Toast.LENGTH_LONG).show()
        }
    }

    // [P001] Build the list
    private fun build() {
        val c = UiKit.screen(this, "Unanswered", onGear = { SettingsActivity.open(this) }, onBack = { finish() })
        store.lastGroupReport()?.let { rep ->
            val rc = UiKit.card(this, "Last group check")
            rc.addView(UiKit.label(this, rep.take(1200) + if (rep.length > 1200) "…" else "", 0.85f))
            rc.addView(UiKit.button(this, "Share report", primary = false) {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Group check report").putExtra(Intent.EXTRA_TEXT, rep)
                startActivity(Intent.createChooser(i, "Share report"))
            })
            c.addView(rc)
        }
        val all = store.waiting()
        val red = store.waitingUnanswered()
        val officers = store.officerList()

        // [P006] Tabs: Waiting | Officer to respond  (Waiting number counts only unanswered / red)
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val waitTab = UiKit.button(this, "Waiting (${red.size})", primary = !officerTab) { officerTab = false; SwipeRevealRow.closeOpen(); build() }
        InfoMode.mark(waitTab, "tab_waiting")
        tabs.addView(waitTab,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, UiKit.dp(this@UnansweredActivity, 6), UiKit.dp(this@UnansweredActivity, 10)) })
        val offTab = UiKit.button(this, "Officer to respond (${officers.size})", primary = officerTab) { officerTab = true; SwipeRevealRow.closeOpen(); build() }
        InfoMode.mark(offTab, "tab_officer")
        tabs.addView(offTab,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, 0, UiKit.dp(this@UnansweredActivity, 10)) })
        c.addView(tabs)
        if (officerTab) { buildOfficer(c, officers); return }

        val list = if (newOnly) all.filter { it.isNew } else all
        val greenN = all.size - red.size
        val top = UiKit.card(this)
        top.addView(UiKit.label(this,
            if (red.isEmpty() && greenN == 0) "Nobody is waiting."
            else "${red.size} not answered · ${all.count { it.isNew && store.isUnanswered(it.key) }} new · ${greenN} already answered still listed",
            1f, true))
        top.addView(UiKit.label(this, AutoReplyLog.statusLine(this, prefs, store), 0.9f, false, UiKit.MUTED))
        top.addView(UiKit.button(this, "Answer all waiting") {
            val n = WaListenerService.instance?.answerAllWaiting { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            } ?: 0
            if (WaListenerService.instance == null)
                Toast.makeText(this, "Grant notification access first", Toast.LENGTH_LONG).show()
            else if (n == 0) Toast.makeText(this, "No live WhatsApp notification to reply through", Toast.LENGTH_LONG).show()
            else Toast.makeText(this, "Answering $n chat(s) now", Toast.LENGTH_SHORT).show()
            build()
        })
        top.addView(UiKit.switch(this, "New customers only", newOnly) { newOnly = it; build() })
        top.addView(UiKit.withGear(this, UiKit.button(this, "Import a WhatsApp chat", primary = false) {
            startActivity(Intent(this, ImportActivity::class.java))
        }, "How to import") {
            startActivity(Intent(this, ImportActivity::class.java))
        })
        c.addView(top)

        if (list.isEmpty()) {
            c.addView(UiKit.card(this).apply {
                addView(UiKit.label(this@UnansweredActivity, "Nobody is waiting. 🎉", 1f, false, UiKit.MUTED))
            })
        }
        list.forEach { c.addView(swipeWrap(chatCard(it), { ManualReplyWatch.open(this, it) }, { store.noteAnswered(it.key); build() })) }
    }

    // [P002] One waiting chat
    private fun chatCard(ch: ChatStore.Chat): LinearLayout {
        val tags = listOfNotNull(
            if (ch.isNew) "NEW" else null,
            if (ch.imported) "Imported" else null,
            if (ch.group) "Group" else null,
            if (store.isJoined(prefs.groupCheckName, ch.number, ch.name)) "Joined" else null
        ).joinToString(" · ")
        val unanswered = store.isUnanswered(ch.key)
        val card = UiKit.card(this, ch.name + if (tags.isNotEmpty()) "   [$tags]" else "")
        val status = UiKit.label(this,
            if (unanswered) "✖  Not answered" else "✓  Already answered",
            0.95f, true, if (unanswered) UiKit.RED else UiKit.GREEN)
        InfoMode.mark(status, if (unanswered) "status_unanswered" else "status_answered")
        // Insert status just under the title
        card.addView(status, 1)
        tapToOpen(card, ch.number, ch.pkg)
        if (store.isJoined(prefs.groupCheckName, ch.number, ch.name)) {
            card.addView(UiKit.label(this, "✓ Joined " + prefs.groupCheckName, 0.9f, true, UiKit.GREEN))
        }
        val reason = ch.reason.ifBlank { if (unanswered) "not answered" else "replied" }
        val reasonView = UiKit.label(this, "Reason: $reason", 0.95f, true,
            UiKit.reasonColor(unanswered)).apply {
            typeface = UiKit.reasonTypeface()
            alpha = 1f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { showFullReason(reason) }
            setOnLongClickListener { showFullReason(reason); true }
        }
        card.addView(reasonView)
        card.addView(UiKit.label(this,
            "Waiting ${ago(ch.lastInAt)}" + (ch.number?.let { "\n+$it" } ?: ""),
            0.85f, false, if (ch.isNew) UiKit.RED else UiKit.MUTED))
        ch.pending.takeLast(4).forEach {
            card.addView(UiKit.label(this, "• " + it.text.take(300) + if (it.img != null) "  (photo ready)" else "", 0.92f).apply {
                setPadding(0, UiKit.dp(this@UnansweredActivity, 4), 0, 0)
            })
        }
        if (ch.pending.size > 4) card.addView(UiKit.label(this, "…and ${ch.pending.size - 4} earlier", 0.8f, false, UiKit.MUTED))

        val svc = WaListenerService.instance
        val needsApproval = ch.group && unanswered &&
            (ch.reason == GroupGuard.NEEDS_APPROVAL ||
                (prefs.groupApprovalRequired && !prefs.isGroupAutoAllowed(ch.key, ch.name)))
        if (needsApproval) {
            if (svc != null && svc.isLive(ch.key)) {
                card.addView(UiKit.button(this, "Approve & send") { answerNow(svc, ch, approved = true) })
            }
            card.addView(UiKit.button(this, "Edit", primary = false) { draft(ch) })
            card.addView(UiKit.button(this, "Dismiss", primary = false) { store.noteAnswered(ch.key); build() })
        } else if (svc != null && svc.isLive(ch.key)) {
            card.addView(UiKit.button(this, "Let AI answer now") { answerNow(svc, ch, approved = true) })
        }
        if (!needsApproval) {
            card.addView(UiKit.button(this, "Draft reply", primary = svc?.isLive(ch.key) != true) { draft(ch) })
        }
        if (ch.group) {
            val allowed = prefs.isGroupAutoAllowed(ch.key, ch.name)
            card.addView(UiKit.button(this,
                if (allowed) "Don't auto-reply in this group" else "Allow auto-reply for this group",
                primary = false) { toggleGroupAllow(ch) })
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(UiKit.button(this, "Open in WhatsApp", primary = false) {
            ManualReplyWatch.open(this, ch)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { setMargins(0, 0, UiKit.dp(this@UnansweredActivity, 6), 0) })
        val handled = UiKit.button(this, "Clear", primary = false) {}
        ConfirmClear.bind(handled, prefs, "Clear") { store.noteAnswered(ch.key); build() }
        row.addView(handled, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        return card
    }

    // [P003] Live chat: the app replies through the notification straight away
    private fun answerNow(svc: WaListenerService, ch: ChatStore.Chat, approved: Boolean = true) {
        if (prefs.apiKey(prefs.provider).isBlank()) {
            Toast.makeText(this, "Add an API key in Settings ⚙ first", Toast.LENGTH_LONG).show(); return
        }
        val sleepNote = SleepSchedule.skipNote(prefs)
        Toast.makeText(this,
            if (sleepNote != null) "$sleepNote – you asked for a reply, so SINNO will still write."
            else "Writing a reply…", Toast.LENGTH_LONG).show()
        val ok = svc.answerNow(ch.key, { msg ->
            Toast.makeText(this, msg.take(200), Toast.LENGTH_LONG).show()
            build()
        }, approvedByTap = approved)
        if (!ok) {
            Toast.makeText(this, "The notification is gone – use Draft reply", Toast.LENGTH_LONG).show()
            build()
        }
    }

    // [P004] AI drafts a reply (with imported photos); you edit it, then open WhatsApp to send
    private fun draft(ch: ChatStore.Chat) {
        if (prefs.apiKey(prefs.provider).isBlank()) {
            Toast.makeText(this, "Add an API key in Settings ⚙ first", Toast.LENGTH_LONG).show(); return
        }
        val sleepNote = SleepSchedule.skipNote(prefs)
        if (sleepNote != null) Toast.makeText(this, "$sleepNote – you asked for a draft, so SINNO will still write.", Toast.LENGTH_LONG).show()
        val wait = AlertDialog.Builder(this).setMessage("Writing a draft…").setCancelable(false).show()
        io.execute {
            try {
                var hist = store.history(ch.key)
                if (hist.isEmpty() || hist.last().role != "user") {
                    hist = hist + ch.pending.map { AiClient.Msg("user", it.text) }
                }
                val imgs = ch.pending.mapNotNull { it.img }.mapNotNull { p ->
                    File(p).takeIf { it.exists() }?.readText()
                }
                if (imgs.isNotEmpty() && hist.isNotEmpty()) {
                    val last = hist.last()
                    hist = hist.dropLast(1) + AiClient.Msg(last.role, last.text, imgs)
                }
                CourseData.refreshIfStale(prefs)
                val (prov, raw) = AiClient.askWithFallback(prefs,
                    AiClient.systemFor(prefs, ch.name, ch.group, hist) +
                        FollowUp.directive(FollowUp.trailing(hist)), hist)
                val text = AiClient.splitOfficer(raw).first
                runOnUiThread { wait.dismiss(); showDraft(ch, text, prov, hist) }
            } catch (e: Exception) {
                runOnUiThread {
                    wait.dismiss()
                    Toast.makeText(this, "AI failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // [P005] Editable draft → opens the chat in WhatsApp with the text typed, marks it handled
    private fun showDraft(ch: ChatStore.Chat, text: String, provider: String = "", hist: List<AiClient.Msg> = emptyList()) {
        val box = UiKit.input(this, "Reply", text, lines = 5)
        val pad = UiKit.dp(this, 20)
        val wrap = LinearLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(box) }
        AlertDialog.Builder(this)
            .setTitle("Reply to ${ch.name}")
            .setView(wrap)
            .setPositiveButton("Open in WhatsApp") { _, _ ->
                val t = box.text.toString()
                store.add(ch.key, "assistant", t, prefs.historySize)
                store.markReplied(ch.key, "replied by you")
                store.log(ch.name, "OUT", "[draft, sent from WhatsApp] $t")
                if (provider.isNotEmpty()) ReplyReview.record(this, ch.name, ch.number, ch.pkg, hist, t, provider, "AI draft sent by you from WhatsApp")
                WaOpen.open(this, ch.number, ch.pkg, t)
                ManualReplyWatch.start(this, ch.key, ch.name)
            }
            .setNeutralButton("New draft") { _, _ -> draft(ch) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // [P007] Officer tab: chats the AI handed over
    private fun buildOfficer(c: LinearLayout, list: List<ChatStore.Officer>) {
        if (list.isEmpty()) {
            c.addView(UiKit.card(this).apply {
                addView(UiKit.label(this@UnansweredActivity, "Nothing for the Officer right now.", 1f, false, UiKit.MUTED))
            })
            return
        }
        list.forEach { o ->
            val card = UiKit.card(this, o.name)
            tapToOpen(card, o.number, o.pkg)
            if (store.isJoined(prefs.groupCheckName, o.number, o.name)) {
                card.addView(UiKit.label(this, "✓ Joined " + prefs.groupCheckName, 0.9f, true, UiKit.GREEN))
            }
            card.addView(UiKit.label(this, "Handed over: ${ago(o.time)}" + (o.number?.let { " · +$it" } ?: ""),
                0.85f, false, UiKit.RED))
            card.addView(UiKit.label(this, "Customer: " + o.question.ifBlank { "(see chat)" }, 0.92f).apply {
                setPadding(0, UiKit.dp(this@UnansweredActivity, 6), 0, 0)
            })
            card.addView(UiKit.label(this, "AI said: " + o.aiReply, 0.85f, false, UiKit.MUTED).apply {
                setPadding(0, UiKit.dp(this@UnansweredActivity, 4), 0, 0)
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(UiKit.button(this, "Open in WhatsApp") { WaOpen.open(this, o.number, o.pkg, null) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, UiKit.dp(this@UnansweredActivity, 6), 0) })
            val done = UiKit.button(this, "Clear", primary = false) {}
            ConfirmClear.bind(done, prefs, "Clear") { store.officerDone(o.key); build() }
            row.addView(done, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row)
            val unanswered = store.isUnanswered(o.key)
            val status = UiKit.label(this,
                if (unanswered) "✖  Not answered" else "✓  Already answered",
                0.95f, true, if (unanswered) UiKit.RED else UiKit.GREEN)
            InfoMode.mark(status, if (unanswered) "status_unanswered" else "status_answered")
            card.addView(status, 1)
            c.addView(swipeWrap(card, { WaOpen.open(this, o.number, o.pkg, null) }, { store.officerDone(o.key); build() }))
        }
    }

    // [P008] Tapping the chat's name/number at the top of a card opens it in WhatsApp
    private fun tapToOpen(card: LinearLayout, number: String?, pkg: String?) {
        val title = card.getChildAt(0) ?: return
        title.setOnClickListener { WaOpen.open(this, number, pkg, null) }
        (title as? android.widget.TextView)?.paintFlags =
            (title as android.widget.TextView).paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
    }

    private fun swipeWrap(front: View, onOpen: () -> Unit, onClear: () -> Unit): View {
        val swipe = SwipeRevealRow(this)
        swipe.setFront(front)
        swipe.onOpenChat = onOpen
        swipe.canSwipe = { !InfoMode.on }
        var armed = false
        var revert: Runnable? = null
        swipe.setOnDelete {
            if (!prefs.confirmClear) {
                onClear()
                Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
            } else if (!armed) {
                armed = true
                Toast.makeText(this, "Tap Delete again to clear", Toast.LENGTH_SHORT).show()
                revert?.let { swipe.removeCallbacks(it) }
                val r = Runnable { armed = false }
                revert = r
                swipe.postDelayed(r, 3000)
            } else {
                armed = false
                onClear()
                Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
            }
        }
        swipe.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, UiKit.dp(this@UnansweredActivity, 12)) }
        return swipe
    }

    // "5 min ago", "3 h ago", "2 days ago"
    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60_000
        return when {
            m < 1 -> "just now"
            m < 60 -> "$m min"
            m < 1440 -> "${m / 60} h"
            else -> "${m / 1440} day(s)"
        }
    }

    private fun toggleGroupAllow(ch: ChatStore.Chat) {
        if (prefs.isGroupAutoAllowed(ch.key, ch.name)) {
            prefs.setGroupAutoAllowed(ch.key, ch.name, false)
            Toast.makeText(this, "This group needs approval again", Toast.LENGTH_SHORT).show()
            build()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Allow auto-reply in this group?")
            .setMessage("SINNO will automatically reply in “${ch.name}” without asking each time (still subject to quiet hours, the ignore list and other rules). “Reply in group chats” must also be on.")
            .setPositiveButton("Allow") { _, _ ->
                prefs.setGroupAutoAllowed(ch.key, ch.name, true)
                Toast.makeText(this, "Auto-reply allowed for this group", Toast.LENGTH_SHORT).show()
                build()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showFullReason(reason: String) {
        android.app.AlertDialog.Builder(this)
            .setTitle("Reason")
            .setMessage(reason)
            .setPositiveButton("OK", null)
            .show()
    }
}
