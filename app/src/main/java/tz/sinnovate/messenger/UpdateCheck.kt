/*
 * File: UpdateCheck.kt
 * Purpose: Automatic "is there a newer SINNO MESSENGER?" check.
 * What it does: When the update setting is Automatic (the default) it asks the public releases list
 *               on app start and when the floating icon starts (at most once every 10 minutes).
 *               If a newer release exists it remembers it, shows a quiet notification and lets the
 *               panel / home screen show an Install banner. It never blocks anything and never
 *               installs by itself. In Manual mode nothing runs until the user taps Check for update.
 * Created: 2026-12-06 (A018)
 */
package tz.sinnovate.messenger

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.concurrent.Executors

object UpdateCheck {

    const val CHANNEL_ID = "sinno_update"
    const val NOTIF_ID = 18

    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var running = false

    // Quietly look for an update (does nothing in Manual mode). onDone runs on a background thread.
    fun auto(ctx: Context, onDone: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        if (prefs.updateCheck != "auto") return
        val now = System.currentTimeMillis()
        if (running || now - prefs.lastAutoCheck < 10 * 60_000L) return
        running = true
        prefs.lastAutoCheck = now
        io.execute {
            try {
                check(app, notify = true)
            } catch (_: Exception) {
                // offline or GitHub busy: try again next start
            } finally {
                running = false
                onDone?.invoke()
            }
        }
    }

    // Ask now (call off the main thread). Returns the newer release, or null if up to date.
    fun check(ctx: Context, notify: Boolean): Updater.Release? {
        val prefs = Prefs(ctx)
        val rel = Updater.fetchLatest()
        val newer = AppVersion.code(rel.version) > AppVersion.installedCode(ctx)
        prefs.updateFoundTag = if (newer) rel.version else ""
        prefs.updateFoundNotes = if (newer) rel.notes else ""
        if (!newer) return null
        if (notify && prefs.updateDismissed != rel.version && prefs.updateNotified != rel.version) {
            prefs.updateNotified = rel.version
            notifyUpdate(ctx, rel.version)
        }
        return rel
    }

    // The newer version the last check found, unless the user said Later to exactly that one
    fun pending(ctx: Context): String? {
        val prefs = Prefs(ctx)
        val tag = prefs.updateFoundTag
        if (tag.isEmpty()) return null
        if (AppVersion.code(tag) <= AppVersion.installedCode(ctx)) return null
        if (prefs.updateDismissed == tag) return null
        return tag
    }

    fun later(ctx: Context) {
        val prefs = Prefs(ctx)
        prefs.updateDismissed = prefs.updateFoundTag
        (ctx.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
        WaListenerService.instance?.refreshUpdateUi()
    }

    private fun notifyUpdate(ctx: Context, tag: String) {
        if (!NotifyPrompt.ensure(ctx, CHANNEL_ID, triggered = ctx is android.app.Activity)) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT)
            ch.description = "Tells you when a newer SINNOGRAM is ready to install."
            nm.createNotificationChannel(ch)
        }
        val open = PendingIntent.getActivity(
            ctx, NOTIF_ID,
            Intent(ctx, SettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(SettingsActivity.EXTRA_START_INSTALL, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("SINNOGRAM update $tag")
            .setContentText("A new version is ready. Tap to install.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        nm.notify(NOTIF_ID, n)
    }
}
