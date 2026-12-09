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
            "groupcard" to ("Group check settings" to "group"),
            "status" to ("Status, quiet hours and sleep settings" to "sleep"),
            "auto" to ("Auto-reply settings" to "send"),
            "scan" to ("Scan unanswered chats settings" to "lists")
        )

        // Panels that contain typed fields (the bubble must be focusable while one is open)
        val NEEDS_KEYBOARD = setOf("reply", "course", "pause", "group", "groupcard", "status", "auto")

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
        "group", "groupcard" -> group(id)
        "status" -> status()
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

    // ---- Group check (A053): on/off, the two exclusive tick boxes, the list of groups with a tick each ----
    private var groupFormName = ""
    private var groupFormLink = ""
    private var groupFormOpen = false
    private var groupEditId: String? = null

    private fun watchText(e: EditText, set: (String) -> Unit) {
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { set(s?.toString() ?: "") }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
    }

    private fun confirmDeleteGroup(g: GroupList.Group) {
        try {
            val d = AlertDialog.Builder(ctx)
                .setTitle("Delete ${g.name}?")
                .setMessage("SINNO stops checking and inviting to this group. Invitations already sent are not affected.")
                .setPositiveButton("Delete") { _, _ ->
                    prefs.inviteGroups = GroupList.remove(prefs.inviteGroups, g.id)
                    if (groupEditId == g.id) { groupEditId = null; groupFormOpen = false }
                    rerender()
                }
                .setNegativeButton("Keep", null)
                .create()
            if (overlay) d.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            d.show()
        } catch (_: Exception) {
            prefs.inviteGroups = GroupList.remove(prefs.inviteGroups, g.id); rerender()
        }
    }

    // Returns an error text for a name/link that cannot be saved, or null
    private fun groupProblem(name: String, link: String, exceptId: String?): String? {
        if (name.isBlank()) return "Type the group name"
        if (GroupFlow.isStatusRow(name)) return "Pick a valid group (not My status)"
        if (prefs.inviteGroups.any { it.id != exceptId && GroupFlow.norm(it.name) == GroupFlow.norm(name) })
            return "That group is already in the list"
        if (link.isNotBlank() && !link.trim().startsWith("http")) return "The invite link should start with https://chat.whatsapp.com/"
        return null
    }

    private fun group(id: String): LinearLayout {
        val box = frame(id)
        val save = SectionSave(ctx)
        val onSw = UiKit.switch(ctx, "Group check on", prefs.checkInviteAfterReply) { on ->
            prefs.checkInviteAfterReply = on
            if (on) GroupAddAfterReply.resume(ctx)
            rerender()
        }
        InfoMode.mark(onSw, "check_invite_after_reply")
        box.addView(onSw)
        box.addView(UiKit.sectionHeading(ctx, GroupInvitePolicy.MODE_LABEL))
        InviteModeUi.add(ctx, box, prefs) { rerender() }
        val viaWa = UiKit.switch(ctx, "Use WhatsApp's own Invite button when it can't add (instead of my message with the link)",
            prefs.inviteViaWhatsAppButton) { on -> prefs.inviteViaWhatsAppButton = on }
        InfoMode.mark(viaWa, "invite_via_whatsapp")
        box.addView(viaWa)

        // I. the groups: name + invite link, add / edit / delete. II. a tick box per group
        val gh = UiKit.sectionHeading(ctx, "Groups (tick the ones to check and invite to)")
        InfoMode.mark(gh, "group_list")
        box.addView(gh)
        val groups = prefs.inviteGroups
        if (groups.isEmpty()) box.addView(lbl("No groups yet. Add one below."))
        groups.forEach { g ->
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 4)) }
            val cb = android.widget.CheckBox(ctx).apply {
                text = g.name
                isChecked = g.selected
                setTextColor(UiKit.INK)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(ctx))
                setOnCheckedChangeListener { _, on ->
                    prefs.inviteGroups = GroupList.tick(prefs.inviteGroups, g.id, on)
                    rerender()
                }
            }
            InfoMode.mark(cb, "group_tick")
            row.addView(cb)
            row.addView(lbl(if (g.link.isBlank()) "No invite link yet" else g.link))
            val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val edit = UiKit.button(ctx, "Edit", primary = false) {
                groupEditId = g.id; groupFormOpen = true; groupFormName = g.name; groupFormLink = g.link; rerender()
            }
            val del = UiKit.button(ctx, "Delete", primary = false) { confirmDeleteGroup(g) }
            InfoMode.mark(edit, "group_edit"); InfoMode.mark(del, "group_delete")
            btns.addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            btns.addView(del, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(btns)
            box.addView(row)
        }
        if (groupFormOpen) {
            val editing = groups.firstOrNull { it.id == groupEditId }
            box.addView(lbl(if (editing != null) "Edit group" else "Add a group", false))
            val nm = UiKit.input(ctx, "Group name (exactly as in WhatsApp)", groupFormName)
            val lk = UiKit.input(ctx, "Group invite link", groupFormLink)
            watchText(nm) { groupFormName = it }
            watchText(lk) { groupFormLink = it }
            box.addView(nm); box.addView(lk)
            val saveG = UiKit.button(ctx, if (editing != null) "Save group" else "Add group", primary = true) {
                val bad = groupProblem(groupFormName, groupFormLink, editing?.id)
                if (bad != null) { Toast.makeText(ctx, bad, Toast.LENGTH_SHORT).show(); return@button }
                prefs.inviteGroups = if (editing != null) GroupList.edit(prefs.inviteGroups, editing.id, groupFormName, groupFormLink)
                else GroupList.add(prefs.inviteGroups, groupFormName, groupFormLink)
                groupFormOpen = false; groupEditId = null; groupFormName = ""; groupFormLink = ""
                rerender()
            }
            InfoMode.mark(saveG, "group_add")
            box.addView(saveG)
            box.addView(UiKit.button(ctx, "Cancel", primary = false) {
                groupFormOpen = false; groupEditId = null; groupFormName = ""; groupFormLink = ""; rerender()
            })
        } else {
            val add = UiKit.button(ctx, "＋ Add a group", primary = false) {
                groupFormOpen = true; groupEditId = null; groupFormName = ""; groupFormLink = ""; rerender()
            }
            InfoMode.mark(add, "group_add")
            box.addView(add)
        }
        if (GroupInvitePolicy.needsInviteLink(prefs.checkInviteAfterReply, prefs.inviteIfNotJoined) &&
            GroupList.withLink(GroupList.selected(groups)).isEmpty()) {
            box.addView(UiKit.label(ctx, "Add the group invite link — required to send an invite.", 0.9f, true, UiKit.RED))
        }
        val tplInit = prefs.groupInviteTemplate
        val tpl = UiKit.input(ctx, "Invite message ({name} {link})", tplInit, lines = 2)
        save.watch("tpl", tpl, "qg_group_tpl")
        box.addView(UiKit.sectionHeading(ctx, "Invite message (the links of all ticked groups go in {link})"))
        box.addView(tpl)
        box.addView(UiKit.sectionHeading(ctx, InvitePreview.HEADING))
        box.addView(InvitePreview.view(ctx, tpl, { GroupList.selected(prefs.inviteGroups) }))
        val btn = save.button {
            // A062: written only when this box was changed (an older open copy never puts old text back)
            if (tpl.text.toString() != tplInit) prefs.groupInviteTemplate = tpl.text.toString()
            true
        }
        footer(box, id, btn, save)
        return box
    }

    // ---- Status card (A053): quiet hours windows, random reply delay, sleep schedule, send mode, limits ----
    private fun dayChips(days: Int, onToggle: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        QuietWindows.DAY_NAMES.forEachIndexed { d, n ->
            val on = (days and QuietWindows.dayBit(d)) != 0
            val chip = android.widget.TextView(ctx).apply {
                text = n
                gravity = android.view.Gravity.CENTER
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(ctx) * 0.8f)
                setTextColor(if (on) android.graphics.Color.WHITE else UiKit.GREEN_DARK)
                minHeight = UiKit.dp(ctx, 40)
                contentDescription = n + if (on) " selected" else " not selected"
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (on) UiKit.GREEN else android.graphics.Color.WHITE)
                    setStroke(UiKit.dp(ctx, 1), UiKit.GREEN)
                    cornerRadius = UiKit.dp(ctx, 8).toFloat()
                }
                setOnClickListener { onToggle(d) }
            }
            row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(1, 4, 1, 4) })
        }
        return row
    }

    private fun status(): LinearLayout {
        val box = frame("status")
        val save = SectionSave(ctx)

        // Send mode
        box.addView(UiKit.sectionHeading(ctx, "Send mode", first = true))
        var auto = prefs.autoSendScreen
        save.track("send", auto.toString())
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

        // Quiet hours: one or more windows
        val qh = UiKit.sectionHeading(ctx, "Quiet hours")
        InfoMode.mark(qh, "quiet_windows")
        box.addView(qh)
        val qOn = UiKit.switch(ctx, "No replies during quiet hours", prefs.quietOn) { on -> prefs.quietOn = on; rerender() }
        InfoMode.mark(qOn, "quiet_windows")
        box.addView(qOn)
        box.addView(lbl(QuietWindows.summary(prefs.quietOn, prefs.quietWindows), false))
        prefs.quietWindows.forEachIndexed { i, w ->
            val wb = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 4)) }
            wb.addView(lbl("Window ${i + 1}: " + QuietWindows.label(w) + if (w.end < w.start) "  (runs past midnight)" else "", false))
            wb.addView(lbl("Start"))
            wb.addView(UiKit.dropdown(ctx, halfHourOptions(prefs, w.start), w.start.toString()) { v ->
                val ws = prefs.quietWindows
                if (i < ws.size) { prefs.quietWindows = QuietWindows.replace(ws, i, ws[i].copy(start = v.toInt())); rerender() }
            })
            wb.addView(lbl("End"))
            wb.addView(UiKit.dropdown(ctx, halfHourOptions(prefs, w.end % 1440), (w.end % 1440).toString()) { v ->
                val ws = prefs.quietWindows
                if (i < ws.size) { prefs.quietWindows = QuietWindows.replace(ws, i, ws[i].copy(end = v.toInt())); rerender() }
            })
            wb.addView(lbl("Days"))
            wb.addView(dayChips(w.days) { d ->
                val ws = prefs.quietWindows
                if (i < ws.size) { prefs.quietWindows = QuietWindows.replace(ws, i, ws[i].copy(days = QuietWindows.toggleDay(ws[i].days, d))); rerender() }
            })
            val rm = UiKit.button(ctx, "Remove window ${i + 1}", primary = false) {
                prefs.quietWindows = QuietWindows.remove(prefs.quietWindows, i); rerender()
            }
            InfoMode.mark(rm, "quiet_window_remove")
            wb.addView(rm)
            box.addView(wb)
        }
        val addW = UiKit.button(ctx, "＋ Add a quiet-hours window", primary = false) {
            val ws = prefs.quietWindows
            prefs.quietWindows = QuietWindows.add(ws, if (ws.isEmpty()) QuietWindows.Window(22 * 60, 7 * 60) else QuietWindows.Window(12 * 60, 14 * 60))
            rerender()
        }
        InfoMode.mark(addW, "quiet_window_add")
        box.addView(addW)
        box.addView(lbl("A window whose end is before its start runs past midnight. The days are the days it starts on."))

        // Working days only
        val wd = UiKit.switch(ctx, "Reply on working days only", prefs.workDaysOnly) { on -> prefs.workDaysOnly = on; rerender() }
        InfoMode.mark(wd, "work_days_only")
        box.addView(wd)
        if (prefs.workDaysOnly) box.addView(dayChips(prefs.workDays) { d -> prefs.workDays = QuietWindows.toggleDay(prefs.workDays, d); rerender() })

        // Random reply delay + daily cap (typed, saved with Save)
        val rh = UiKit.sectionHeading(ctx, "Reply delay")
        InfoMode.mark(rh, "reply_delay_random")
        box.addView(rh)
        val rnd = UiKit.switch(ctx, "Random reply delay (between the shortest and longest wait)", prefs.replyDelayRandom) { on ->
            prefs.replyDelayRandom = on
        }
        InfoMode.mark(rnd, "reply_delay_random")
        box.addView(rnd)
        val dmin = UiKit.input(ctx, "seconds", prefs.replyDelayMin.toString(), number = true)
        val dmax = UiKit.input(ctx, "seconds", prefs.replyDelayMax.toString(), number = true)
        save.watch("dmin", dmin, "qg_status_dmin").watch("dmax", dmax, "qg_status_dmax")
        box.addView(lbl("Shortest wait (seconds)")); box.addView(dmin)
        box.addView(lbl("Longest wait (seconds)")); box.addView(dmax)
        val ch = UiKit.sectionHeading(ctx, "Most replies per day (0 = no limit)")
        InfoMode.mark(ch, "max_per_day")
        box.addView(ch)
        val perDay = UiKit.input(ctx, "replies", prefs.maxPerDay.toString(), number = true)
        save.watch("perday", perDay, "qg_status_perday")
        box.addView(perDay)

        // Sleep schedule
        val sh = UiKit.sectionHeading(ctx, "Sleep schedule")
        InfoMode.mark(sh, "sleep_card_gear")
        box.addView(sh)
        box.addView(lbl(SleepSchedule.statusLine(prefs) ?: "Not sleeping now.", false))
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
        val btn = save.button {
            prefs.autoSendScreen = auto
            prefs.setReplyDelay(num(dmin, 10), num(dmax, 60))
            prefs.maxPerDay = num(perDay, 0)
            SleepSchedule.confirmLongWindow(ctx, prefs, start, end, overlay) {
                prefs.sleepStart = SleepSchedule.format(start)
                prefs.sleepEnd = SleepSchedule.format(end)
                prefs.sleepUserSet = true
                save.markSaved()
            }
            false
        }
        footer(box, "status", btn, save)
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
