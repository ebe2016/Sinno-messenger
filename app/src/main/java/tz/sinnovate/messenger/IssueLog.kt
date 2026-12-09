/*
 * File: IssueLog.kt
 * Purpose: A066 – "Needs attention" on Home and "Show old issues in history".
 * What it does: Pure rules (mirrored in tools/test_tidy_a066.py). Problems the app already reports (a photo that could not
 *               be read, a Group check problem, an Auto-reply error) are also written to a short history (60 entries, kept
 *               in one preference key). Home shows a problem only while it is newer than the moment you tapped Dismiss
 *               for that kind; the history lists every entry, newest first, marked "Open" (still on Home) or "Old".
 *               Nothing stored earlier is changed; the history starts empty on the first run of A066.
 * Created: 2026-12-09 (A066)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject

object IssueLog {
    const val PHOTO = "photo"
    const val GROUP = "group"
    const val AUTO = "auto"
    const val MAX = 60
    private const val DEDUPE_MS = 10 * 60_000L

    data class Entry(val at: Long, val kind: String, val title: String, val text: String, val fix: String)

    fun parse(json: String): List<Entry> = try {
        val a = JSONArray(json)
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Entry(o.optLong("t"), o.optString("k"), o.optString("h"), o.optString("x"), o.optString("f"))
        }
    } catch (_: Exception) { emptyList() }

    fun toJson(list: List<Entry>): String {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("t", it.at).put("k", it.kind).put("h", it.title).put("x", it.text).put("f", it.fix)) }
        return a.toString()
    }

    // Newest first. The same problem repeated within 10 minutes is kept once.
    fun add(list: List<Entry>, e: Entry): List<Entry> {
        val last = list.firstOrNull { it.kind == e.kind }
        if (last != null && last.text == e.text && e.at - last.at < DEDUPE_MS) return list
        return (listOf(e) + list).take(MAX)
    }

    // Open = reported after the last Dismiss of that kind (and the kind is still the current report)
    fun isOpen(reportedAt: Long, dismissedAt: Long): Boolean = reportedAt > 0L && reportedAt > dismissedAt

    // The words after "Photo not read: " – the cause
    fun photoCause(line: String): String = line.removePrefix("Photo not read:").trim()

    fun tag(e: Entry, currentAt: Map<String, Long>, dismissedAt: Map<String, Long>): String =
        if (e.at == (currentAt[e.kind] ?: -1L) && isOpen(e.at, dismissedAt[e.kind] ?: 0L)) "Open" else "Old"

    fun title(kind: String): String = when (kind) {
        PHOTO -> "Photo could not be read"
        GROUP -> "Group check problem"
        else -> "Auto-reply error"
    }

    // The one next action offered for a photo problem
    fun photoFixLabel(fix: String): String = when (fix) {
        ImageUtil.FIX_PERMISSION -> "Open photo permission settings"
        ImageUtil.FIX_AUTODOWNLOAD -> "Open WhatsApp storage settings"
        else -> "Show the full reason"
    }

    fun dismissedToJson(m: Map<String, Long>): String = JSONObject(m as Map<*, *>).toString()
    fun dismissedParse(json: String): Map<String, Long> = try {
        val o = JSONObject(json)
        o.keys().asSequence().associateWith { o.optLong(it) }
    } catch (_: Exception) { emptyMap() }
}
