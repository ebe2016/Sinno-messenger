/*
 * File: GroupCheck.kt
 * Purpose: Walks through people who have written in, and adds them to a WhatsApp group
 *          (or checks whether they are already in it).
 * What it does: ver012 flow for WhatsApp Business: open the 1-to-1 chat, tap the header
 *               name/number, scroll the contact info. If "Groups in common" lists a SINNOVATE
 *               group the person is already joined (marked and skipped). Otherwise tap
 *               "Add to groups", pick the default group by its exact row name (never My status;
 *               search if not visible), tap the tick and any Add/OK dialog. Records added /
 *               already in / invite sent / failed with the step that failed. Check-only mode
 *               stops after the joined detection. If adding is blocked (privacy, invite-only) and
 *               the setting is on, it sends the group invite link once (WhatsApp's own Send
 *               invite button when it is there, otherwise a typed message). Joined people are
 *               remembered per group and skipped next time; invite-sent people are retried on
 *               the next run but not invited again. Never runs while the screen is off.
 *               Delays between contacts so WhatsApp is less likely to restrict the account.
 *               A036: recognises WhatsApp's "Couldn't add … invite them privately" dialog,
 *               taps its Invite button and then Send (no saved link needed for that path).
 * Created: 2026-12-05 (ver009); contact-info flow rewritten in ver012
 */
package tz.sinnovate.messenger

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.util.Random
import java.util.concurrent.CountDownLatch

