/*
 * File: SleepSchedule.kt
 * Purpose: Overnight silence so the WhatsApp account looks inactive.
 * What it does: Uses the phone's local time and a start/end clock (default 00:30–05:00).
 *               During the window, automated replies, AI calls, typing delays and group-check
 *               runs stay off. Messages that arrive in the window are left as Waiting and are
 *               retried automatically when the window ends (A023). A window that starts later
 *               than it ends (e.g. 22:30–05:00) is treated as crossing midnight.
 *               ver017: clock times can be shown in 12-hour (with AM/PM) or 24-hour format.
 * Created: 2026-12-05 (ver010); default start 00:30 from ver011; Sleep now until… in ver013;
 *          12/24-hour time format in ver017
 */
package tz.sinnovate.messenger

import android.app.AlertDialog
import android.content.Context
import android.text.format.DateFormat
import android.view.WindowManager
import java.util.Calendar
import java.util.Locale

object SleepSchedule {

    const val DEFAULT_START = "00:30"
    const val DEFAULT_END = "05:00"
    const val OLD_DEFAULT_START = "00:00"

    // True when times should be shown in 24-hour form. Until the user picks, follow the phone.
    fun use24h(prefs: Prefs): Boolean = when (prefs.timeFormat) {
        "24h" -> true
        "12h" -> false
        else -> DateFormat.is24HourFormat(prefs.context)
    }

    // Minutes from midnight. Understands stored "HH:mm" and typed forms such as "6:29 pm".
    fun minutes(hhmm: String): Int = parseFlexible(hhmm) ?: 0

    // Stored / 24-hour "HH:mm" (always this shape in Prefs)
    fun format(mins: Int): String {
        val t = mins.coerceIn(0, 24 * 60 - 1)
        return "%02d:%02d".format(t / 60, t % 60)
    }

    fun normalize(hhmm: String): String = format(minutes(hhmm))

    // Clock time for the screen, using the user's (or phone's) 12/24-hour choice
    fun display(mins: Int, prefs: Prefs): String {
        val t = mins.coerceIn(0, 24 * 60 - 1)
        val h24 = t / 60
        val m = t % 60
        return if (use24h(prefs)) "%02d:%02d".format(h24, m)
        else {
            val h12 = when (h24 % 12) { 0 -> 12; else -> h24 % 12 }
            val ap = if (h24 < 12) "AM" else "PM"
            "$h12:%02d $ap".format(m)
        }
    }

    fun display(hhmm: String, prefs: Prefs): String = display(minutes(hhmm), prefs)

