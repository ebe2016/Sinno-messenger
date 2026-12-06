/*
 * File: SleepSchedule.kt
 * Purpose: Overnight silence so the WhatsApp account looks inactive.
 * What it does: Uses the phone's local time and a start/end clock (default 00:30–05:00).
 *               During the window, automated replies, AI calls, typing delays and group-check
 *               runs stay off. Messages that arrive in the window are left as Waiting and are
 *               not replied to automatically when the window ends. A window that starts later
 *               than it ends (e.g. 22:30–05:00) is treated as crossing midnight.
 * Created: 2026-12-05 (ver010); default start 00:30 from ver011; Sleep now until… in ver013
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

    // One-off "Sleep now until…" still running (the stored time is in the future)
    fun overrideActive(prefs: Prefs, now: Long = System.currentTimeMillis()): Boolean =
        prefs.sleepOverrideUntil > now

    // Scheduled window or a one-off override. This is what silences auto activity.
    fun isSleeping(prefs: Prefs, cal: Calendar = Calendar.getInstance()): Boolean =
        asleep(prefs, cal) || overrideActive(prefs, cal.timeInMillis)

    fun clock(ms: Long): String {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        return "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    private fun atClock(day: Calendar, mins: Int): Long {
        val c = day.clone() as Calendar
        c.set(Calendar.HOUR_OF_DAY, mins / 60)
        c.set(Calendar.MINUTE, mins % 60)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    // A clock time today if it is still ahead, otherwise the same time tomorrow
    fun todayOrTomorrow(hhmm: String, now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance(); c.timeInMillis = now
        val t = atClock(c, minutes(hhmm))
        if (t > now) return t
        c.add(Calendar.DATE, 1)
        return atClock(c, minutes(hhmm))
    }

    fun tomorrowAt(hhmm: String, now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance(); c.timeInMillis = now
        c.add(Calendar.DATE, 1)
        return atClock(c, minutes(hhmm))
    }

    fun plusHours(hours: Int, now: Long = System.currentTimeMillis()): Long =
        now + hours.coerceAtLeast(0) * 3_600_000L

    // End of the scheduled window that covers, or starts at, `now`
    fun scheduledEnd(prefs: Prefs, now: Long = System.currentTimeMillis()): Long {
        val start = minutes(prefs.sleepStart)
        val end = minutes(prefs.sleepEnd)
        val c = Calendar.getInstance(); c.timeInMillis = now
        val todayEnd = atClock(c, end)
        if (start == end) return now
        return if (start < end) {
            if (todayEnd > now) todayEnd else { c.add(Calendar.DATE, 1); atClock(c, end) }
        } else {
            val nowM = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
            if (nowM >= start) { c.add(Calendar.DATE, 1); atClock(c, end) }
            else if (todayEnd > now) todayEnd
            else { c.add(Calendar.DATE, 1); atClock(c, end) }
        }
    }

    // When automatic activity would start again, or null if not sleeping
    fun silentUntil(prefs: Prefs, now: Long = System.currentTimeMillis()): Long? {
        val cal = Calendar.getInstance().also { it.timeInMillis = now }
        val overrideEnd = prefs.sleepOverrideUntil.let { if (it > now) it else 0L }
        val inSched = asleep(prefs, cal)
        if (!inSched && overrideEnd == 0L) return null
        var until = overrideEnd
        if (prefs.sleepEnabled) {
            val start = minutes(prefs.sleepStart)
            val end = minutes(prefs.sleepEnd)
            if (start != end) {
                val schedEnd = if (inSched) scheduledEnd(prefs, now) else {
                    val nextStart = todayOrTomorrow(prefs.sleepStart, now)
                    if (overrideEnd > 0L && nextStart < overrideEnd) scheduledEnd(prefs, nextStart) else 0L
                }
                if (schedEnd > until) until = schedEnd
            }
        }
        return until.takeIf { it > now }
    }

    // "Sleeping until 05:00" while silenced, otherwise null
    fun skipNote(prefs: Prefs): String? =
        silentUntil(prefs)?.let { "Sleeping until ${clock(it)}" }

    // Status for the panel: in-sleep note, or the scheduled hours when that is on
    fun statusLine(prefs: Prefs): String? {
        skipNote(prefs)?.let { return it }
        if (!prefs.sleepEnabled) return null
        return "Sleep schedule ${normalize(prefs.sleepStart)}–${normalize(prefs.sleepEnd)}"
    }
}
