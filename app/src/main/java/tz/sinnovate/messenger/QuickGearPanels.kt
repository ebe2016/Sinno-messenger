/*
 * File: QuickGearPanels.kt
 * Purpose: The inline ⚙ settings panels under each Quick actions button and tab heading (A043).
 * What it does: build(id) returns a collapsible panel for one gear: reply / reply now, send course
 *               link, pause AI, sleep now, send to Officer list, check WhatsApp group, auto-reply,
 *               and the three tab headings (quick, officer, waiting). Every row reads and writes
 *               the same Prefs keys as the full Settings screen, so a change in either place shows
 *               in both. Panels with typed fields have a SectionSave Save button and a ✔ Done
 *               button that saves any pending change and folds the panel; panels with only
 *               switches and dropdowns apply at once and just have ✔ Done. A header line links to
 *               the matching full Settings section. FloatingBubble keeps which panel is open
 *               (only one at a time) and re-draws.
 */
package tz.sinnovate.messenger

import android.app.AlertDialog
import android.content.Context
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast

class QuickGearPanels(
    private val ctx: Context,
    private val prefs: Prefs,
    private val overlay: Boolean,
    private val openSettings: (String) -> Unit,
    private val onDone: () -> Unit,
    private val rerender: () -> Unit
) {
    companion object {
        // Gear id -> (panel title, matching Settings section)
        val PANELS = linkedMapOf(
            "tab_quick" to ("Quick actions settings" to "lists"),
            "tab_officer" to ("Officer settings" to "lists"),
            "tab_waiting" to ("Waiting settings" to "lists"),
            "reply" to ("Reply settings" to "send"),
            "course" to ("Course link settings" to "knowledge"),
            "pause" to ("Pause AI settings" to "timing"),
            "sleep" to ("Sleep and quiet hours" to "sleep"),
            "officer" to ("Officer list settings" to "lists"),
            "group" to ("Group check settings" to "group"),
            "auto" to ("Auto-reply settings" to "send"),
            "scan" to ("Scan unanswered chats settings" to "lists")
        )

        // Panels that contain typed fields (the bubble must be focusable while one is open)
        val NEEDS_KEYBOARD = setOf("reply", "course", "pause", "group", "auto")

        // Pure (mirrored in tools/test_quick_gears.py)
        fun nextOpen(current: String?, tapped: String): String? = if (current == tapped) null else tapped

        fun halfHourOptions(prefs: Prefs, current: Int): List<Pair<String, String>> {
            val l = (0 until 48).map { (it * 30).toString() to SleepSchedule.display(it * 30, prefs) }.toMutableList()
            if (l.none { it.first == current.toString() }) l.add(current.toString() to SleepSchedule.display(current, prefs))
            return l
        }
    }

    private fun lbl(s: String, muted: Boolean = true) =
        UiKit.label(ctx, s, 0.85f, false, if (muted) UiKit.MUTED else UiKit.INK)

    private fun num(e: EditText, d: Int) = e.text.toString().trim().toIntOrNull() ?: d

    private fun frame(id: String): LinearLayout {
        val (title, section) = PANELS[id] ?: ("Settings" to "send")
        val box = UiKit.card(ctx)
        box.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 8)) }
        box.addView(UiKit.label(ctx, "⚙  $title", 1.05f, true, UiKit.GREEN))
        return box
    }

    // ✔ Done: save anything pending, then fold the panel
    private fun footer(box: LinearLayout, id: String, saveBtn: Button? = null, save: SectionSave? = null) {
        if (saveBtn != null) box.addView(saveBtn)
        box.addView(UiKit.button(ctx, "More settings…", primary = false) {
            openSettings(PANELS[id]?.second ?: "send")
        })
        box.addView(UiKit.button(ctx, "✔ Done", primary = true) {
            if (save != null && saveBtn != null && save.isDirty()) saveBtn.performClick()
            onDone()
        })
    }

    private fun confirmAutomatic(onYes: () -> Unit, onNo: () -> Unit) {
        try {
            val d = AlertDialog.Builder(ctx)
                .setTitle("Switch Send mode to Automatic?")
                .setMessage("SINNO will send replies to customers directly, with no extra tap from you. Tap Save to apply.")
                .setPositiveButton("Use Automatic") { _, _ -> onYes() }
                .setNegativeButton("Keep Manual") { _, _ -> onNo() }
                .setOnCancelListener { onNo() }
                .create()
            if (overlay) d.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            d.show()
        } catch (_: Exception) { onYes() }
    }

    fun build(id: String): LinearLayout = when (id) {
        "reply" -> reply()
        "course" -> course()
        "pause" -> pause()
        "sleep" -> sleep()
        "officer", "tab_officer" -> lists(id, waiting = false)
        "tab_waiting" -> lists(id, waiting = true)
        "tab_quick" -> quickTab()
        "group" -> group()
        "auto" -> auto()
        "scan" -> scan()
        else -> frame(id).also { footer(it, id) }
    }

    // ---- SINNO reply / Reply now: send mode, delay, quote ----
    private fun reply(): LinearLayout {
        val box = frame("reply")
        val save = SectionSave(ctx)
        var auto = prefs.autoSendScreen
        save.track("send", auto.toString())
        box.addView(UiKit.sectionHeading(ctx, "Send mode"))
        lateinit var dd: Spinner
        val opts = listOf("false" to "Manual — SINNO drafts, you tap Send", "true" to "Automatic — SINNO sends directly")
        dd = UiKit.dropdown(ctx, opts, auto.toString()) { pick ->
            val want = pick == "true"
            if (want && !auto) {
                confirmAutomatic(
                    onYes = { auto = true; save.set("send", "true") },
                    onNo = { UiKit.setDropdown(dd, opts, auto.toString()) })
            } else { auto = want; save.set("send", want.toString()) }
        }
        InfoMode.mark(dd, "send_mode")
        box.addView(dd)
        val dmin = UiKit.input(ctx, "seconds", prefs.replyDelayMin.toString(), number = true)
        val dmax = UiKit.input(ctx, "seconds", prefs.replyDelayMax.toString(), number = true)
        save.watch("dmin", dmin, "qg_reply_dmin").watch("dmax", dmax, "qg_reply_dmax")
        box.addView(UiKit.sectionHeading(ctx, "Reply delay (seconds)"))
        box.addView(lbl("Shortest wait")); box.addView(dmin)
        box.addView(lbl("Longest wait")); box.addView(dmax)
        box.addView(UiKit.sectionHeading(ctx, "Quote"))
        box.addView(UiKit.switch(ctx, "Quote the customer's message when it isn't the latest", prefs.quoteNotLatest) { on ->
            prefs.quoteNotLatest = on
        })
        val btn = save.button {
            prefs.autoSendScreen = auto
            prefs.setReplyDelay(num(dmin, 10), num(dmax, 60))
            true
        }
        footer(box, "reply", btn, save)
        return box
    }

    // ---- Send course link: extra course notes the AI reads ----
    private fun course(): LinearLayout {
        val box = frame("course")
        val save = SectionSave(ctx)
        box.addView(lbl("The course link comes from the svt.ac.tz course data. Add your own notes (prices, dates, which link to prefer) for the AI here."))
        val notes = UiKit.input(ctx, "Extra course notes", prefs.courseNotes, lines = 4)
        save.watch("notes", notes, "qg_course_notes")
        box.addView(notes)
        val btn = save.button { prefs.courseNotes = notes.text.toString(); true }
        footer(box, "course", btn, save)
        return box
    }

    // ---- Pause AI: length ----
    private fun pause(): LinearLayout {
        val box = frame("pause")
        val save = SectionSave(ctx)
        box.addView(UiKit.sectionHeading(ctx, "Pause AI length (when you tap Pause AI)"))
        val cur = prefs.pauseChatMinutes
        val picks = listOf(15 to "15 min", 30 to "30 min", 60 to "1 h", 120 to "2 h", 240 to "4 h", -1 to "Until tomorrow")
        val opts = picks.map { it.first.toString() to it.second }.toMutableList()
        if (opts.none { it.first == cur.toString() }) opts.add(cur.toString() to PauseLen.label(cur))
        box.addView(UiKit.dropdown(ctx, opts, cur.toString()) { id ->
            id.toIntOrNull()?.let { prefs.pauseChatMinutes = it; rerender() }
        })
        box.addView(UiKit.switch(ctx, "Pause auto-reply after I reply myself", prefs.pauseAfterManualReply) { on ->
            prefs.pauseAfterManualReply = on
        })
        val mins = UiKit.input(ctx, "minutes", prefs.pauseMinutes.toString(), number = true)
        save.watch("mins", mins, "qg_pause_mins")
        box.addView(lbl("Pause length after I reply myself (min)")); box.addView(mins)
        val btn = save.button { prefs.pauseMinutes = num(mins, 60); true }
        footer(box, "pause", btn, save)
        return box
    }

    // ---- Sleep now: schedule and quiet hours ----
    private fun sleep(): LinearLayout {
        val box = frame("sleep")
        val save = SectionSave(ctx)
        box.addView(lbl(SleepSchedule.statusLine(prefs) ?: "Not sleeping now.", false))
        box.addView(UiKit.sectionHeading(ctx, "Sleep schedule"))
        box.addView(UiKit.switch(ctx, "Sleep schedule on", prefs.sleepEnabled) { on -> prefs.sleepEnabled = on })
        var start = SleepSchedule.minutes(prefs.sleepStart)
        var end = SleepSchedule.minutes(prefs.sleepEnd)
        save.track("start", start.toString()).track("end", end.toString())
        box.addView(lbl("Start"))
        box.addView(UiKit.dropdown(ctx, halfHourOptions(prefs, start), start.toString()) { v ->
            start = v.toInt(); save.set("start", v)
        })
        box.addView(lbl("End"))
        box.addView(UiKit.dropdown(ctx, halfHourOptions(prefs, end), end.toString()) { v ->
            end = v.toInt(); save.set("end", v)
        })
        box.addView(UiKit.sectionHeading(ctx, "Quiet hours"))
        box.addView(UiKit.switch(ctx, "No replies during quiet hours", prefs.quietOn) { on -> prefs.quietOn = on })
        var qs = prefs.quietStart
        var qe = prefs.quietEnd
        save.track("qs", qs.toString()).track("qe", qe.toString())
        val hours = (0..23).map { it.toString() to SleepSchedule.display(it * 60, prefs) }
        box.addView(lbl("Start hour"))
        box.addView(UiKit.dropdown(ctx, hours, qs.toString()) { v -> qs = v.toInt(); save.set("qs", v) })
        box.addView(lbl("End hour"))
        box.addView(UiKit.dropdown(ctx, hours, qe.toString()) { v -> qe = v.toInt(); save.set("qe", v) })
        val btn = save.button {
            prefs.quietStart = qs
            prefs.quietEnd = qe
            SleepSchedule.confirmLongWindow(ctx, prefs, start, end, overlay) {
                prefs.sleepStart = SleepSchedule.format(start)
                prefs.sleepEnd = SleepSchedule.format(end)
                prefs.sleepUserSet = true
                save.markSaved()
            }
            false
        }
        footer(box, "sleep", btn, save)
        return box
    }

    // ---- Officer / Waiting lists ----
    private fun lists(id: String, waiting: Boolean): LinearLayout {
        val box = frame(id)
        box.addView(UiKit.switch(ctx, "Confirm before clearing", prefs.confirmClear) { on -> prefs.confirmClear = on })
        box.addView(UiKit.sectionHeading(ctx, "Keep answered chats"))
        box.addView(UiKit.dropdown(ctx, listOf("24" to "24 hours", "0" to "Until cleared"),
            if (prefs.keepAnsweredHours == 0) "0" else "24") { v -> prefs.keepAnsweredHours = v.toInt() })
        if (waiting) {
            box.addView(UiKit.switch(ctx, "Hide group chats from Waiting when groups are off", prefs.hideGroupsFromWaiting) { on ->
                prefs.hideGroupsFromWaiting = on
            })
            box.addView(UiKit.switch(ctx, "Reply in group chats", prefs.groups) { on -> prefs.groups = on })
        }
        footer(box, id)
        return box
    }

    // ---- Quick actions tab: which buttons are shown ----
    private fun quickTab(): LinearLayout {
        val box = frame("tab_quick")
        box.addView(UiKit.sectionHeading(ctx, "Show these quick actions"))
        listOf("reply" to "SINNO, reply to this chat", "course" to "Send course link",
            "pause" to "Pause AI for this chat", "officer" to "Send to Officer list",
            "scan" to "Scan unanswered chats", "toggle" to "Auto-reply ON/OFF").forEach { (qid, label) ->
            box.addView(UiKit.switch(ctx, label, prefs.quickAction(qid)) { on ->
                prefs.setQuickAction(qid, on)
                rerender()
            })
        }
        footer(box, "tab_quick")
        return box
    }

    // ---- Check WhatsApp group: default group, invite link, if-not-in-group mode ----
    private fun group(): LinearLayout {
        val box = frame("group")
        val save = SectionSave(ctx)
        box.addView(UiKit.switch(ctx, GroupInvitePolicy.SWITCH_LABEL, prefs.checkInviteAfterReply) { on ->
            prefs.checkInviteAfterReply = on
            if (on) GroupAddAfterReply.resume(ctx)
            rerender()
        })
        box.addView(UiKit.sectionHeading(ctx, GroupInvitePolicy.MODE_LABEL))
        box.addView(UiKit.dropdown(ctx, GroupInvitePolicy.MODE_OPTIONS, prefs.inviteIfNotJoined) { v ->
            prefs.inviteIfNotJoined = v
            rerender()
        })
        val viaWa = UiKit.switch(ctx, "Use WhatsApp's own Invite button when it can't add (instead of my message with the link)",
            prefs.inviteViaWhatsAppButton) { on -> prefs.inviteViaWhatsAppButton = on }
        InfoMode.mark(viaWa, "invite_via_whatsapp")
        box.addView(viaWa)
        box.addView(UiKit.sectionHeading(ctx, "Default group"))
        val cur = prefs.groupCheckName
        val opts = mutableListOf(GroupFlow.GROUP_2 to (GroupFlow.GROUP_2 + "  (default)"), GroupFlow.GROUP_1 to GroupFlow.GROUP_1)
        val sel = opts.firstOrNull { GroupFlow.norm(it.first) == GroupFlow.norm(cur) }?.first
            ?: cur.also { opts.add(cur to "Custom: $cur") }
        var chosen = sel
        save.track("group", chosen)
        box.addView(UiKit.dropdown(ctx, opts, sel) { v -> chosen = v; save.set("group", v) })
        val link = UiKit.input(ctx, "Group invite link", prefs.groupInviteLink)
        val tpl = UiKit.input(ctx, "Invite message ({name} {link})", prefs.groupInviteTemplate, lines = 2)
        save.watch("link", link, "qg_group_link").watch("tpl", tpl, "qg_group_tpl")
        box.addView(UiKit.sectionHeading(ctx, "Group invite link"))
        if (GroupInvitePolicy.needsInviteLink(prefs.checkInviteAfterReply, prefs.inviteIfNotJoined) &&
            prefs.groupInviteLink.isBlank()) {
            box.addView(UiKit.label(ctx, "Add the group invite link — required to send an invite.", 0.9f, true, UiKit.RED))
        }
        box.addView(link)
        box.addView(UiKit.sectionHeading(ctx, "Invite message"))
        box.addView(tpl)
        val btn = save.button {
            if (chosen.isBlank() || GroupFlow.isStatusRow(chosen)) {
                Toast.makeText(ctx, "Pick a valid group (not My status)", Toast.LENGTH_SHORT).show()
                return@button false
            }
            prefs.groupCheckName = chosen
            prefs.groupInviteLink = link.text.toString().trim()
            prefs.groupInviteTemplate = tpl.text.toString()
            true
        }
        footer(box, "group", btn, save)
        return box
    }

    // ---- Auto-reply: limits and group replies ----
    private fun auto(): LinearLayout {
        val box = frame("auto")
        val save = SectionSave(ctx)
        box.addView(UiKit.switch(ctx, "Reply in group chats", prefs.groups) { on -> prefs.groups = on })
        box.addView(UiKit.switch(ctx, "Pause auto-reply after I reply myself", prefs.pauseAfterManualReply) { on ->
            prefs.pauseAfterManualReply = on
        })
        val per = UiKit.input(ctx, "replies", prefs.maxPerHour.toString(), number = true)
        save.watch("per", per, "qg_auto_per_hour")
        box.addView(UiKit.sectionHeading(ctx, "Most replies per chat per hour"))
        box.addView(per)
        val btn = save.button { prefs.maxPerHour = num(per, 6); true }
        footer(box, "auto", btn, save)
        return box
    }

    // ---- Scan unanswered chats: how far back, auto-greeting chats, opening to confirm ----
    private fun scan(): LinearLayout {
        val box = frame("scan")
        box.addView(UiKit.sectionHeading(ctx, "How far back to scan"))
        val cur = prefs.scanHours.toString()
        val opts = ChatScan.WINDOW_OPTIONS.toMutableList()
        if (opts.none { it.first == cur }) opts.add(cur to "Last $cur hours")
        box.addView(UiKit.dropdown(ctx, opts, cur) { v -> prefs.scanHours = v.toIntOrNull() ?: 24 })
        box.addView(UiKit.switch(ctx, "Include chats where only an auto-greeting followed", prefs.scanIncludeGreeting) { on ->
            prefs.scanIncludeGreeting = on
        })
        box.addView(UiKit.switch(ctx, "Open a chat to confirm when the list is unclear", prefs.scanConfirmOpen) { on ->
            prefs.scanConfirmOpen = on
        })
        box.addView(lbl("Group chats are skipped unless “Reply in group chats” is on. In quiet hours found chats are held, not sent."))
        footer(box, "scan")
        return box
    }
}
