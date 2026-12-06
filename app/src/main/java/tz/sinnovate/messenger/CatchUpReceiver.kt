/*
 * File: CatchUpReceiver.kt
 * Purpose: Wake the auto-reply catch-up when a deferred window (sleep, quiet, retry) ends (A023).
 */
package tz.sinnovate.messenger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CatchUpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WaListenerService.instance?.catchUpWaiting("scheduled")
    }

    companion object {
        const val ACTION = "tz.sinnovate.messenger.CATCH_UP"
    }
}
