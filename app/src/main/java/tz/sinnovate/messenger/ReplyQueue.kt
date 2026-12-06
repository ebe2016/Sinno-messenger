/*
 * File: ReplyQueue.kt
 * Purpose: Persist auto-reply work across process death and APK updates (A023).
 * What it does: Stores chatKey, sendAt, reason and attempt count for waiting replies
 *               so onListenerConnected can re-arm timers and catch up.
 */
package tz.sinnovate.messenger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ReplyJob(
    val chatKey: String,
    val chatName: String,
    val isGroup: Boolean,
    val pkg: String,
    var sendAt: Long,
    var reason: String,
    var attempts: Int
)

object ReplyQueue {
    fun load(ctx: Context): List<ReplyJob> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ReplyJob(
                    o.optString("k"), o.optString("n"), o.optBoolean("g"),
                    o.optString("p"), o.optLong("at"), o.optString("r"), o.optInt("a")
                )
            }.filter { it.chatKey.isNotBlank() }
        } catch (_: Exception) { emptyList() }
    }

    fun upsert(ctx: Context, job: ReplyJob) {
        val list = load(ctx).filter { it.chatKey != job.chatKey }.toMutableList()
        list.add(job)
        save(ctx, list)
    }

    fun remove(ctx: Context, chatKey: String) {
        save(ctx, load(ctx).filter { it.chatKey != chatKey })
    }

    // A026: drop persisted auto-reply jobs for group chats (called once on upgrade).
    fun purgeGroups(ctx: Context, isGroup: (ReplyJob) -> Boolean): Int {
        val all = load(ctx)
        val keep = all.filter { !isGroup(it) }
        val n = all.size - keep.size
        if (n > 0) save(ctx, keep)
        return n
    }

    fun backoffMs(attempts: Int): Long = when {
        attempts <= 1 -> 30_000L
        attempts == 2 -> 120_000L
        attempts == 3 -> 300_000L
        else -> 900_000L
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "reply_queue.json")

    private fun save(ctx: Context, list: List<ReplyJob>) {
        val arr = JSONArray()
        list.forEach { j ->
            arr.put(JSONObject()
                .put("k", j.chatKey).put("n", j.chatName).put("g", j.isGroup)
                .put("p", j.pkg).put("at", j.sendAt).put("r", j.reason).put("a", j.attempts))
        }
        try { file(ctx).writeText(arr.toString()) } catch (_: Exception) { }
    }
}
