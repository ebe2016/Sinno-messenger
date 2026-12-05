/*
 * File: CourseData.kt
 * Purpose: Gives the AI the latest course information from svt.ac.tz.
 * What it does: Reads every published, non-archived course (title, duration, schedule, time,
 *               mode, fee, discount, link) from the same database the svt.ac.tz website shows,
 *               turns it into a short list for the AI, keeps a copy on the phone, and refreshes
 *               it when it is older than 3 hours. If the website cannot be reached, the last copy
 *               is used. Your own "Course information" notes from Settings are added after it.
 * Created: 2026-12-05 (ver004)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CourseData {

    // Public (read-only) connection used by the svt.ac.tz website itself; only published courses are visible
    private const val DB_URL = "https://pxukoerbpfjoxogzyvlr.supabase.co/rest/v1/courses"
    private const val PUBLIC_KEY =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InB4dWtvZXJicGZqb3hvZ3p5dmxyIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTAzMDA5ODQsImV4cCI6MjEwNTg3Njk4NH0.LE0-LddAg0LS1GqF4tLqdkLQGfGVK_yYMAUPtQzc2Ng"
    private const val SITE = "https://svt.ac.tz/courses/"
    private const val MAX_AGE_MS = 3 * 60 * 60 * 1000L

    // [P001] Refresh if the saved list is missing or older than 3 hours (call off the main thread)
    fun refreshIfStale(prefs: Prefs) {
        if (System.currentTimeMillis() - prefs.coursesAt < MAX_AGE_MS && prefs.coursesText.isNotBlank()) return
        try { refresh(prefs) } catch (_: Exception) { /* keep the last copy */ }
    }

    // [P002] Download the course list now; returns how many courses were found
    fun refresh(prefs: Prefs): Int {
        val url = DB_URL + "?select=slug,title,duration,schedule,time_of_day,mode,price_cents,discount_price_cents,currency,level" +
            "&is_published=eq.true&is_archived=eq.false&order=display_order.asc"
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("apikey", key())
            c.setRequestProperty("Authorization", "Bearer " + key())
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("svt.ac.tz answered HTTP $code")
            val arr = JSONArray(body)
            val sb = StringBuilder()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val cur = o.optString("currency", "TZS").ifBlank { "TZS" }
                val price = o.optLong("price_cents") / 100
                val disc = if (o.isNull("discount_price_cents")) 0 else o.optLong("discount_price_cents") / 100
                val fee = if (disc in 1 until price) "$cur ${money(disc)} (discounted from $cur ${money(price)})"
                          else "$cur ${money(price)}"
                sb.append("- ").append(o.optString("title"))
                    .append(" | Duration: ").append(o.optString("duration").ifBlank { "not stated" })
                    .append(" | Schedule: ").append(listOf(o.optString("schedule"), o.optString("time_of_day"))
                        .filter { it.isNotBlank() }.joinToString(", ").ifBlank { "not stated" })
                    .append(" | Mode: ").append(o.optString("mode").ifBlank { "not stated" })
                    .append(" | Fee: ").append(fee)
                    .append(" | Register/details: ").append(SITE).append(o.optString("slug"))
                    .append("\n")
            }
            prefs.coursesText = sb.toString()
            prefs.coursesAt = System.currentTimeMillis()
            prefs.coursesCount = arr.length()
            return arr.length()
        } finally {
            c.disconnect()
        }
    }

    private fun key(): String = PUBLIC_KEY

    private fun money(v: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(v)

    // [P003] Text for the AI: live course list + your own notes
    fun forAi(prefs: Prefs): String {
        val sb = StringBuilder()
        if (prefs.coursesText.isNotBlank()) {
            val at = SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(prefs.coursesAt))
            sb.append("\n\nCOURSES ON svt.ac.tz (official, updated $at). Use these facts to answer:\n")
                .append(prefs.coursesText)
        }
        if (prefs.courseNotes.isNotBlank()) {
            sb.append("\nEXTRA COURSE INFORMATION FROM THE OFFICER:\n").append(prefs.courseNotes.trim()).append("\n")
        }
        return sb.toString()
    }

    // [P004] Status line for Settings
    fun status(prefs: Prefs): String =
        if (prefs.coursesAt == 0L) "Course list not downloaded yet"
        else "${prefs.coursesCount} course(s) from svt.ac.tz · updated " +
            SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(prefs.coursesAt))
}