class GroupCheck(
    private val ctx: Context,
    private val prefs: Prefs,
    private val store: ChatStore,
    private val onProgress: (String) -> Unit,
    private val onDone: (String) -> Unit
) {
    data class Row(val name: String, val outcome: String, val detail: String)

    @Volatile var running = false
        private set
    @Volatile private var stop = false

    companion object {
        @Volatile var busy = false
            private set
        private val gate = Any()
        fun tryBegin(): Boolean = synchronized(gate) {
            if (busy) return false
            busy = true
            true
        }
        fun end() { synchronized(gate) { busy = false; active = null } }

        // A055: the run that is working now, so "⏹ Stop inviting" can cancel it
        @Volatile var active: GroupCheck? = null
        fun stopActive(): Boolean { val a = active; a?.requestStop(); return a != null }

        const val STOPPED = "stopped by user"

        // A055: shows the exact message with Send / Skip (set by the floating icon); returns a function that closes it
        @Volatile var previewAsker: ((String, String, (Boolean) -> Unit) -> (() -> Unit))? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val rnd = Random()

    private val addLabels = listOf("add to group", "ongeza kwenye kikundi")
    private val alreadyWords = listOf(
        "already in group", "already a member", "already a participant", "already added",
        "tayari yuko", "yupo kwenye kikundi"
    )
    private val inviteBtn = listOf(
        "send invite", "invite to group via link", "invite to group", "invite via link",
        "tuma mwaliko", "alika kwenye kikundi", "alika kupitia kiungo"
    )
    private val cantAdd = listOf(
        "can't add", "cannot add", "can't be added", "could not add", "unable to add",
        // A036: WhatsApp's "Couldn't add +255… to 1 group. You can invite them privately to join."
        "couldn't add", "couldn\u2019t add", "can\u2019t add", "invite them privately", "invite privately",
        "haikuweza kumwongeza", "imeshindwa kuongeza", "mwalike faraghani",
        "only invite", "invite only", "via link", "privacy",
        "haiwezi kuongeza", "hakuwezi", "alika tu", "kiungo tu",
        // A051: permission / admin denial
        "only admins", "not an admin", "admins can add", "admin approval", "permission", "not allowed",
        "ni wasimamizi tu", "si msimamizi", "ruhusa"
    )
    private val confirmAdd = listOf("add", "ongeza", "invite", "alika", "ok", "sawa")

    fun requestStop() { stop = true }

    fun start() {
        if (running) return
        if (!tryBegin()) return
        afterFreshReply = false
        running = true
        active = this
        stop = false
        Thread({
            try { run() }
            finally { running = false; end() }
        }, "group-check").start()
    }

    // ver016: check (or add) a single contact who is already in an open 1-to-1 chat.
    // checkOnly=true never adds; add is only used when the user taps "Add to <group>".
    fun startOne(
        name: String, number: String?, pkg: String?,
        checkOnly: Boolean,
        alreadyOpen: Boolean = true,
        afterReply: Boolean = false,
        forceAdd: Boolean = false,
        onResult: (Row) -> Unit
    ) {
        if (running || !tryBegin()) {
            onResult(Row(name, "failed", "failed: a group check is already running"))
            return
        }
        running = true
        active = this
        stop = false
        afterFreshReply = afterReply
        Thread({
            val ticked = GroupList.selected(prefs.inviteGroups)
            val a11y = a11y()
            val row = try {
                when {
                    ticked.isEmpty() -> Row(name, "failed", "failed: tick at least one group in the Group check gear first")
                    a11y == null -> Row(name, "failed", "failed: turn on SINNO accessibility first")
                    !screenOn() -> Row(name, "failed", "failed: the screen is off")
                    !afterFreshReply && SleepSchedule.skipNote(prefs) != null ->
                        Row(name, "stopped", SleepSchedule.skipNote(prefs) ?: "sleep")
                    else -> {
                        val p = ChatStore.Chat(
                            key = store.keyForName(name, pkg ?: ""),
                            name = name, pkg = pkg ?: "", number = number,
                            group = false, firstSeen = 0L, lastInAt = 0L,
                            answeredEver = true, reason = "", imported = false, pending = emptyList()
                        )
                        processGroups(p, a11y, checkOnly, alreadyOpen, forceAdd)
                    }
                }
            } catch (e: Exception) {
                Row(name, "failed", "failed: ${e.message ?: "error"}")
            } finally {
                running = false
                end()
            }
            main.post { onResult(if (stop) Row(name, "stopped", STOPPED) else row) }
        }, "post-reply-group").start()
    }

    private fun a11y(): WaAccessibilityService? = WaAccessibilityService.instance

    // A041: true while checking right after a reply that was actually sent; sleep / quiet hours
    // then do not stop it (they only delay checks queued long ago)
    @Volatile private var afterFreshReply = false
    private fun quietStop(): String? {
        if (afterFreshReply) return null
        SleepSchedule.skipNote(prefs)?.let { return it }
        if (SleepSchedule.inQuietHours(prefs)) return "quiet hours"
        return null
    }

    private fun screenOn(): Boolean {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isInteractive
    }

    private fun sleep(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) {
            try { Thread.sleep(200) } catch (_: InterruptedException) { return }
        }
    }

    private fun waitFor(ms: Long, pred: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) {
            if (pred()) return true
            sleep(200)
        }
        return pred()
    }

    private fun delayBetween() {
        var a = prefs.groupDelayMin
        var b = prefs.groupDelayMax
        if (a > b) { val t = a; a = b; b = t }
        val sec = if (a == b) a else a + rnd.nextInt(b - a + 1)
        sleep(sec * 1000L)
    }

    private fun run() {
        val ticked = GroupList.selected(prefs.inviteGroups)
        val group = ticked.firstOrNull()?.name?.trim() ?: ""
        if (group.isEmpty()) {
            finish("Tick at least one group in the Group check gear first.")
            return
        }
        val a11y = a11y()
        if (a11y == null) {
            finish("Turn on SINNO accessibility first.")
            return
        }
        if (!screenOn()) {
            finish("The screen is off – turn it on and try again.")
            return
        }
        SleepSchedule.skipNote(prefs)?.let { finish(it); return }

        val people = store.allPeople()
        // A053: a customer is done only when they are in EVERY ticked group
        val inAll = { n: String?, nm: String -> store.isJoinedAny(n, nm) || ticked.any { g -> store.isJoined(g.name, n, nm) } }
        val skipped = people.filter { inAll(it.number, it.name) }
        val todo = people.filter { !inAll(it.number, it.name) }
        val rows = mutableListOf<Row>()
        var i = 0
        progress("Skipping ${skipped.size} already joined. Starting ${todo.size} contact(s)…")

        for (p in todo) {
            if (stop) { rows.add(Row(p.name, "stopped", "stopped by you")); break }
            if (!screenOn()) { rows.add(Row(p.name, "failed", "screen is off")); break }
            val sleepStop = SleepSchedule.skipNote(prefs)
            if (sleepStop != null) { rows.add(Row(p.name, "stopped", sleepStop)); break }
            i++
            progress("$i/${todo.size} – ${p.name} – working…  (Skipping ${skipped.size} already joined)")
            val row = try { processGroups(p, a11y) } catch (e: Exception) {
                Row(p.name, "failed", e.message ?: "error")
            }
            rows.add(row)
            if (row.outcome == "stopped") break
            val extra = (if (row.detail.isNotBlank()) " (${row.detail})" else "") +
                "  (Skipping ${skipped.size} already joined)"
            progress("$i/${todo.size} – ${p.name} – ${row.outcome}$extra")
            if (stop || !screenOn()) break
            if (i < todo.size) delayBetween()
        }

        val report = buildReport(GroupList.names(ticked), skipped.size, rows, stop)
        store.saveGroupReport(report)
        store.log("-", "INFO", "Group check: ${GroupList.names(ticked)} – " +
            "added ${rows.count { it.outcome == "added" }}, " +
            "already ${rows.count { it.outcome == "already in group" }}, " +
            "invited ${rows.count { it.outcome == "invite sent" }}, " +
            "failed ${rows.count { it.outcome == "failed" }}")
        finish(report)
    }

    private fun fail(p: ChatStore.Chat, step: String, why: String = "timed out") =
        Row(p.name, "failed", "failed: $step – $why")

    // A053: the customer against every ticked group. "Send invitation only" sends ONE message with the links
    // of every ticked group they were not invited to yet. "Check and invite automatically" tries each ticked
    // group in turn; the groups that could not be added are invited together in one message at the end.
    // The "invited once" record is per group.
    private fun processGroups(
        p: ChatStore.Chat, a11y: WaAccessibilityService,
        checkOnly: Boolean = prefs.groupCheckOnly,
        alreadyOpen: Boolean = false,
        forceAdd: Boolean = false
    ): Row {
        val ticked = GroupList.selected(prefs.inviteGroups)
        if (ticked.isEmpty()) return Row(p.name, "failed", "failed: tick at least one group in the Group check gear first")
        val number = p.number ?: WaOpen.numberFromName(p.name)
        if (number == null) return fail(p, "open chat", "no phone number")
        // Invitation only (B). A055: it never adds, but it READS "Groups in common" first and invites only to the
        // ticked groups the customer is certainly not in.
        if (!forceAdd) personBlock(number, p.name)?.let { return it }      // A057: one group per person
        if (prefs.inviteIfNotJoined == GroupInvitePolicy.LINK && !forceAdd) {
            val todo = GroupList.pending(ticked, { store.isInvited(it, number, p.name) }, { store.isJoined(it, number, p.name) })
            if (todo.isEmpty()) {
                val inAll = ticked.all { store.isJoined(it.name, number, p.name) }
                return if (inAll) Row(p.name, "already in group", InviteGuard.joinedLine(ticked))
                else Row(p.name, "invite sent", "invite already sent to ${GroupList.names(ticked)} in an earlier run")
            }
            return inviteGuarded(p, number, todo, a11y, "invitation only", alreadyOpen)
        }
        if (ticked.size == 1) return processOne(p, ticked[0].name, a11y, checkOnly, alreadyOpen, forceAdd)

        val deferred = mutableListOf<String>()
        deferInvite = deferred
        val rows = mutableListOf<Pair<String, Row>>()
        try {
            for ((i, g) in ticked.withIndex()) {
                if (stop) { rows.add(g.name to Row(p.name, "stopped", "stopped by you")); break }
                val r = processOne(p, g.name, a11y, checkOnly, alreadyOpen || i > 0, forceAdd, multi = true)
                rows.add(g.name to r)
                if (r.outcome == "stopped") break
                // A057: one group per person: once they are in (or added to / invited to) one group, no other group
                if (deferred.isNotEmpty() || r.outcome in listOf("already in group", "added", "invite sent", "invite pending") ||
                    store.isJoinedAny(number, p.name) || store.invitedGroupName(number, p.name) != null) break
                if (i < ticked.size - 1) sleep(1500)
            }
        } finally { deferInvite = null }
        if (deferred.isNotEmpty() && rows.none { it.second.outcome == "stopped" }) {
            val groups = ticked.filter { it.name in deferred && !store.isInvited(it.name, number, p.name) }
            val r = if (groups.isEmpty()) Row(p.name, "invite sent", "invite already sent in an earlier run")
            else sendInviteMessage(p, number, groups, a11y, "could not add to ${groups.joinToString(", ") { it.name }}", confirmed = true)
            rows.removeAll { it.second.outcome == "invite pending" }
            rows.add(deferred.joinToString(", ") to r)
        }
        val outcome = GroupList.combineOutcome(rows.map { it.second.outcome })
        val detail = rows.joinToString("; ") { (g, r) -> "$g: " + r.outcome + if (r.detail.isBlank()) "" else " (${r.detail})" }
        return Row(p.name, outcome, detail)
    }

    // A055: open the customer's contact info and read "Groups in common" (also the "See all" list). Marks the groups
    // they are in as joined. Returns JOINED / NOT_JOINED / UNKNOWN for each group; leaves the screen on the chat.
    private fun checkMembership(
        p: ChatStore.Chat, number: String, groups: List<GroupList.Group>,
        a11y: WaAccessibilityService, alreadyOpen: Boolean
    ): Map<String, InviteGuard.M> {
        val unknown = groups.associate { it.name to InviteGuard.M.UNKNOWN }
        val onThis = { a11y.readOpenChat()?.name.equals(p.name, ignoreCase = true) }
        if (!(alreadyOpen && onThis())) {
            main.post { WaOpen.open(ctx, number, p.pkg, null) }
            if (!waitFor(12_000) { a11y.readOpenChat() != null }) return unknown
            sleep(800)
        }
        if (!a11y.clickChatHeader()) return unknown
        val infoMarkers = listOf("notifications", "media visibility", "media, links", "chat lock", "security",
            "encryption", "groups in common", "add to groups", "arifa", "message")
        val onInfo = waitFor(8_000) {
            val w = a11y.screenWords()
            a11y.readOpenChat() == null && infoMarkers.any { w.contains(it) }
        }
        if (!onInfo) { backToChat(a11y); return unknown }
        sleep(500)
        val scan = expandSeeAll(a11y, scanContactInfo(a11y))
        val names = prefs.inviteGroups.map { it.name }.ifEmpty { groups.map { it.name } }
        val res = groups.associate { it.name to InviteGuard.membership(scan, it.name, legacyAny = groups.size == 1, others = names) }
        val anyFound = GroupFlow.anySinnovateGroup(scan, names)
        if (anyFound != null) store.markJoined(anyFound, number, p.name, "already")
        groups.forEach { if (res[it.name] == InviteGuard.M.JOINED && anyFound == null) store.markJoined(it.name, number, p.name, "already") }
        backToChat(a11y)
        return res
    }

    // A055: a long "Groups in common" list ends in "See all": open it, read every row, come back
    private fun expandSeeAll(a11y: WaAccessibilityService, scan: GroupFlow.Scan): GroupFlow.Scan {
        if (!scan.sawSeeAll || scan.expanded) return scan
        if (!a11y.clickExactText(GroupFlow.seeAllLabels)) return scan
        sleep(900)
        val seen = LinkedHashSet<String>()
        var still = 0
        for (i in 0..12) {
            if (stop) break
            val before = seen.size
            seen.addAll(a11y.visibleTexts())
            if (!a11y.scrollForward()) break
            sleep(450)
            if (seen.size == before) { still++; if (still >= 2) break } else still = 0
        }
        seen.addAll(a11y.visibleTexts())
        a11y.goBack()
        sleep(600)
        val extra = seen.map { it.trim() }.filter { it.isNotEmpty() }
        val joined = scan.joined || extra.any { GroupFlow.norm(it).contains(GroupFlow.KEYWORD) }
        return scan.copy(joined = joined, commonGroups = scan.commonGroups + extra, expanded = seen.isNotEmpty())
    }

    // A055: invite only to the groups the customer is certainly NOT in. Reads the membership first.
    private fun inviteGuarded(
        p: ChatStore.Chat, number: String, todo: List<GroupList.Group>,
        a11y: WaAccessibilityService, why: String, alreadyOpen: Boolean
    ): Row {
        contactBlock(p, number)?.let { return it }          // saved contacts are never invited (setting, on by default)
        personBlock(number, p.name)?.let { return it }       // A057: one group per person
        val status = checkMembership(p, number, todo, a11y, alreadyOpen)
        if (stop) return Row(p.name, "stopped", STOPPED)
        val plan = InviteGuard.plan(todo, { status[it] ?: InviteGuard.M.UNKNOWN }, { store.isInvited(it, number, p.name) })
        // A057: one group per person: someone in ANY SINNOVATE group (read just now) is never invited to another
        if (plan.joined.isNotEmpty()) return Row(p.name, "already in group", InviteGuard.joinedLine(plan.joined))
        if (plan.invite.isEmpty()) {
            val (outcome, detail) = InviteGuard.nothingToSend(plan)
            return Row(p.name, outcome, detail)
        }
        val open = a11y.readOpenChat()
        val row = sendInviteMessage(p, number, plan.invite, a11y, why,
            alreadyThere = open != null && open.name.equals(p.name, true), confirmed = true)
        return if (row.outcome == "invite sent" && plan.joined.isNotEmpty())
            row.copy(detail = row.detail + "; " + InviteGuard.joinedLine(plan.joined))
        else row
    }

    // A057: one group per person. Row when this customer is already in ANY SINNOVATE group, or was invited to ANY group.
    // The manual forced second tap is the only bypass (callers skip this when force = true).
    private fun personBlock(number: String?, name: String): Row? {
        store.joinedGroupName(number, name)?.let { return Row(name, "already in group", InviteGuard.onePersonLine(it)) }
        store.invitedGroupName(number, name)?.let { return Row(name, "already invited", InviteGuard.invitedLine(it)) }
        return null
    }

    // A055: "Invite only numbers not saved as contacts" (on by default). Row when this customer must NOT be invited.
    private fun contactBlock(p: ChatStore.Chat, number: String?): Row? {
        if (!prefs.inviteOnlyUnsaved) return null
        val s = SavedContact.check(ctx, p.name, number)
        return when (s) {
            SavedContact.S.UNSAVED -> null
            SavedContact.S.SAVED -> Row(p.name, SavedContact.OUTCOME, SavedContact.LINE)
            SavedContact.S.UNKNOWN -> Row(p.name, "skipped", "${SavedContact.UNSURE} – no invite sent")
        }
    }

    // A055: manual tap (✉ Send invite now): the preview is always shown
    @Volatile private var alwaysAsk = false

    // A055: set when the contact info showed the customer is certainly NOT in the group being handled
    @Volatile private var memberOk = false

    // A053: groups whose invitation is held back to go out as ONE message (several ticked groups)
    @Volatile private var deferInvite: MutableList<String>? = null

    private fun processOne(
        p: ChatStore.Chat, group: String, a11y: WaAccessibilityService,
        checkOnly: Boolean = prefs.groupCheckOnly,
        alreadyOpen: Boolean = false,
        forceAdd: Boolean = false,
        multi: Boolean = false
    ): Row {
        val number = p.number ?: WaOpen.numberFromName(p.name)
        if (number == null) return fail(p, "open chat", "no phone number")

        // Step 0: open the 1-to-1 chat (no pre-typed text) unless it is already on screen
        val onThis = { a11y.readOpenChat()?.name.equals(p.name, ignoreCase = true) }
        if (!(alreadyOpen && onThis())) {
            main.post { WaOpen.open(ctx, number, p.pkg, null) }
            if (!waitFor(12_000) { a11y.readOpenChat() != null }) return fail(p, "open chat")
            sleep(800)
        }

        // (A055: invitation only is handled in processGroups: it reads the membership first)
        memberOk = false

        // Step 1: tap the header name/number next to the avatar
        if (!a11y.clickChatHeader()) return fail(p, "tap chat header", "header not found")
        val infoMarkers = listOf("notifications", "media visibility", "media, links", "chat lock", "security",
            "encryption", "groups in common", "add to groups", "arifa", "message")
        val onInfo = waitFor(8_000) {
            val w = a11y.screenWords()
            a11y.readOpenChat() == null && infoMarkers.any { w.contains(it) }
        }
        if (!onInfo) { backToChat(a11y); return fail(p, "open contact info") }
        sleep(500)

        // Step 2: scroll down the contact info until the groups section / Add to groups / end
        val scan = expandSeeAll(a11y, scanContactInfo(a11y))
        val configured = prefs.inviteGroups.map { it.name }
        val mem = InviteGuard.membership(scan, group, legacyAny = !multi, others = configured)
        memberOk = mem == InviteGuard.M.NOT_JOINED
        // A057: one group per person: in ANY SINNOVATE group = joined for all, never added or invited elsewhere
        val anyGroup = GroupFlow.anySinnovateGroup(scan, configured)
        if (mem == InviteGuard.M.JOINED) {
            val found = anyGroup ?: scan.joinedGroup?.let { GroupFlow.canonicalGroup(it) } ?: group
            store.markJoined(found, number, p.name, "already")
            backToChat(a11y)
            return Row(p.name, "already in group", InviteGuard.onePersonLine(found))
        }
        if (checkOnly) {
            // A041: chats with no shared group (often new numbers from an ad) may show neither a
            // "Groups in common" heading nor "No groups in common"; reaching Add to group /
            // Block / Report without a SINNOVATE group still means "not joined".
            // A048: when membership can't be confirmed, say so plainly and treat the customer as
            // "not known to be a member": still send at most ONE invite (never repeats: markInvited).
            val confirmed = mem == InviteGuard.M.NOT_JOINED
            // A055: never invite when membership can't be confirmed
            if (!confirmed) {
                backToChat(a11y); return Row(p.name, "skipped", "${InviteGuard.SKIP_WHY} (Groups in common not found)")
            }
            // A040: "Send the invite link (don't add)" — still invite from the open chat, once.
            if (prefs.groupInviteOnFail) {
                quietStop()?.let { backToChat(a11y); return Row(p.name, "stopped", it) }
                return inviteByLinkInChat(p, number, group, a11y, "not in group")
            }
            backToChat(a11y)
            return Row(p.name, "not in group", "check only – nothing tapped")
        }
        if (!afterFreshReply) SleepSchedule.skipNote(prefs)?.let { backToChat(a11y); return Row(p.name, "stopped", it) }
        if (!scan.sawAdd) {
            // maybe the row is just below the last scroll position
            val ok = scrollUntil(a11y, 6) { a11y.hasExactText(GroupFlow.addToGroupsLabels) }
            if (!ok) { backToChat(a11y); return addFailed(p, number, group, a11y, "find Add to groups", "row not found at the end of the list") }
        }

        // Step 3: tap Add to groups
        if (!a11y.clickExactText(GroupFlow.addToGroupsLabels)) {
            backToChat(a11y); return addFailed(p, number, group, a11y, "tap Add to groups")
        }
        val onPicker = waitFor(8_000) { GroupFlow.selectedOf(a11y.visibleTexts()) != null }
        if (!onPicker) { backToChat(a11y); return addFailed(p, number, group, a11y, "open Add to groups list") }
        sleep(600)

        // Step 4: pick the default group (exact row text; search if not visible; never My status)
        if (GroupFlow.isStatusRow(group)) { backToChat(a11y); return addFailed(p, number, group, a11y, "select group", "status row is never allowed") }
        var visible = a11y.hasRowExact(group)
        if (!visible) {
            if (a11y.clickSearchIcon()) {
                sleep(700)
                if (a11y.setSearchText(group)) {
                    visible = waitFor(4_000) { a11y.hasRowExact(group) }
                }
            }
        }
        if (!visible) visible = scrollUntil(a11y, 12) { a11y.hasRowExact(group) }
        if (!visible) { backToChat(a11y); return addFailed(p, number, group, a11y, "find group \"$group\"", "not in the list") }

        // A051: grayed-out / not selectable group: don't keep trying, invite by message instead
        if (a11y.rowDisabledExact(group)) {
            backToChat(a11y)
            return addFailed(p, number, group, a11y, "select group \"$group\"", "the group is grayed out")
        }
        var selected = false
        repeat(2) { attempt ->
            if (selected || stop) return@repeat
            if (!a11y.clickRowExact(group)) return@repeat
            selected = waitFor(3_000) { GroupFlow.selectedOf(a11y.visibleTexts()) == 1 }
        }
        if (!selected) { backToChat(a11y); return addFailed(p, number, group, a11y, "select group \"$group\"") }
        SleepSchedule.skipNote(prefs)?.let { backToChat(a11y); return Row(p.name, "stopped", it) }

        // Step 5: tick button, then any Add / OK dialog
        sleep(400)
        if (!a11y.clickConfirmFab()) { backToChat(a11y); return addFailed(p, number, group, a11y, "tap confirm tick") }
        sleep(1000)
        a11y.clickExactText(listOf("add", "ongeza", "ok", "sawa", "confirm"))

        // Step 6: wait for the result
        var blocked = false
        fun blockedNow(): Boolean {
            val w = a11y.screenWords().replace('\u2019', '\'')
            return cantAdd.any { w.contains(it.replace('\u2019', '\'')) } || inviteBtn.any { w.contains(it) } ||
                InviteDialog.matches(w)
        }
        val closed = waitFor(9_000) {
            if (blockedNow()) { blocked = true; true }
            else GroupFlow.selectedOf(a11y.visibleTexts()) == null
        }
        // A036: the "Couldn't add … invite them privately" dialog can appear just after the
        // group list closes – watch a little longer before calling it added
        if (closed && !blocked) blocked = waitFor(2_500) { blockedNow() }
        if (blocked) return maybeInvite(p, number, group, a11y, "privacy or invite-only")
        if (!closed) {
            return maybeInvite(p, number, group, a11y, "failed: confirm add – screen did not close")
        }
        val words = a11y.screenWords()
        if (alreadyWords.any { words.contains(it) }) {
            store.markJoined(group, number, p.name, "already")
            backToChat(a11y)
            return Row(p.name, "already in group", "")
        }
        store.markJoined(group, number, p.name, "added")
        backToChat(a11y)
        return Row(p.name, "added", "")
    }

    // Scroll the contact info collecting every visible line, until the answer is known or the end
    private fun scanContactInfo(a11y: WaAccessibilityService): GroupFlow.Scan {
        val seen = LinkedHashSet<String>()
        var res = GroupFlow.analyze(emptyList())
        var still = 0
        for (i in 0..16) {
            if (stop) break
            val before = seen.size
            seen.addAll(a11y.visibleTexts())
            res = GroupFlow.analyze(seen.toList())
            if (res.done) break
            val moved = a11y.scrollForward()
            sleep(500)
            if (!moved) {
                seen.addAll(a11y.visibleTexts())
                res = GroupFlow.analyze(seen.toList())
                break
            }
            if (seen.size == before) { still++; if (still >= 2) break } else still = 0
        }
        return res
    }

    // Scroll forward until pred is true; stops at the end of the list (no movement) or maxSteps
    private fun scrollUntil(a11y: WaAccessibilityService, maxSteps: Int, pred: () -> Boolean): Boolean {
        if (pred()) return true
        var still = 0
        repeat(maxSteps) {
            if (stop) return pred()
            val before = a11y.visibleTexts()
            val moved = a11y.scrollForward()
            sleep(500)
            if (pred()) return true
            if (!moved || a11y.visibleTexts() == before) { still++; if (still >= 2) return pred() } else still = 0
        }
        return pred()
    }

    private fun alreadyOnScreen(a11y: WaAccessibilityService): Boolean {
        val w = a11y.screenWords()
        return alreadyWords.any { w.contains(it) }
    }

    // A040: send the invite template in the 1-to-1 chat (no Add to groups). Once per customer.
    // A040: send the invite template in the 1-to-1 chat (no Add to groups). Once per customer.
    // A051: same send path as the rest (closes picker/dialog, returns to THIS customer's chat, verifies the name).
    private fun inviteByLinkInChat(
        p: ChatStore.Chat, number: String, group: String,
        a11y: WaAccessibilityService, why: String
    ): Row {
        if (!memberOk) { backToChat(a11y); return Row(p.name, "skipped", "${InviteGuard.SKIP_WHY} – no invite sent") }
        contactBlock(p, number)?.let { backToChat(a11y); return it }
        personBlock(number, p.name)?.let { backToChat(a11y); return it }        // A057: one group per person
        deferInvite?.let { it.add(group); backToChat(a11y); return Row(p.name, "invite pending", why) }
        return sendInviteMessage(p, number, groupsNamed(group), a11y, why, confirmed = memberOk)
    }

    // A053: the saved group(s) with this name (name + invite link)
    private fun groupsNamed(name: String): List<GroupList.Group> =
        prefs.inviteGroups.filter { it.name.equals(name, ignoreCase = true) }
            .ifEmpty { listOf(GroupList.Group("tmp", name, prefs.groupInviteLink, true)) }

    // A050: WhatsApp's "Couldn't add … You can invite them privately to join" dialog is on screen
    private fun dialogOnScreen(a11y: WaAccessibilityService): Boolean =
        InviteDialog.matches(a11y.screenWords())

    // A050: send OUR configured invite text (with the group link) into the customer's chat, once.
    // alreadyThere = the customer's chat is already open (manual button); otherwise the chat is reopened
    // by phone number. Records the invite so it never repeats.
    private fun sendInviteMessage(
        p: ChatStore.Chat, number: String?, groups: List<GroupList.Group>,
        a11y: WaAccessibilityService, why: String, alreadyThere: Boolean = false,
        confirmed: Boolean, forceContact: Boolean = false
    ): Row {
        // A055: the one door every invite message goes through: no confirmed membership, no invite
        if (!confirmed) { backToChat(a11y); return Row(p.name, "skipped", "${InviteGuard.SKIP_WHY} – no invite sent") }
        if (stop) return Row(p.name, "stopped", STOPPED)
        if (!forceContact) contactBlock(p, number)?.let { backToChat(a11y); return it }
        // A056/A057: last look right before typing: never invite someone recorded as being in, or invited to, ANY SINNOVATE group
        if (!forceContact) personBlock(number, p.name)?.let { backToChat(a11y); return it }
        // A057: one group per person: an automatic invitation carries the link of ONE group only (the first ticked one
        // with a link). The manual forced second tap keeps all the links.
        val withLinks = GroupList.withLink(groups).let { if (forceContact) it else it.take(1) }
        if (withLinks.isEmpty()) {
            backToChat(a11y)
            return Row(p.name, "no invite link", "$why – no invite link set: open Group check and paste it")
        }
        if (!alreadyThere) {
            if (number == null) { backToChat(a11y); return Row(p.name, "failed", "$why – no phone number to open the chat") }
            // A051: leave the picker / dialog / contact info first (back), then open the customer's chat.
            // The chat must be THIS customer: check the name on screen before typing the invite.
            backToChat(a11y)
            val thisChat = {
                a11y.readOpenChat()?.let { o ->
                    val digits = o.name.filter { c -> c.isDigit() }
                    o.name.equals(p.name, true) || (digits.length >= 9 && number.filter { c -> c.isDigit() }.endsWith(digits.takeLast(9)))
                } == true
            }
            var opened = thisChat()
            for (attempt in 0 until 2) {
                if (opened) break
                sleep(600)
                main.post { WaOpen.open(ctx, number, p.pkg, null) }
                opened = waitFor(10_000) { thisChat() }
            }
            if (!opened) {
                return Row(p.name, "failed", "$why – could not get back to the customer's chat to send the invite")
            }
            sleep(500)
        }
        if (stop) return Row(p.name, "stopped", STOPPED)      // nothing is typed yet: nothing is left half-written
        // A053: the link of every group in this invitation (one group = just the link)
        val msg = InvitePreview.build(prefs.groupInviteTemplate, p.name, withLinks)
        // A055: preview first: always for a manual tap, and for automatic invites when "Ask me before each automatic invite" is on
        if (alwaysAsk || prefs.askBeforeInvite) {
            val asker = previewAsker ?: return Row(p.name, "skipped", "no invite preview available – not sent")
            val latch = CountDownLatch(1)
            var choice = false
            var close: (() -> Unit)? = null
            main.post { close = asker(number ?: p.name, msg) { c -> choice = c; latch.countDown() } }
            var waited = 0L
            while (!latch.await(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                waited += 300
                if (stop) { main.post { close?.invoke() }; return Row(p.name, "stopped", STOPPED) }
                if (waited > 10 * 60_000L) { main.post { close?.invoke() }; return Row(p.name, "skipped", "no answer to the invite preview – not sent") }
            }
            if (stop) return Row(p.name, "stopped", STOPPED)
            if (!choice) { backToChat(a11y); return Row(p.name, "skipped", "you chose Skip in the invite preview – not sent") }
        }
        val previewMs = prefs.linkPreviewSec * 1000L
        var sent = false
        var err = "no response"
        val done = CountDownLatch(1)
        main.post {
            a11y.fillAndSend(msg, true, sendDelayMs = 450L + previewMs, cancelled = { stop }) { r ->
                sent = r == "Sent"
                err = r
                done.countDown()
            }
        }
        try { done.await(15 + prefs.linkPreviewSec.toLong(), java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { }
        if (err == GroupCheck.STOPPED || stop) return Row(p.name, "stopped", STOPPED)
        if (sent) {
            withLinks.forEach { store.markInvited(it.name, number, p.name) }
            return Row(p.name, "invite sent", "via chat message to ${withLinks.joinToString(", ") { it.name }} ($why)")
        }
        return Row(p.name, "failed", "$why – invite not sent ($err)")
    }

    // WhatsApp's own "Invite" button on the dialog, then its Send. True when the invite went out.
    private fun inviteViaWhatsAppDialog(a11y: WaAccessibilityService): Boolean {
        if (!a11y.clickExactText(listOf("invite", "alika", "mwalike"))) return false
        sleep(1500)
        val sentInvite = a11y.clickExactText(listOf("send invite", "tuma mwaliko", "send", "tuma")) ||
            a11y.clickPhrase(listOf("send invite", "tuma mwaliko", "send", "tuma"))
        sleep(1200)
        return sentInvite
    }

    private fun maybeInvite(
        p: ChatStore.Chat, number: String, group: String,
        a11y: WaAccessibilityService, why: String
    ): Row {
        if (!prefs.groupInviteOnFail) {
            backToChat(a11y)
            return Row(p.name, "failed", why)
        }
        if (store.isInvited(group, number, p.name)) {
            backToChat(a11y)
            return Row(p.name, "invite sent", "invite already sent in an earlier run")
        }
        return inviteAfterAddFailed(p, number, groupsNamed(group), a11y, why)
    }

    // A050: the add failed. Default = our own message with the group link (the user's text, recorded once).
    // WhatsApp's own Invite button is used only when the setting asks for it, or when no link is set.
    // If WhatsApp's route does not complete, our message is still tried (it used to stop with "failed").
    private fun inviteAfterAddFailed(
        p: ChatStore.Chat, number: String?, groups: List<GroupList.Group>,
        a11y: WaAccessibilityService, why: String
    ): Row {
        // A055: no invite of any kind (our message or WhatsApp's own button) unless the customer is certainly not in the group
        if (!memberOk) { backToChat(a11y); return Row(p.name, "skipped", "${InviteGuard.SKIP_WHY} – no invite sent") }
        contactBlock(p, number)?.let { backToChat(a11y); return it }
        personBlock(number, p.name)?.let { backToChat(a11y); return it }        // A057: one group per person
        val hasLink = GroupList.withLink(groups).isNotEmpty()
        val dialog = dialogOnScreen(a11y)
        if (dialog && (prefs.inviteViaWhatsAppButton || !hasLink)) {
            if (inviteViaWhatsAppDialog(a11y)) {
                groups.forEach { store.markInvited(it.name, number, p.name) }
                backToChat(a11y)
                return Row(p.name, "invite sent", "via WhatsApp Invite (private invite) ($why)")
            }
            if (!hasLink) {
                backToChat(a11y)
                return Row(p.name, "no invite link", "$why – no invite link set: open Group check and paste it")
            }
        }
        if (dialog) {
            // dismiss the dialog (Cancel / Ghairi) so the screen can be left; the invite goes by chat message
            a11y.clickExactText(listOf("cancel", "ghairi"))
            sleep(500)
        }
        if (!dialog && (prefs.inviteViaWhatsAppButton || !hasLink) && a11y.clickPhrase(inviteBtn)) {
            sleep(1500)
            a11y.clickPhrase(listOf("send", "tuma", "invite", "alika"))
            sleep(800)
            groups.forEach { store.markInvited(it.name, number, p.name) }
            backToChat(a11y)
            return Row(p.name, "invite sent", "via WhatsApp invite button ($why)")
        }
        // A053: with several groups ticked, the groups that could not be added are invited in ONE message at the end
        deferInvite?.let { d -> groups.forEach { d.add(it.name) }; backToChat(a11y); return Row(p.name, "invite pending", why) }
        return sendInviteMessage(p, number, groups, a11y, why, confirmed = memberOk)
    }

    // A050: the dialog appeared outside a Group check run (for example you tapped Add to groups yourself).
    // A055: the dialog is dismissed, then the membership is read; only groups the customer is NOT in are invited.
    fun startInviteAfterDialog(name: String, number: String?, pkg: String?, onResult: (Row) -> Unit) {
        if (running || !tryBegin()) { onResult(Row(name, "failed", "failed: a group check is already running")); return }
        running = true; active = this; stop = false; afterFreshReply = true
        Thread({
            val row = try {
                val ticked = GroupList.selected(prefs.inviteGroups)
                val todo = personBlock(number, name)?.let { emptyList() }
                    ?: GroupList.pending(ticked, { store.isInvited(it, number, name) }, { store.isJoined(it, number, name) })
                val a11y = a11y()
                when {
                    ticked.isEmpty() -> Row(name, "failed", "failed: tick at least one group in the Group check gear first")
                    a11y == null -> Row(name, "failed", "failed: turn on SINNO accessibility first")
                    !screenOn() -> Row(name, "failed", "failed: the screen is off")
                    number == null -> Row(name, "failed", "failed: no phone number to open the chat")
                    todo.isEmpty() -> personBlock(number, name) ?: Row(name, "invite sent", "invite already sent earlier")
                    else -> {
                        val p = ChatStore.Chat(store.keyForName(name, pkg ?: ""), name, pkg ?: "", number,
                            false, 0L, 0L, true, "", false, emptyList())
                        if (dialogOnScreen(a11y)) { a11y.clickExactText(listOf("cancel", "ghairi")); sleep(500) }
                        backToChat(a11y)
                        inviteGuarded(p, number, todo, a11y, "WhatsApp could not add them", alreadyOpen = true)
                    }
                }
            } catch (e: Exception) {
                Row(name, "failed", "failed: ${e.message ?: "error"}")
            } finally { running = false; end() }
            main.post { onResult(if (stop) Row(name, "stopped", STOPPED) else row) }
        }, "invite-after-dialog").start()
    }

    // A050: "Send group invite now" for the chat that is open. force = send again even if already invited.
    // A055: force = the second tap ("send anyway"): no membership check and no invited-once record.
    fun sendInviteNow(name: String, number: String?, pkg: String?, force: Boolean, onResult: (Row) -> Unit) {
        if (running || !tryBegin()) { onResult(Row(name, "failed", "failed: a group check is already running")); return }
        running = true; active = this; stop = false; afterFreshReply = true
        alwaysAsk = true
        Thread({
            val row = try {
                val ticked = GroupList.selected(prefs.inviteGroups)
                val a11y = a11y()
                val p = ChatStore.Chat(store.keyForName(name, pkg ?: ""), name, pkg ?: "", number,
                    false, 0L, 0L, true, "", false, emptyList())
                when {
                    GroupList.withLink(ticked).isEmpty() -> Row(name, "no invite link", "no invite link set: open Group check and paste it")
                    a11y == null -> Row(name, "failed", "failed: turn on SINNO accessibility first")
                    !screenOn() -> Row(name, "failed", "failed: the screen is off")
                    force -> {
                        val open = a11y.readOpenChat()
                        sendInviteMessage(p, number, ticked, a11y, "you tapped Send invite now again", forceContact = true,
                            alreadyThere = open != null && open.name.equals(name, true), confirmed = true)
                    }
                    number == null -> Row(name, "failed", "failed: no phone number to read the groups")
                    else -> {
                        val todo = personBlock(number, name)?.let { emptyList() }
                            ?: GroupList.pending(ticked, { store.isInvited(it, number, name) }, { store.isJoined(it, number, name) })
                        if (todo.isEmpty()) {
                            personBlock(number, name) ?: Row(name, "already invited", "")
                        } else inviteGuarded(p, number, todo, a11y, "you tapped Send invite now",
                            alreadyOpen = a11y.readOpenChat()?.name.equals(name, true))
                    }
                }
            } catch (e: Exception) {
                Row(name, "failed", "failed: ${e.message ?: "error"}")
            } finally { running = false; end() }
            main.post { onResult(if (stop) Row(name, "stopped", STOPPED) else row) }
        }, "invite-now").start()
    }

    // A051: the add flow could not finish (for example "select group … timed out"). Instead of stopping with
    // "failed", send the invite link, like the A050 "Couldn't add" dialog path, when the setting allows it.
    private fun addFailed(
        p: ChatStore.Chat, number: String?, group: String, a11y: WaAccessibilityService,
        step: String, why: String = "timed out"
    ): Row {
        if (!prefs.groupInviteOnFail || stop) return fail(p, step, why)
        if (store.isInvited(group, number, p.name)) {
            backToChat(a11y)
            return Row(p.name, "invite sent", "invite already sent in an earlier run")
        }
        return inviteAfterAddFailed(p, number, groupsNamed(group), a11y, "could not add ($step – $why)")
    }

    private fun backToChat(a11y: WaAccessibilityService) {
        repeat(4) {
            a11y.goBack()
            sleep(350)
            if (a11y.readOpenChat() != null) return
        }
    }

    private fun progress(s: String) { main.post { onProgress(s) } }

    private fun finish(report: String) {
        running = false
        main.post { onDone(report) }
    }

    private fun buildReport(group: String, skipped: Int, rows: List<Row>, stopped: Boolean): String {
        fun sect(title: String, want: String) = buildString {
            val list = rows.filter { it.outcome == want }
            append("\n$title (${list.size})\n")
            if (list.isEmpty()) append("  (none)\n")
            else list.forEach { append("  • ${it.name}" + if (it.detail.isBlank()) "\n" else " – ${it.detail}\n") }
        }
        return buildString {
            append("WhatsApp group check: $group\n")
            append(SleepSchedule.dateTimeLong(System.currentTimeMillis(), prefs) + " (Africa/Dar es Salaam)\n")
            if (stopped) append("Stopped early by you, or the screen went off.\n")
            append("Skipped $skipped already joined (not opened this run).\n")
            append("Processed ${rows.size} contact(s).\n")
            append(sect("Added", "added"))
            append(sect("Already in group", "already in group"))
            append(sect("Not in group (check only)", "not in group"))
            append(sect("Invite sent", "invite sent"))
            append(sect("Failed", "failed"))
            val other = rows.filter { it.outcome !in listOf("added", "already in group", "invite sent", "failed", "not in group") }
            if (other.isNotEmpty()) {
                append("\nOther (${other.size})\n")
                other.forEach { append("  • ${it.name} – ${it.outcome}" + if (it.detail.isBlank()) "\n" else " – ${it.detail}\n") }
            }
            append("\nNote: Adding many people to a WhatsApp group in a short time can lead WhatsApp to restrict the account. The delay between contacts is there to lower that risk.\n")
        }
    }
}
