/*
 * File: ChatStore.kt
 * Purpose: Keeps the short chat history the AI needs and the activity log shown on the main screen.
 * What it does: Saves the last few messages of each chat (for context), and appends every
 *               incoming message, reply, skip and error to a small log file that is trimmed
 *               automatically.
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ChatStore(ctx: Context) {

    private val sp = ctx.applicationContext.getSharedPreferences("sinno_messenger_chats", Context.MODE_PRIVATE)
    private val logFile = File(ctx.applicationContext.filesDir, "log.jsonl")

    private fun key(chatKey: String) = "h_" + chatKey.hashCode()

    // Recent messages of one chat, oldest first
    @Synchronized
    fun history(chatKey: String): List<AiClient.Msg> {
        val arr = JSONArray(sp.getString(key(chatKey), "[]") ?: "[]")
        val out = mutableListOf<AiClient.Msg>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(AiClient.Msg(o.getString("r"), o.getString("t")))
        }
        return out
    }

    // Add one message to a chat's history, keeping only the newest `keep` lines
    @Synchronized
    fun add(chatKey: String, role: String, text: String, keep: Int) {
        val arr = JSONArray(sp.getString(key(chatKey), "[]") ?: "[]")
        arr.put(JSONObject().put("r", role).put("t", text))
        val trimmed = JSONArray()
        val from = maxOf(0, arr.length() - keep)
        for (i in from until arr.length()) trimmed.put(arr.get(i))
        sp.edit().putString(key(chatKey), trimmed.toString()).apply()
    }

    // Append a log line. kind: IN, OUT, SKIP, ERR, INFO
    @Synchronized
    fun log(chat: String, kind: String, text: String) {
        val line = JSONObject().put("time", System.currentTimeMillis())
            .put("chat", chat).put("kind", kind).put("text", text.take(500))
        logFile.appendText(line.toString() + "\n")
        val lines = logFile.readLines()
        if (lines.size > 400) logFile.writeText(lines.takeLast(300).joinToString("\n") + "\n")
    }

    // Newest log lines first
    @Synchronized
    fun readLog(limit: Int): List<JSONObject> {
        if (!logFile.exists()) return emptyList()
        return logFile.readLines().filter { it.isNotBlank() }.takeLast(limit).reversed()
            .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
    }

    @Synchronized
    fun clearLog() {
        if (logFile.exists()) logFile.writeText("")
    }
}
