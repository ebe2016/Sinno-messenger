/*
 * File: SettingsQuery.kt
 * Purpose: Keyword search over Settings and the floating panel's main gear sheet (A019).
 * What it does: Normalises a query, expands synonyms (so "delay" finds Reply delay, "night"
 *               finds Sleep and Quiet hours, "font" finds Text size), and matches against
 *               visible labels plus HelpTexts. Used to hide non-matching sections while
 *               keeping each matching section's header.
 * Created: 2026-12-06 (A019)
 */
package tz.sinnovate.messenger

import android.view.View
import android.view.ViewGroup
import android.widget.TextView

object SettingsQuery {

    // Word or phrase → other words that should count as a hit
    private val synonyms = listOf(
        listOf("delay", "timing", "wait", "waiting time", "reply delay", "shortest", "longest"),
        listOf("night", "sleep", "sleeping", "asleep", "bedtime", "rest", "nap", "schedule", "sleep now", "wake"),
        listOf("quiet", "quiet hours", "silent", "silence", "mute", "dnd", "do not disturb"),
        listOf("font", "text size", "text", "size", "typography", "display", "zoom", "save size"),
        listOf("profile", "pin", "lock", "unlock", "backup", "restore", "export", "signature", "photo", "security"),
        listOf("update", "updates", "version", "automatic", "manual", "check for update"),
        listOf("group", "group check", "whatsapp group", "invite", "joined", "add to groups",
            "add new contacts to group after auto-reply", "default group"),
        listOf("send mode", "send", "automatic send", "manual send", "draft", "tap send"),
        listOf("pause", "pause ai", "pause length"),
        listOf("auto-reply", "auto reply", "autoreply", "auto", "master", "enabled"),
        listOf("knowledge", "ai", "course", "website", "prompt", "api key", "chatgpt", "claude", "gemini", "provider"),
        listOf("photo", "photos", "picture", "image", "live photos"),
        listOf("floating", "bubble", "overlay", "icon", "lock screen"),
        listOf("tabs", "lists", "waiting", "officer", "clear", "confirm", "answered"),
        listOf("chats", "groups", "ignore", "reply-only", "whatsapp", "business",
            "require my approval for group replies", "pause auto-reply after I reply myself"),
        listOf("info", "help", "about", "suggest", "feature", "idea", "feedback", "suggest a feature"),
        listOf("permissions", "notification access", "battery", "background", "display over other apps", "overlay permission"),
        listOf("customers waiting", "unanswered", "waiting", "officer", "new customer"),
        listOf("current rules", "rules"),
        listOf("activity log", "log", "history"),
        listOf("text size", "font", "presets", "small", "medium", "large", "extra large"),
        listOf("window size", "window layout", "half screen", "full screen", "floating card"),
        listOf("auto-reply status", "answer all", "attempts"),
        listOf("ai jobs", "jobs", "work", "role", "follow-up", "course answers", "officer hand over"),
        listOf("install progress", "verifying", "installing", "retry", "cancelled", "updated to"),
        listOf("ai setup", "connect api", "connect", "api key", "key", "openai", "chatgpt", "anthropic", "claude", "google", "gemini", "ai studio", "disconnect", "connected", "clipboard", "paste")
    )

    fun norm(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9+]+"), " ").trim().replace(Regex(" +"), " ")

    fun expand(query: String): List<String> {
        val q = norm(query)
        if (q.isEmpty()) return emptyList()
        val out = mutableListOf(q)
        for (group in synonyms) {
            val hit = group.any { w ->
                val n = norm(w)
                n == q || n.contains(q) || q.contains(n) || n.split(" ").any { it == q }
            }
            if (hit) out.addAll(group.map { norm(it) })
        }
        return out.distinct().filter { it.isNotEmpty() }
    }

    fun matches(query: String, haystack: String): Boolean {
        val q = norm(query)
        if (q.isEmpty()) return true
        val h = norm(haystack)
        if (h.contains(q)) return true
        if (expand(q).any { it.isNotEmpty() && h.contains(it) }) return true
        val words = q.split(" ").filter { it.length >= 2 }
        return words.isNotEmpty() && words.all { w ->
            h.contains(w) || expand(w).any { it.isNotEmpty() && h.contains(it) }
        }
    }

    // All visible words on a view, plus any HelpTexts for marked controls, plus extra keywords
    fun haystack(v: View, extra: String = ""): String {
        val sb = StringBuilder(extra)
        fun walk(x: View) {
            if (x is TextView) {
                x.text?.let { sb.append(' ').append(it) }
                x.hint?.let { sb.append(' ').append(it) }
            }
            x.contentDescription?.let { sb.append(' ').append(it) }
            InfoMode.keyOf(x)?.let { k ->
                sb.append(' ').append(k.replace('_', ' '))
                HelpTexts[k]?.let { sb.append(' ').append(it) }
            }
            if (x is ViewGroup) {
                for (i in 0 until x.childCount) walk(x.getChildAt(i))
            }
        }
        walk(v)
        return sb.toString()
    }
}
