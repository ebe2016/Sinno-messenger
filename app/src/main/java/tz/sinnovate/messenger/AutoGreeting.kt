/*
 * File: AutoGreeting.kt
 * Purpose: Tell WhatsApp Business's automatic greeting / away messages apart from a real reply (A044).
 * What it does: A message that goes out from the business number right after a customer's first
 *               message in a new chat (within 60 seconds), or that has the same text as a known
 *               greeting, is an auto-greeting. It is NOT a reply: the customer's message stays
 *               unanswered and in Waiting. Texts that go out as the first answer in 60 seconds in
 *               two different chats are learned as greetings. Pure rules are mirrored in
 *               tools/test_auto_greeting.py.
 */
package tz.sinnovate.messenger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object AutoGreeting {
    const val WINDOW_MS = 60_000L
    private const val SP = "sinno_greetings"

    // Phrases WhatsApp Business greetings and away messages are made of (lowercase)
    val KNOWN = listOf(
        "pay a visit to our website", "thank you for contacting", "thanks for contacting",
        "thank you for your message", "thanks for your message", "we will get back to you",
        "we'll get back to you", "we are currently away", "we're currently away", "currently away",
        "asante kwa kuwasiliana", "tutakujibu", "tutawasiliana nawe"
    )

    fun norm(s: String): String = s.lowercase().replace(Regex("\\s+"), " ").trim().take(160)

    fun matchesKnown(text: String, learned: Set<String> = emptySet()): Boolean {
        val n = norm(text)
        if (n.isEmpty()) return false
        return KNOWN.any { n.contains(it) } || n in learned
    }

    // Outgoing message `outTime`; the customer's first message in this chat was at `firstIn`.
    fun isGreeting(text: String, outTime: Long, firstIn: Long?, newChat: Boolean, learned: Set<String>): Boolean {
        if (matchesKnown(text, learned)) return true
        return newChat && firstIn != null && outTime - firstIn in -5_000L..WINDOW_MS
    }

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun learned(ctx: Context): Set<String> =
        sp(ctx).getStringSet("learned", emptySet())?.toSet() ?: emptySet()

    // A text sent inside the greeting window in two different chats is a greeting from now on
    @Synchronized
    fun noteCandidate(ctx: Context, chatKey: String, text: String) {
        val n = norm(text)
        if (n.length < 8) return
        val s = sp(ctx)
        val obj = try { JSONObject(s.getString("cand", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val arr = obj.optJSONArray(n) ?: JSONArray()
        val keys = (0 until arr.length()).map { arr.getString(it) }.toMutableSet()
        keys.add(chatKey)
        obj.put(n, JSONArray(keys.toList()))
        while (obj.length() > 40) obj.remove(obj.keys().next())
        val e = s.edit().putString("cand", obj.toString())
        if (keys.size >= 2) {
            val l = learned(ctx).toMutableSet(); l.add(n)
            e.putStringSet("learned", l.toList().takeLast(30).toSet())
        }
        e.apply()
    }
}
