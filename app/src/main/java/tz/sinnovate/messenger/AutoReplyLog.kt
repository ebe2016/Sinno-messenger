/*
 * File: AutoReplyLog.kt
 * Purpose: Visible auto-reply status and a short attempt history (A023).
 * What it does: Remembers the last ~50 auto-reply attempts (sent, skipped, error)
 *               without ever storing API keys, and builds a one-line status
 *               (Running / Paused / Error) with last attempt time and counts.
 */
package tz.sinnovate.messenger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object AutoReplyLog {
    data class Entry(
        val time: Long,
        val chat: String,
        val outcome: String,   // SENT, SKIP, ERR, WAIT
        val detail: String
    )

    @Volatile var lastError: String? = null
    @Volatile var lastAttemptAt: Long = 0L
    @Volatile var lastOutcome: String? = null

    fun scrub(s: String?): String {
        if (s.isNullOrBlank()) return ""
        return s
            .replace(Regex("sk-[A-Za-z0-9-_]{6,}"), "…")
            .replace(Regex("(?i)Bearer\\s+\\S+"), "Bearer …")
            .replace(Regex("(?i)(api[_-]?key|authorization)\\s*[:=]\\s*\\S+"), "$1: …")
            .take(240)
    }

    fun record(ctx: Context, chat: String, outcome: String, detail: String) {
        val e = Entry(System.currentTimeMillis(), chat.ifBlank { "-" }, outcome, scrub(detail))
        lastAttemptAt = e.time
        lastOutcome = e.outcome
        lastError = if (e.outcome == "ERR") e.detail else if (e.outcome == "SENT") null else lastError
        // A054: remember the last error (chat, time, app version) so the status card can explain it
        try {
            val p = Prefs(ctx)
            if (e.outcome == "ERR") p.recordAutoError(e.chat, e.detail, AppVersion.installedLabel(ctx))
            else if (e.outcome == "SENT") p.clearAutoError()
        } catch (_: Exception) { }
        ChatStore(ctx).backup("AUTO_" + e.outcome, e.chat, e.detail)
        val list = load(ctx).toMutableList()
        list.add(0, e)
        save(ctx, list.take(50))
    }

    fun load(ctx: Context): List<Entry> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(o.optLong("t"), o.optString("c"), o.optString("o"), o.optString("d"))
            }
        } catch (_: Exception) { emptyList() }
    }

    fun statusLine(ctx: Context, prefs: Prefs, store: ChatStore): String {
        val (waitN, _) = store.waitingCounts()
        val answeredToday = try { Stats.day(ctx, 0).replies } catch (_: Exception) { -1 }
        val last = if (lastAttemptAt > 0)
            "Last attempt ${SleepSchedule.dateTime(lastAttemptAt, prefs)}"
        else "No attempt yet this session"
        val counts = if (answeredToday >= 0) "$answeredToday sent today · $waitN waiting"
        else "$waitN waiting"
        val head = when {
            !prefs.enabled -> "Auto-reply status: Off"
            prefs.coexistActive -> "Auto-reply status: Paused (Cloud API bot is active)"
            SleepSchedule.skipNote(prefs) != null ->
                "Auto-reply status: Paused (${SleepSchedule.skipNote(prefs)})"
            SleepSchedule.inQuietHours(prefs) -> "Auto-reply status: Paused (${SleepSchedule.quietLabel(prefs)})"
            prefs.pauseAllUntil > System.currentTimeMillis() ->
                "Auto-reply status: Paused until ${SleepSchedule.clock(prefs.pauseAllUntil, prefs)}"
            lastOutcome == "ERR" && !lastError.isNullOrBlank() ->
                "Auto-reply status: Error: $lastError"
            // A054: after a restart the in-memory error is gone; the saved one is still shown
            lastOutcome == null && prefs.lastAutoErrorText.isNotBlank() ->
                "Auto-reply status: Error: ${prefs.lastAutoErrorText}"
            prefs.enabled -> "Auto-reply status: Running"
            else -> "Auto-reply status: Off"
        }
        return "$head · $counts · $last"
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "auto_reply_log.json")

    private fun save(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().put("t", e.time).put("c", e.chat).put("o", e.outcome).put("d", e.detail))
        }
        try { file(ctx).writeText(arr.toString()) } catch (_: Exception) { }
    }
}