    fun clock(ms: Long, prefs: Prefs): String {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        return display(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), prefs)
    }

    // Date + clock for activity logs and reports, e.g. "6 Dec 6:29 AM" or "6 Dec 06:29"
    fun dateTime(ms: Long, prefs: Prefs): String {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        val day = java.text.SimpleDateFormat("d MMM", Locale.getDefault()).format(c.time)
        return day + " " + display(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), prefs)
    }

    fun dateTimeLong(ms: Long, prefs: Prefs): String {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        val day = java.text.SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(c.time)
        return day + " " + display(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), prefs)
    }

    // "6:29 pm", "18:29", "6:29PM", "06:29", "6:29 a.m." → minutes, or null if not a time
    fun parseFlexible(raw: String): Int? {
        val s = raw.trim().lowercase()
            .replace(".", "")
            .replace(" ", "")
            .replace("：", ":")
        val m = Regex("^(\\d{1,2}):(\\d{2})(am|pm)?$").find(s) ?: return null
        var h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        if (min !in 0..59) return null
        val ap = m.groupValues[3]
        if (ap.isNotEmpty()) {
            if (h !in 1..12) return null
            h = when {
                ap == "am" && h == 12 -> 0
                ap == "pm" && h == 12 -> 12
                ap == "pm" -> h + 12
                else -> h
            }
        } else if (h !in 0..23) return null
        return h * 60 + min
    }

    fun typeHint(prefs: Prefs): String =
        if (use24h(prefs)) "Or type a time, e.g. 06:29 or 6:29 PM"
        else "Or type a time, e.g. 6:29 AM or 18:29"

    fun typeError(prefs: Prefs): String =
        if (use24h(prefs)) "Type a time such as 06:29 or 6:29 PM"
        else "Type a time such as 6:29 AM or 18:29"

    // Length of a start→end window in minutes (midnight-crossing if end <= start, unless both 0-length equal)
    fun windowMinutes(start: Int, end: Int): Int {
        if (start == end) return 0
        return if (end > start) end - start else 24 * 60 - start + end
    }

    fun windowCrossesMidnight(start: Int, end: Int): Boolean = start != end && end <= start

    fun longWindowMessage(start: Int, end: Int, prefs: Prefs): String? {
        val len = windowMinutes(start, end)
        if (len <= 12 * 60) return null
        val h = len / 60
        val m = len % 60
        val x = if (m == 0) "$h h" else "$h h $m min"
        val endLabel = display(end, prefs) + if (windowCrossesMidnight(start, end)) " next day" else ""
        return "This window is $x long (${display(start, prefs)} → $endLabel). Save anyway?"
    }

    fun confirmLongWindow(
        ctx: Context, prefs: Prefs, start: Int, end: Int,
        overlay: Boolean = false, onSave: () -> Unit
    ) {
        val msg = longWindowMessage(start, end, prefs)
        if (msg == null) { onSave(); return }
        val dlg = AlertDialog.Builder(ctx)
            .setMessage(msg)
            .setPositiveButton("Save") { _, _ -> onSave() }
            .setNegativeButton("Change", null)
            .create()
        if (overlay) dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dlg.show()
    }

    fun showFormatChooser(ctx: Context, prefs: Prefs, overlay: Boolean = false, onPicked: () -> Unit) {
        val cur24 = use24h(prefs)
        val items = arrayOf(
            (if (!cur24) "●  " else "○  ") + "12-hour (6:29 AM)",
            (if (cur24) "●  " else "○  ") + "24-hour (06:29)"
        )
        val dlg = AlertDialog.Builder(ctx)
            .setTitle("Time format")
            .setItems(items) { _, which ->
                prefs.timeFormat = if (which == 1) "24h" else "12h"
                onPicked()
            }
            .setNegativeButton("Close", null)
            .create()
        if (overlay) dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dlg.show()
    }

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

    // A041: "quiet hours 10:00 PM–7:00 AM" so the status says which window is pausing replies
    // (Quiet hours are separate from the Sleep schedule and on by default, 22:00–07:00)
    fun quietLabel(prefs: Prefs, cal: Calendar = Calendar.getInstance()): String {
        val ws = prefs.effectiveQuiet()
        val day = QuietWindows.dayIndex(cal.get(Calendar.DAY_OF_WEEK))
        val min = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val w = QuietWindows.activeWindow(ws, day, min) ?: ws.firstOrNull() ?: return "quiet hours"
        if (w.start == 0 && w.end == QuietWindows.DAY_END) return "day off (working days only)"
        val e = if (w.end == QuietWindows.DAY_END) "24:00" else display(w.end, prefs)
        return "quiet hours ${display(w.start, prefs)}–$e"
    }

    // A053: quiet hours are one or more windows (plus "working days only"); replies are held while any is active
    fun inQuietHours(prefs: Prefs, cal: Calendar = Calendar.getInstance()): Boolean {
        val ws = prefs.effectiveQuiet()
        if (ws.isEmpty()) return false
        return QuietWindows.isQuiet(ws, QuietWindows.dayIndex(cal.get(Calendar.DAY_OF_WEEK)),
            cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE))
    }

    // Minutes (rounded down to the minute) from `now` until quiet hours turn on or off; null if never
    fun quietChangeAt(prefs: Prefs, now: Long = System.currentTimeMillis()): Long? {
        val ws = prefs.effectiveQuiet()
        val cal = Calendar.getInstance().also { it.timeInMillis = now }
        val k = QuietWindows.minutesUntilChange(ws, QuietWindows.dayIndex(cal.get(Calendar.DAY_OF_WEEK)),
            cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)) ?: return null
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis + k * 60_000L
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

    fun todayOrTomorrow(mins: Int, now: Long = System.currentTimeMillis()): Long =
        todayOrTomorrow(format(mins), now)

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

    // When quiet hours end (start of the end hour), or null if not in quiet hours
    fun quietEndAt(prefs: Prefs, now: Long = System.currentTimeMillis()): Long? {
        val cal = Calendar.getInstance().also { it.timeInMillis = now }
        if (!inQuietHours(prefs, cal)) return null
        return quietChangeAt(prefs, now)
    }

    // Soonest time auto-reply should run again after sleep, quiet hours or a pause-all
    fun nextCatchUpAt(prefs: Prefs, now: Long = System.currentTimeMillis()): Long? {
        val opts = mutableListOf<Long>()
        silentUntil(prefs, now)?.let { opts.add(it) }
        quietEndAt(prefs, now)?.let { opts.add(it) }
        if (prefs.pauseAllUntil > now) opts.add(prefs.pauseAllUntil)
        return opts.filter { it > now }.minOrNull()
    }

    // "Sleeping until 5:00 AM" (or 05:00) while silenced, otherwise null
    fun skipNote(prefs: Prefs): String? =
        silentUntil(prefs)?.let { "Sleeping until ${clock(it, prefs)}" }

    // Status for the panel: in-sleep note, or the scheduled hours when that is on
    fun statusLine(prefs: Prefs): String? {
        skipNote(prefs)?.let { return it }
        if (!prefs.sleepEnabled) return null
        return "Sleep schedule ${display(prefs.sleepStart, prefs)}–${display(prefs.sleepEnd, prefs)}"
    }

    fun startLabel(mins: Int, prefs: Prefs): String {
        val t = "Start  " + display(mins, prefs)
        return if (use24h(prefs)) "$t  (24-hour)" else t
    }

    fun endLabel(mins: Int, prefs: Prefs): String = "End  " + display(mins, prefs)

    fun untilChip(mins: Int, prefs: Prefs, tomorrow: Boolean = false): String {
        val t = display(mins, prefs)
        return if (tomorrow) "Until tomorrow $t" else "Until $t"
    }
}
