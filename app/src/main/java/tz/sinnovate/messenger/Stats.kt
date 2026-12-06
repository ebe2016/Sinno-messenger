/*
 * File: Stats.kt
 * Purpose: Small daily counters for "Daily stats" (replies sent, messages received, chats answered).
 * What it does: ChatStore.log() calls note() for every incoming (IN) and sent (OUT) line. Counters
 *               are kept per calendar day on this phone for 30 days. Nothing is sent anywhere.
 * Created: 2026-12-06 (A018)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Stats {

    data class Day(val replies: Int, val incoming: Int, val chatsAnswered: Int)

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("sinno_stats", Context.MODE_PRIVATE)

    private fun dayKey(ms: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(ms))

    private fun keyDaysAgo(n: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, -n)
        return dayKey(c.timeInMillis)
    }

    @Synchronized
    fun note(ctx: Context, kind: String, chat: String) {
        val s = sp(ctx)
        val d = dayKey(System.currentTimeMillis())
        val e = s.edit()
        when (kind) {
            "OUT" -> {
                e.putInt("out_$d", s.getInt("out_$d", 0) + 1)
                val set = HashSet(s.getStringSet("chats_$d", emptySet()) ?: emptySet())
                set.add(chat)
                e.putStringSet("chats_$d", set)
            }
            "IN" -> e.putInt("in_$d", s.getInt("in_$d", 0) + 1)
            else -> return
        }
        val oldest = keyDaysAgo(30)
        s.all.keys.forEach { k ->
            val day = k.substringAfter('_', "")
            if (day.length == 8 && day < oldest) e.remove(k)
        }
        e.apply()
    }

    fun day(ctx: Context, daysAgo: Int): Day {
        val s = sp(ctx)
        val d = keyDaysAgo(daysAgo)
        return Day(
            s.getInt("out_$d", 0),
            s.getInt("in_$d", 0),
            s.getStringSet("chats_$d", emptySet())?.size ?: 0
        )
    }

    fun repliesLast7Days(ctx: Context): Int = (0..6).sumOf { day(ctx, it).replies }
}
