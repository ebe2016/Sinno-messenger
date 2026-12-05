/*
 * File: CourseData.kt
 * Purpose: The AI's knowledge base about Sinnovate Institute (website svt.ac.tz).
 * What it does: Downloads three plain-text sources and keeps a copy on the phone:
 *                 1. svt-site.txt  - the FULL text of every page of svt.ac.tz (published in the public
 *                                    repo ebe2016/sinno-messenger-releases, folder knowledge/)
 *                 2. extra.txt     - text blocks the owner adds later (for example the agenda of a
 *                                    training read from a picture), same folder
 *                 3. a live copy of the site's public course and timetable records (every field)
 *               Everything is given to the AI as-is and the AI reasons over all of it; there are no
 *               fixed answers, FAQ fields or per-topic fields. Refreshes when older than 30 minutes.
 *               If the internet fails, the saved copy (or the copy bundled in the app) is used.
 *               Your own "Course information" notes from Settings are added after it.
 * Created: 2026-12-05 (ver004); rewritten as a full-text knowledge base 2026-12-05 (ver006)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object CourseData {

    // Knowledge text files (public repo, raw URLs). To add knowledge: append a block to extra.txt there.
    private const val KNOW_BASE = "https://raw.githubusercontent.com/ebe2016/sinno-messenger-releases/main/knowledge/"
    private const val SITE_FILE = "svt-site.txt"
    private const val EXTRA_FILE = "extra.txt"

    // Public (read-only) connection used by the svt.ac.tz website itself; only published records are visible
    private const val DB_URL = "https://pxukoerbpfjoxogzyvlr.supabase.co/rest/v1/"
    private const val PUBLIC_KEY =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InB4dWtvZXJicGZqb3hvZ3p5dmxyIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTAzMDA5ODQsImV4cCI6MjEwNTg3Njk4NH0.LE0-LddAg0LS1GqF4tLqdkLQGfGVK_yYMAUPtQzc2Ng"
    private fun maxAgeMs(prefs: Prefs) = prefs.knowRefreshMinutes * 60 * 1000L

    // [P001] Refresh if the saved knowledge is missing or older than 30 minutes (call off the main thread)
    fun refreshIfStale(prefs: Prefs) {
        if (System.currentTimeMillis() - prefs.knowAt < maxAgeMs(prefs) && prefs.knowSite.isNotBlank()) return
        try { refresh(prefs) } catch (_: Exception) { /* keep the last copy */ }
    }

    // [P002] Download all sources now; returns how many sources were downloaded (throws if none)
    fun refresh(prefs: Prefs): Int {
        var ok = 0
        var last: Exception? = null
        try { prefs.knowSite = get(KNOW_BASE + SITE_FILE, null).also { ok++ } } catch (e: Exception) { last = e }
        try {
            prefs.knowExtra = try { get(KNOW_BASE + EXTRA_FILE, null) }
                              catch (e: NotFound) { "" }      // no extra file yet = nothing extra
            ok++
        } catch (e: Exception) { last = e }
        try { prefs.knowLive = liveRecords(); ok++ } catch (e: Exception) { last = e }
        if (ok == 0) throw last ?: IOException("No knowledge source reachable")
        prefs.knowAt = System.currentTimeMillis()
        return ok
    }

    private class NotFound : IOException("not found")

    // Plain HTTPS GET; headers optional
    private fun get(url: String, headers: Map<String, String>?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 30000
            headers?.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            if (code == 404) throw NotFound()
            if (code !in 200..299) throw IOException("HTTP $code from $url")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    // [P003] Live copy of the public course and timetable records: every field, written as plain text
    private fun liveRecords(): String {
        val h = mapOf("apikey" to PUBLIC_KEY, "Authorization" to "Bearer $PUBLIC_KEY")
        val sb = StringBuilder()
        sb.append("--- LIVE TIMETABLE (upcoming sessions; session_date is the class start date; fees in cents) ---\n")
        sb.append(recordsAsText(JSONArray(get(DB_URL + "sessions_public?select=*&order=session_date.asc", h))))
        sb.append("\n--- LIVE COURSE RECORDS (fees in cents) ---\n")
        sb.append(recordsAsText(JSONArray(get(
            DB_URL + "courses?select=*&is_published=eq.true&is_archived=eq.false&order=display_order.asc", h))))
        return sb.toString()
    }

    // Every field of every record as "name: value" lines (no field is chosen or dropped, except technical ids)
    private fun recordsAsText(arr: JSONArray): String {
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o: JSONObject = arr.getJSONObject(i)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (o.isNull(k) || k == "id" || k.endsWith("_id") || k.endsWith("_url")) continue
                val v = o.get(k).toString().replace("\r", "").trim()
                if (v.isNotEmpty() && v != "[]") sb.append(k.replace('_', ' ')).append(": ").append(v).append('\n')
            }
            sb.append("---\n")
        }
        return sb.toString()
    }

    // The copy of the site text that ships inside the app (used until the first download works)
    private fun bundled(prefs: Prefs): String = try {
        prefs.context.assets.open("knowledge/svt-site.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (_: Exception) { "" }

    // All knowledge text (bundled site text if a live copy is not on the phone yet)
    fun allText(prefs: Prefs): String =
        listOf(prefs.knowSite.ifBlank { bundled(prefs) }, prefs.knowLive, prefs.knowExtra, prefs.courseNotes)
            .filter { it.isNotBlank() }.joinToString("\n")

    // [P004] Everything the AI knows, as one block of text appended to its instructions
    fun forAi(prefs: Prefs): String {
        val sb = StringBuilder()
        val tz = SimpleDateFormat("EEEE d MMMM yyyy", Locale.US).apply { timeZone = TimeZone.getTimeZone("Africa/Dar_es_Salaam") }
        sb.append("\n\nTODAY (Tanzania time): ").append(tz.format(Date())).append("\n")
        sb.append("\n===== KNOWLEDGE BASE (the full text of the Sinnovate Institute website svt.ac.tz and extra notes) =====\n")
        val site = prefs.knowSite.ifBlank { bundled(prefs) }
        if (site.isNotBlank()) sb.append(site.trim()).append("\n")
        if (prefs.knowLive.isNotBlank()) {
            val at = SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(prefs.knowAt))
            sb.append("\n===== LIVE COPY OF THE WEBSITE'S COURSE AND TIMETABLE RECORDS (downloaded $at; if it differs from the page text above, this is newer) =====\n")
                .append(prefs.knowLive.trim()).append("\n")
        }
        if (prefs.knowExtra.isNotBlank()) {
            sb.append("\n===== EXTRA INFORMATION ADDED BY SINNOVATE (official; as reliable as the website) =====\n")
                .append(prefs.knowExtra.trim()).append("\n")
        }
        if (prefs.courseNotes.isNotBlank()) {
            sb.append("\n===== EXTRA INFORMATION FROM THE OFFICER =====\n").append(prefs.courseNotes.trim()).append("\n")
        }
        sb.append("\n===== END OF KNOWLEDGE BASE =====\n")
        return sb.toString()
    }

    // [P005] Status line for Settings
    fun status(prefs: Prefs): String =
        if (prefs.knowAt == 0L) "Knowledge not downloaded yet (using the copy inside the app)"
        else "Website text ${prefs.knowSite.length / 1000} KB · extra notes ${prefs.knowExtra.length / 1000} KB · updated " +
            SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(prefs.knowAt))
}
