/*
 * File: LockActionReceiver.kt
 * Purpose: Handles Pause / Resume / Sleep / Wake taps on the lock-screen notification.
 * What it does: Updates only the one-off pause or sleep prefs (never the regular schedule)
 *               and refreshes the notification. No customer text is read or shown.
 * Created: 2026-12-06 (ver015)
 */
package tz.sinnovate.messenger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class LockActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val prefs = Prefs(ctx)
        when (action) {
            LockNotify.ACTION_PAUSE -> prefs.pauseAllUntil = System.currentTimeMillis() + 3_600_000L
            LockNotify.ACTION_RESUME -> prefs.pauseAllUntil = 0L
            LockNotify.ACTION_SLEEP -> prefs.sleepOverrideUntil = SleepSchedule.plusHours(1)
            LockNotify.ACTION_WAKE -> prefs.sleepOverrideUntil = 0L
            else -> return
        }
        LockNotify.sync(ctx)
    }
}
