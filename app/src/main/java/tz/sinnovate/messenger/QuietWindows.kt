/*
 * File: QuietWindows.kt
 * Purpose: Quiet hours as one or more time windows (A053) – pure logic, no Android calls.
 * What it does: A window is a start time, an end time (minutes after midnight) and the weekdays it
 *               starts on. A window whose end is before its start runs past midnight into the next
 *               day. SINNO holds replies while ANY window is active. Also: the random reply delay
 *               (a number of seconds between a minimum and a maximum) and the status-card summary.
 *               Mirrored in tools/test_ui_a053.py.
 * Created: 2026-12-08 (A053)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject

object QuietWindows {
    const val ALL_DAYS = 127          // bit 0 = Monday … bit 6 = Sunday
    const val DAY_END = 1440          // 24:00, only as the end of a same-day window

    data class Window(val start: Int, val end: Int, val days: Int = ALL_DAYS)

    val DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    fun dayBit(day: Int): Int = 1 shl day
    // Calendar.DAY_OF_WEEK (Sunday = 1) -> 0 = Monday … 6 = Sunday
    fun dayIndex(calDayOfWeek: Int): Int = (calDayOfWeek + 5) % 7

    fun active(w: Window, day: Int, minute: Int): Boolean {
        if (w.start == w.end) return false
        val today = (w.days and dayBit(day)) != 0
        return if (w.start < w.end) today && minute >= w.start && minute < w.end
        else (today && minute >= w.start) || ((w.days and dayBit((day + 6) % 7)) != 0 && minute < w.end)
    }

    fun isQuiet(ws: List<Window>, day: Int, minute: Int): Boolean = ws.any { active(it, day, minute) }

    // Minutes from now until quiet turns on or off (the next change), or null if it never changes
    fun minutesUntilChange(ws: List<Window>, day: Int, minute: Int): Int? {
        if (ws.isEmpty()) return null
        val cur = isQuiet(ws, day, minute)
        for (k in 1..7 * 1440) {
            val m = (minute + k) % 1440
            val d = (day + (minute + k) / 1440) % 7
            if (isQuiet(ws, d, m) != cur) return k
        }
        return null
    }

    // The window that is active now (the one that ends last when several overlap), or null
    fun activeWindow(ws: List<Window>, day: Int, minute: Int): Window? =
        ws.filter { active(it, day, minute) }.maxByOrNull { (it.end - minute + 1440) % 1440 }

    // Weekdays selected, e.g. "Every day", "Mon–Fri" style list "Mon, Tue, Wed"
    fun daysLabel(days: Int): String {
        val d = days and ALL_DAYS
        if (d == ALL_DAYS) return "Every day"
        if (d == 0) return "No days"
        if (d == 31) return "Mon–Fri"
        if (d == 96) return "Sat–Sun"
        return (0..6).filter { (d and dayBit(it)) != 0 }.joinToString(", ") { DAY_NAMES[it] }
    }

    fun hhmm(mins: Int): String = "%02d:%02d".format((mins / 60) % 24, mins % 60)

    fun label(w: Window): String = "${hhmm(w.start)}–${if (w.end == DAY_END) "24:00" else hhmm(w.end)} · ${daysLabel(w.days)}"

    // "Quiet hours: 2 windows, on"
    fun summary(on: Boolean, ws: List<Window>): String {
        val n = ws.size
        val what = when (n) { 0 -> "no windows"; 1 -> "1 window"; else -> "$n windows" }
        return "Quiet hours: $what, ${if (on) "on" else "off"}"
    }

    fun toJson(ws: List<Window>): String {
        val a = JSONArray()
        ws.forEach { a.put(JSONObject().put("s", it.start).put("e", it.end).put("d", it.days)) }
        return a.toString()
    }

    fun parse(json: String): List<Window> = try {
        val a = JSONArray(json)
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Window(o.getInt("s").coerceIn(0, 1439), o.getInt("e").coerceIn(0, DAY_END), o.optInt("d", ALL_DAYS) and ALL_DAYS)
        }
    } catch (_: Exception) { emptyList() }

    // The older single setting (hour of day) becomes the first window
    fun migrate(startHour: Int, endHour: Int): List<Window> =
        if (startHour == endHour) emptyList() else listOf(Window(startHour * 60, endHour * 60, ALL_DAYS))

    // "Working days only": an all-day window for every day that is NOT a working day
    fun offDays(workDays: Int): List<Window> =
        (0..6).filter { (workDays and dayBit(it)) == 0 }.map { Window(0, DAY_END, dayBit(it)) }

    // The windows that count right now: the user's windows (when quiet hours are on) plus the days off
    fun effective(on: Boolean, ws: List<Window>, workDaysOnly: Boolean, workDays: Int): List<Window> =
        (if (on) ws else emptyList()) + (if (workDaysOnly) offDays(workDays) else emptyList())

    // Random reply delay: a number of seconds between min and max (inclusive). `unit` is 0.0 ≤ x < 1.0.
    fun delaySeconds(min: Int, max: Int, random: Boolean, unit: Double): Int {
        val lo = minOf(min, max).coerceAtLeast(0)
        val hi = maxOf(min, max).coerceAtLeast(0)
        if (!random || hi <= lo) return lo
        return (lo + (unit * (hi - lo + 1)).toInt()).coerceAtMost(hi)
    }

    // List editing (pure)
    fun add(ws: List<Window>, w: Window): List<Window> = ws + w
    fun replace(ws: List<Window>, i: Int, w: Window): List<Window> =
        ws.mapIndexed { n, old -> if (n == i) w else old }
    fun remove(ws: List<Window>, i: Int): List<Window> = ws.filterIndexed { n, _ -> n != i }
    fun toggleDay(days: Int, day: Int): Int = days xor dayBit(day)
}
