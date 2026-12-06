/*
 * File: LockNotify.kt
 * Purpose: Lock-screen controls when the floating overlay cannot appear over the keyguard.
 * What it does: Posts or cancels an ongoing, VISIBILITY_PUBLIC notification whose text is only
 *               status (auto-reply, sleep, pause, waiting/officer counts — never customer names
 *               or message text). Tapping it opens LockPanelActivity over the lock screen.
 *               The actions are Pause AI 1h / Resume AI and Sleep 1h / Wake now.
 * Created: 2026-12-06 (ver015)
 */
package tz.sinnovate.messenger

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

object LockNotify {

    @Volatile private var lastKey = ""

    const val CHANNEL_ID = "sinno_lock"
    const val NOTIF_ID = 15

    const val ACTION_PAUSE = "tz.sinnovate.messenger.LOCK_PAUSE_1H"
    const val ACTION_RESUME = "tz.sinnovate.messenger.LOCK_RESUME"
    const val ACTION_SLEEP = "tz.sinnovate.messenger.LOCK_SLEEP_1H"
    const val ACTION_WAKE = "tz.sinnovate.messenger.LOCK_WAKE"

    fun canNotify(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun openNotificationSettings(ctx: Context) {
        val i = Intent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 26) {
            i.action = android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
            i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        } else {
            i.action = android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            i.data = android.net.Uri.parse("package:" + ctx.packageName)
        }
        try { ctx.startActivity(i) } catch (_: Exception) { }
    }

    // Public status only — no chat names and no message text
    fun publicStatus(ctx: Context): String {
        val prefs = Prefs(ctx)
        val store = ChatStore(ctx)
        val parts = mutableListOf<String>()
        val pauseUntil = prefs.pauseAllUntil
        val paused = pauseUntil > System.currentTimeMillis()
        parts.add(when {
            !prefs.enabled -> "Auto-reply off"
            paused -> "Paused until " + SleepSchedule.clock(pauseUntil, prefs)
            else -> "Auto-reply ON"
        })
        SleepSchedule.skipNote(prefs)?.let { parts.add(it) }
        val wait = store.waitingUnanswered().size
        val off = store.officerList().size
        if (wait > 0) parts.add("$wait waiting")
        if (off > 0) parts.add("$off for officer")
        return parts.joinToString(" · ")
    }

    fun sync(ctx: Context) {
        val app = ctx.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!Prefs(app).bubbleLockScreen) {
            lastKey = ""
            nm.cancel(NOTIF_ID)
            return
        }
        if (!canNotify(app)) return
        val key = publicStatus(app) + "|" + Prefs(app).pauseAllUntil + "|" + Prefs(app).sleepOverrideUntil
        if (key == lastKey) return
        lastKey = key
        ensureChannel(nm)
        try { nm.notify(NOTIF_ID, build(app)) } catch (_: Exception) { lastKey = "" }
    }

    fun cancel(ctx: Context) {
        val nm = ctx.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ID)
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < 26) return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Lock screen controls",
            NotificationManager.IMPORTANCE_LOW
        )
        ch.description = "Status and buttons on the lock screen. Never includes customer messages."
        ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        ch.setShowBadge(false)
        ch.enableVibration(false)
        ch.setSound(null, null)
        nm.createNotificationChannel(ch)
    }

    private fun build(ctx: Context): Notification {
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        val paused = prefs.pauseAllUntil > now
        val sleeping = SleepSchedule.overrideActive(prefs)
        val status = publicStatus(ctx)
        val open = PendingIntent.getActivity(
            ctx, 1,
            Intent(ctx, LockPanelActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("SINNO MESSENGER")
            .setContentText(status)
            .setStyle(Notification.BigTextStyle().bigText(status))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
            .setShowWhen(false)
        if (paused) {
            b.addAction(0, "Resume AI", broadcast(ctx, 2, ACTION_RESUME))
        } else {
            b.addAction(0, "Pause AI 1h", broadcast(ctx, 3, ACTION_PAUSE))
        }
        if (sleeping) {
            b.addAction(0, "Wake now", broadcast(ctx, 4, ACTION_WAKE))
        } else {
            b.addAction(0, "Sleep now", broadcast(ctx, 5, ACTION_SLEEP))
        }
        return b.build()
    }

    private fun broadcast(ctx: Context, req: Int, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, req,
            Intent(action).setClass(ctx, LockActionReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}
