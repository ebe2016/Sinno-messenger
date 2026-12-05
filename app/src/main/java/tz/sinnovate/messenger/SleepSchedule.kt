/*
 * File: SleepSchedule.kt
 * Purpose: Overnight silence so the WhatsApp account looks inactive.
 * What it does: Uses the phone's local time and a start/end clock (default 00:30–05:00).
 *               During the window, automated replies, AI calls, typing delays and group-check
 *               runs stay off. Messages that arrive in the window are left as Waiting and are
 *               not replied to automatically when the window ends. A window that starts later
 *               than it ends (e.g. 22:30–05:00) is treated as crossing midnight.
 * Created: 2026-12-05 (ver010); default start 00:30 from ver011
 */
package tz.sinnovate.messenger

import java.util.Calendar

object SleepSchedule {

    const val DEFAULT_START = "00:30"
    const val DEFAULT_END = "05:00"
    const val OLD_DEFAULT_START = "00:00"

    // Minutes from midnight for a "HH:mm" or "H:mm" string
    fun minutes(hhmm: String): Int {
        val parts = hhmm.trim().split(":")
        val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 0
        val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        return h * 60 + m
    }

    fun format(mins: Int): String {
        val t = mins.coerceIn(0, 24 * 60 - 1)
        return "%02d:%02d".format(t / 60, t % 60)
    }

    fun normalize(hhmm: String): String = format(minutes(hhmm))

    // True when the sleep schedule is on and the phone's local time is inside the window
    fun asleep(prefs: Prefs, cal: Calendar = Calendar.getInstance()): Boolean {
        if (!prefs.sleepEnabled) return false
        val now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val start = minutes(prefs.sleepStart)
        val end = minutes(prefs.sleepEnd)
        if (start == end) return false
        return if (start < end) now >= start && now < end else now >= start || now < end
    }

    // "Sleeping until 05:00" when inside the window, otherwise null
    fun skipNote(prefs: Prefs): String? =
        if (asleep(prefs)) "Sleeping until ${normalize(prefs.sleepEnd)}" else null

    // Status for the panel: in-window note, or the scheduled hours when enabled
    fun statusLine(prefs: Prefs): String? {
        if (!prefs.sleepEnabled) return null
        return skipNote(prefs) ?: "Sleep schedule ${normalize(prefs.sleepStart)}–${normalize(prefs.sleepEnd)}"
    }
}
