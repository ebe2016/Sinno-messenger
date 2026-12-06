/*
 * File: GroupAddAfterReply.kt
 * Purpose: After an auto-reply is actually sent, queue a WhatsApp group check/add for that sender (A026).
 * What it does: If the switch is on, each successful 1-to-1 auto-reply is queued. The existing
 *               GroupCheck accessibility flow then runs serially (never while another group
 *               check is running): it looks for the number in either SINNOVATE group and adds
 *               them to the default group only if they are in neither. Results are persisted
 *               per sender (ADDED, ALREADY_MEMBER, FAILED_OR_NOT_ADDED). ADDED and
 *               ALREADY_MEMBER are not checked again. FAILED (or not in either group) is retried
 *               on a later auto-reply, at most once per sender per few hours. Group chats are
 *               skipped. Sleep and quiet hours defer the queue. Each attempt is written to the
 *               auto-reply attempt log (never API keys).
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
    const val FAILED_OR_NOT_ADDED = "FAILED_OR_NOT_ADDED"
    const val COOLDOWN_MS = 4L * 60 * 60 * 1000   // at most one attempt per sender per 4 hours

    data class Record(val result: String, val at: Long, val attempts: Int, val detail: String)
    data class Job(val chatKey: String, val name: String, val number: String?, val pkg: String)

    @Volatile private var pumping = false
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    // Pure rules (mirrored in tools/test_group_add_after.py)
    fun shouldAttempt(record: Record?, now: Long, cooldownMs: Long = COOLDOWN_MS): Boolean {
        if (record == null) return true
        return when (record.result) {
            ADDED, ALREADY_MEMBER -> false
            else -> now - record.at >= cooldownMs
        }
    }

    fun resultOf(outcome: String): String = when (outcome) {
        "added" -> ADDED
        "already in group" -> ALREADY_MEMBER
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

    fun senderId(number: String?, name: String): String =
        (number?.filter { it.isDigit() }?.ifEmpty { null } ?: name.trim()).lowercase()

    fun enqueue(
        ctx: Context, prefs: Prefs, store: ChatStore,
        chatKey: String, name: String, number: String?, pkg: String, isGroup: Boolean
    ) {
        if (!prefs.addToGroupAfterAutoReply) return
        if (isGroup) return
        val rec = recordOf(ctx, senderId(number, name))
        val now = System.currentTimeMillis()
        if (!shouldAttempt(rec, now)) {
            store.log(name, "INFO", "Group add skipped: already ${rec?.result}")
            return
        }
        addPending(ctx, Job(chatKey, name, number, pkg))
        main.postDelayed({ pump(ctx.applicationContext) }, 2_000L)
    }

    fun resume(ctx: Context) {
        main.post { pump(ctx.applicationContext) }
    }

    private fun pump(ctx: Context) {
        if (pumping) return
        val prefs = Prefs(ctx)
        if (!prefs.addToGroupAfterAutoReply) return
        if (GroupCheck.busy) {
            main.postDelayed({ pump(ctx) }, 5_000L)
            return
        }
        SleepSchedule.skipNote(prefs)?.let {
            scheduleWake(ctx, SleepSchedule.nextCatchUpAt(prefs) ?: System.currentTimeMillis() + 60_000L)
            return
        }
        if (InfoMode.on) {
            main.postDelayed({ pump(ctx) }, 5_000L)
            return
        }
        val job = nextPending(ctx) ?: return
        val id = senderId(job.number, job.name)
        val rec = recordOf(ctx, id)
        val now = System.currentTimeMillis()
        if (!shouldAttempt(rec, now)) {
            removePending(ctx, job.chatKey)
            pump(ctx)
            return
        }
        val store = ChatStore(ctx)
        if (store.isJoinedAny(job.number, job.name) ||
            store.isJoined(prefs.groupCheckName, job.number, job.name)
        ) {
            saveRecord(ctx, id, Record(ALREADY_MEMBER, now, (rec?.attempts ?: 0) + 1, "already on the joined list"))
            removePending(ctx, job.chatKey)
            AutoReplyLog.record(ctx, job.name, "GROUP", "Already a member of a SINNOVATE group")
            store.log(job.name, "INFO", "Group add: already a member")
            pump(ctx)
            return
        }
        val a11y = WaAccessibilityService.instance
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (a11y == null || !pm.isInteractive) {
            scheduleWake(ctx, now + 120_000L)
            return
        }
        pumping = true
        val run = GroupCheck(ctx, prefs, store, onProgress = { }, onDone = { })
        run.startOne(job.name, job.number, job.pkg, checkOnly = false, alreadyOpen = false) { row ->
            pumping = false
            handleResult(ctx, store, job, id, rec, row)
            main.post { pump(ctx) }
        }
    }

    private fun handleResult(
        ctx: Context, store: ChatStore, job: Job, id: String, rec: Record?, row: GroupCheck.Row
    ) {
        val now = System.currentTimeMillis()
        if (isTransientFailure(row.outcome, row.detail)) {
            store.log(job.name, "INFO", "Group add deferred: ${row.detail.ifBlank { row.outcome }}")
            AutoReplyLog.record(ctx, job.name, "GROUP", "Deferred: ${row.detail.ifBlank { row.outcome }}")
            scheduleWake(ctx, now + 120_000L)
            return
        }
        val result = resultOf(row.outcome)
        val detail = row.detail.ifBlank { row.outcome }
        saveRecord(ctx, id, Record(result, now, (rec?.attempts ?: 0) + 1, detail))
        removePending(ctx, job.chatKey)
        val line = when (result) {
            ADDED -> "Added to the default SINNOVATE group"
            ALREADY_MEMBER -> "Already a member of a SINNOVATE group"
            else -> "Failed or not added: $detail"
        }
        AutoReplyLog.record(ctx, job.name, "GROUP", line)
        store.log(job.name, "INFO", "Group add: $line")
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
            .put("pkg", job.pkg))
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
            o.optString("pkg")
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
