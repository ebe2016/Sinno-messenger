/*
 * File: GroupAddAfterReply.kt
 * Purpose: After a 1-to-1 reply is actually sent, queue a WhatsApp group check / invite (A026, A040).
 * What it does: If "Check SINNOVATE INSTITUTE GROUP 2 after each reply – invite if not joined"
 *               is on, each successful 1-to-1 auto-reply or on-screen SINNO reply is queued.
 *               GroupCheck then runs serially: Groups in common for the default group; if Joined,
 *               mark and stop; if not, follow inviteIfNotJoined (send the link, try to add then
 *               send the link, or only mark). Results are persisted per sender (ADDED,
 *               ALREADY_MEMBER, INVITED, FAILED_OR_NOT_ADDED). ADDED, ALREADY_MEMBER and INVITED
 *               are not checked again. FAILED is retried later, at most once per sender per few
 *               hours. Group chats are skipped. Sleep, quiet hours and the group delay window
 *               defer the queue. Invites are once per customer (store.isInvited / markInvited).
 *               Each attempt is written to the auto-reply attempt log (never API keys).
 */
package tz.sinnovate.messenger

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object GroupAddAfterReply {

    const val ADDED = "ADDED"
    const val ALREADY_MEMBER = "ALREADY_MEMBER"
    const val INVITED = "INVITED"
    const val FAILED_OR_NOT_ADDED = "FAILED_OR_NOT_ADDED"
    const val COOLDOWN_MS = 4L * 60 * 60 * 1000   // at most one attempt per sender per 4 hours

    data class Record(val result: String, val at: Long, val attempts: Int, val detail: String)
    data class Job(val chatKey: String, val name: String, val number: String?, val pkg: String, val at: Long = 0L)

    // A041: a check queued right after a reply that was actually sent runs even in quiet hours
    // or sleep (the reply itself already went out). Older queued checks still wait.
    const val FRESH_MS = 30L * 60_000L

    fun deferReason(sleeping: Boolean, quiet: Boolean, ageMs: Long, freshMs: Long = FRESH_MS): String? {
        if (ageMs in 0..freshMs) return null
        if (sleeping) return "sleep"
        if (quiet) return "quiet hours"
        return null
    }

    // A041: one visible line on Quick actions / AI jobs about the last after-reply check
    fun status(ctx: Context, name: String, what: String) {
        val line = "Group check: $name – $what"
        try { Prefs(ctx).recordGroupCheckLine(line, AppVersion.installedLabel(ctx)) } catch (_: Exception) { }
        try { ReplyStatus.notifyChanged() } catch (_: Exception) { }
    }

    @Volatile private var pumping = false

    // A055: is any invite or group-check work running or queued? (shows the "⏹ Stop inviting" button)
    fun workActive(ctx: Context): Boolean = GroupCheck.busy || pumping || queued(ctx) > 0

    fun queued(ctx: Context): Int = synchronized(lock) { load(ctx).optJSONArray("pending")?.length() ?: 0 }

    // A055: "⏹ Stop inviting": cancel the current step (nothing half-typed: text is only typed at the moment it is
    // sent), clear the queue and log "stopped by user". Returns how many queued checks were dropped.
    fun stopAll(ctx: Context): Int {
        val dropped = synchronized(lock) {
            val root = load(ctx)
            val n = root.optJSONArray("pending")?.length() ?: 0
            root.put("pending", JSONArray())
            write(ctx, root)
            n
        }
        val running = GroupCheck.stopActive()
        pumping = false
        try {
            ChatStore(ctx).log("-", "INFO", "${GroupCheck.STOPPED} (cancelled the running step: $running, dropped $dropped queued)")
            Prefs(ctx).recordGroupCheckLine("Group check: all – ${GroupCheck.STOPPED}", AppVersion.installedLabel(ctx))
            ReplyStatus.notifyChanged()
        } catch (_: Exception) { }
        return dropped
    }
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    // Pure rules (mirrored in tools/test_group_add_after.py)
    fun shouldAttempt(record: Record?, now: Long, cooldownMs: Long = COOLDOWN_MS): Boolean {
        if (record == null) return true
        return when (record.result) {
            ADDED, ALREADY_MEMBER, INVITED -> false
            else -> now - record.at >= cooldownMs
        }
    }

    fun resultOf(outcome: String): String = when (outcome) {
        "added" -> ADDED
        "already in group" -> ALREADY_MEMBER
        "invite sent" -> INVITED
        else -> FAILED_OR_NOT_ADDED
    }

    fun isTransientFailure(outcome: String, detail: String): Boolean {
        val d = "$outcome $detail".lowercase()
        return outcome == "stopped" ||
            d.contains("screen is off") ||
            d.contains("sleep") ||
            d.contains("quiet") ||
            d.contains("already running") ||
            d.contains("accessibility") ||
            d.contains("info mode")
    }

    // A053: the ticked groups this customer has not been invited to and is not in yet (the "invited once"
    // record is per group, so ticking a new group later invites the customer to that group only)
    fun pendingGroups(prefs: Prefs, store: ChatStore, number: String?, name: String): List<GroupList.Group> =
        GroupList.pending(prefs.inviteGroups, { store.isInvited(it, number, name) }, { store.isJoined(it, number, name) })

    fun senderId(number: String?, name: String): String =
        (number?.filter { it.isDigit() }?.ifEmpty { null } ?: name.trim()).lowercase()

    fun enqueue(
        ctx: Context, prefs: Prefs, store: ChatStore,
        chatKey: String, name: String, number: String?, pkg: String, isGroup: Boolean
    ) {
        if (!prefs.checkInviteAfterReply && !prefs.addToGroupAfterAutoReply) {
            store.log(name, "INFO", "Group check skipped: the after-reply switch is off")
            status(ctx, name, "skipped – the Group check switch is off")
            return
        }
        if (isGroup) { status(ctx, name, "skipped – group chat"); return }
        // A048: no link set = the invite step can't work; say so (never invent a link)
        if (GroupInvitePolicy.needsInviteLink(prefs.checkInviteAfterReply, prefs.inviteIfNotJoined) &&
            GroupList.withLink(GroupList.selected(prefs.inviteGroups)).isEmpty()) {
            store.log(name, "INFO", "Group check skipped: no group invite link set (open Group check and paste it)")
            status(ctx, name, "skipped – no invite link set (open Group check and paste the link)")
            return
        }
        val rec = recordOf(ctx, senderId(number, name))
        val now = System.currentTimeMillis()
        val newGroup = false      // A057: one group per person: an earlier invite blocks every other group
        if (!shouldAttempt(rec, now) && !newGroup) {
            val why = when (rec?.result) {
                ADDED -> "added earlier"
                ALREADY_MEMBER -> "joined"
                INVITED -> "invited earlier"
                else -> "failed earlier, retry after ${SleepSchedule.clock((rec?.at ?: now) + COOLDOWN_MS, prefs)}"
            }
            store.log(name, "INFO", "Group check skipped: $why")
            status(ctx, name, "skipped – $why")
            return
        }
        if (pendingGroups(prefs, store, number, name).isEmpty() && GroupList.selected(prefs.inviteGroups).any { store.isInvited(it.name, number, name) }) {
            saveRecord(ctx, senderId(number, name),
                Record(INVITED, now, (rec?.attempts ?: 0), "invite already sent"))
            store.log(name, "INFO", "Group check skipped: invite already sent")
            status(ctx, name, "skipped – invited earlier")
            return
        }
        addPending(ctx, Job(chatKey, name, number, pkg, now))
        status(ctx, name, "queued after the reply")
        main.postDelayed({ pump(ctx.applicationContext) }, delayMs(prefs))
    }

    fun resume(ctx: Context) {
        main.post { pump(ctx.applicationContext) }
    }

    private fun pump(ctx: Context) {
        if (pumping) return
        val prefs = Prefs(ctx)
        if (!prefs.checkInviteAfterReply && !prefs.addToGroupAfterAutoReply) return
        // A055: invites paused (the Group check stays on; queued checks wait)
        if (prefs.invitesPaused) return
        if (GroupCheck.busy) {
            main.postDelayed({ pump(ctx) }, 5_000L)
            return
        }
        if (InfoMode.on) {
            main.postDelayed({ pump(ctx) }, 5_000L)
            return
        }
        val job = nextPending(ctx) ?: return
        val now = System.currentTimeMillis()
        val age = if (job.at > 0L) now - job.at else Long.MAX_VALUE
        val fresh = age in 0..FRESH_MS
        when (deferReason(SleepSchedule.skipNote(prefs) != null, SleepSchedule.inQuietHours(prefs), age)) {
            "sleep" -> {
                status(ctx, job.name, "waiting – sleep schedule")
                scheduleWake(ctx, SleepSchedule.nextCatchUpAt(prefs) ?: now + 60_000L)
                return
            }
            "quiet hours" -> {
                status(ctx, job.name, "waiting – quiet hours")
                scheduleWake(ctx, SleepSchedule.quietEndAt(prefs) ?: now + 60_000L)
                return
            }
        }
        val id = senderId(job.number, job.name)
        val rec = recordOf(ctx, id)
        val store0 = ChatStore(ctx)
        val newGroup = false      // A057: one group per person: an earlier invite blocks every other group
        if (!shouldAttempt(rec, now) && !newGroup) {
            removePending(ctx, job.chatKey)
            pump(ctx)
            return
        }
        val store = ChatStore(ctx)
        val ticked = GroupList.selected(prefs.inviteGroups)
        // A057: one group per person: joined in ANY group (or invited to ANY group) blocks every group
        if (store.isJoinedAny(job.number, job.name)) {
            saveRecord(ctx, id, Record(ALREADY_MEMBER, now, (rec?.attempts ?: 0) + 1, "already on the joined list"))
            removePending(ctx, job.chatKey)
            AutoReplyLog.record(ctx, job.name, "GROUP", "Already a member of a SINNOVATE group")
            store.log(job.name, "INFO", "Group check: already a member")
            status(ctx, job.name, InviteGuard.onePersonLine(store.joinedGroupName(job.number, job.name) ?: "a SINNOVATE group"))
            pump(ctx)
            return
        }
        if (store.invitedGroupName(job.number, job.name) != null) {
            saveRecord(ctx, id, Record(INVITED, now, (rec?.attempts ?: 0) + 1, "invite already sent"))
            removePending(ctx, job.chatKey)
            AutoReplyLog.record(ctx, job.name, "GROUP", "Invite already sent")
            store.log(job.name, "INFO", "Group check: invite already sent")
            status(ctx, job.name, InviteGuard.invitedLine(store.invitedGroupName(job.number, job.name) ?: "a SINNOVATE group"))
            pump(ctx)
            return
        }
        val a11y = WaAccessibilityService.instance
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (a11y == null || !pm.isInteractive) {
            status(ctx, job.name, if (a11y == null) "waiting – Accessibility is off" else "waiting – screen is off")
            scheduleWake(ctx, now + 120_000L)
            return
        }
        pumping = true
        val run = GroupCheck(ctx, prefs, store, onProgress = { }, onDone = { })
        status(ctx, job.name, "checking ${GroupList.names(ticked)}…")
        run.startOne(job.name, job.number, job.pkg, checkOnly = prefs.groupCheckOnly, alreadyOpen = false,
            afterReply = fresh) { row ->
            pumping = false
            handleResult(ctx, store, job, id, rec, row)
            main.postDelayed({ pump(ctx) }, delayMs(Prefs(ctx)))
        }
    }

    private fun handleResult(
        ctx: Context, store: ChatStore, job: Job, id: String, rec: Record?, row: GroupCheck.Row
    ) {
        val now = System.currentTimeMillis()
        // A055: "⏹ Stop inviting": the step was cancelled, nothing is recorded and nothing is retried
        if (row.outcome == "stopped" && row.detail == GroupCheck.STOPPED) {
            removePending(ctx, job.chatKey)
            store.log(job.name, "INFO", GroupCheck.STOPPED)
            status(ctx, job.name, GroupCheck.STOPPED)
            return
        }
        if (isTransientFailure(row.outcome, row.detail)) {
            store.log(job.name, "INFO", "Group add deferred: ${row.detail.ifBlank { row.outcome }}")
            status(ctx, job.name, "waiting – ${row.detail.ifBlank { row.outcome }}")
            AutoReplyLog.record(ctx, job.name, "GROUP", "Deferred: ${row.detail.ifBlank { row.outcome }}")
            scheduleWake(ctx, now + 120_000L)
            return
        }
        val result = resultOf(row.outcome)
        val detail = row.detail.ifBlank { row.outcome }
        val noLink = row.outcome == "no invite link" || (result != INVITED && detail.contains("no invite link"))
        val unsure = row.outcome == "skipped"
        val savedContact = row.outcome == SavedContact.OUTCOME
        val invitedEarlier = row.outcome == "already invited"
        val whyShort = detail.substringBefore(" – no invite").trim()
        // A051: "no invite link" is a settings problem, not a failure of this customer: don't record it,
        // so the next reply tries again once the link is saved.
        if (!noLink) saveRecord(ctx, id, Record(result, now, (rec?.attempts ?: 0) + 1, detail))
        removePending(ctx, job.chatKey)
        val line = if (noLink) "No invite sent – no invite link set (open Group check and paste the group invite link)"
        else if (savedContact) "Saved contact – no invite"
        else if (invitedEarlier) detail.ifBlank { "Invite already sent – no invite (one group per person)" }
        else if (unsure) "Skipped – $whyShort, so no invite was sent"
        else when (result) {
            ADDED -> "Added to ${groupNames(ctx)}"
            ALREADY_MEMBER -> if (detail.contains("one group per person")) detail.replaceFirstChar { it.uppercase() } else "Already in ${groupNames(ctx)} – no invite"
            INVITED -> if (detail.contains("membership not confirmed"))
                "Invite sent (couldn't confirm membership in WhatsApp, treated as not joined)"
            else "Invite sent for ${groupNames(ctx)} (not in the group)"
            else -> "Failed or not added: $detail"
        }
        AutoReplyLog.record(ctx, job.name, "GROUP", line)
        store.log(job.name, "INFO", "Group check: $line")
        status(ctx, job.name, if (noLink) "no invite sent – no invite link set (open Group check and paste it)"
        else if (savedContact) SavedContact.LINE
        else if (invitedEarlier) detail.ifBlank { "invite already sent – no invite (one group per person)" }
        else if (unsure) "skipped – $whyShort"
        else when (result) {
            ADDED -> "added" + " to ${groupNames(ctx)}"
            ALREADY_MEMBER -> if (detail.contains("one group per person")) detail else "already in ${groupNames(ctx)} – no invite"
            INVITED -> if (detail.contains("membership not confirmed")) "invited (membership not confirmed)" else "invited" + " to ${groupNames(ctx)}"
            else -> if (row.outcome == "not in group") "not joined (only marked)" else "failed – $detail"
        })
    }

    private fun groupNames(ctx: Context): String =
        GroupList.names(Prefs(ctx).inviteGroups).ifBlank { "the group" }

    // A040: wait the Group check delay (at least 2 s so WhatsApp can settle after the reply)
    fun delayMs(prefs: Prefs): Long {
        val lo = prefs.groupDelayMin.coerceAtLeast(2)
        val hi = prefs.groupDelayMax.coerceAtLeast(lo)
        return (lo..hi).random() * 1000L
    }

    private fun recordOf(ctx: Context, id: String): Record? = synchronized(lock) {
        val o = load(ctx).optJSONObject("results")?.optJSONObject(id) ?: return null
        Record(o.optString("result"), o.optLong("at"), o.optInt("attempts"), o.optString("detail"))
    }

    private fun saveRecord(ctx: Context, id: String, rec: Record) = synchronized(lock) {
        val root = load(ctx)
        val results = root.optJSONObject("results") ?: JSONObject().also { root.put("results", it) }
        results.put(id, JSONObject()
            .put("result", rec.result)
            .put("at", rec.at)
            .put("attempts", rec.attempts)
            .put("detail", rec.detail))
        write(ctx, root)
    }

    private fun addPending(ctx: Context, job: Job) = synchronized(lock) {
        val root = load(ctx)
        val arr = root.optJSONArray("pending") ?: JSONArray().also { root.put("pending", it) }
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("chatKey") == job.chatKey) return
        }
        arr.put(JSONObject()
            .put("chatKey", job.chatKey)
            .put("name", job.name)
            .put("number", job.number ?: "")
            .put("pkg", job.pkg)
            .put("at", job.at))
        write(ctx, root)
    }

    private fun nextPending(ctx: Context): Job? = synchronized(lock) {
        val root = load(ctx)
        val arr = root.optJSONArray("pending") ?: return null
        if (arr.length() == 0) return null
        val o = arr.optJSONObject(0) ?: return null
        Job(
            o.optString("chatKey"),
            o.optString("name"),
            o.optString("number").ifBlank { null },
            o.optString("pkg"),
            o.optLong("at", 0L)
        )
    }

    private fun removePending(ctx: Context, chatKey: String) = synchronized(lock) {
        val root = load(ctx)
        val arr = root.optJSONArray("pending") ?: return
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("chatKey") != chatKey) next.put(o)
        }
        root.put("pending", next)
        write(ctx, root)
    }

    private fun load(ctx: Context): JSONObject {
        val f = file(ctx)
        if (!f.exists()) return JSONObject().put("results", JSONObject()).put("pending", JSONArray())
        return try { JSONObject(f.readText()) } catch (_: Exception) {
            JSONObject().put("results", JSONObject()).put("pending", JSONArray())
        }
    }

    private fun write(ctx: Context, root: JSONObject) {
        try { file(ctx).writeText(root.toString()) } catch (_: Exception) { }
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "group_add_after_reply.json")

    private fun scheduleWake(ctx: Context, at: Long) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                ctx, 18, Intent(ctx, CatchUpReceiver::class.java).setAction(CatchUpReceiver.ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.coerceAtLeast(System.currentTimeMillis() + 2_000L), pi)
        } catch (_: Exception) { }
        val delay = (at - System.currentTimeMillis()).coerceIn(2_000L, 5 * 60_000L)
        main.removeCallbacks(tick)
        pendingCtx = ctx.applicationContext
        main.postDelayed(tick, delay)
    }

    @Volatile private var pendingCtx: Context? = null
    private val tick = Runnable { pendingCtx?.let { pump(it) } }
}
