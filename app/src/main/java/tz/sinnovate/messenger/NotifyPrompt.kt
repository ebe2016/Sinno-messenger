/*
 * File: NotifyPrompt.kt
 * Purpose: Ask once, in-app, when SINNOGRAM cannot post a notification (A028).
 * What it does: If notifications are blocked (areNotificationsEnabled is false,
 *               POST_NOTIFICATIONS is denied on Android 13+, or a needed channel is
 *               off) and the app needs to post one — or the user just ran into the
 *               block — it shows "Allow notifications for SINNOGRAM?" with Yes / No.
 *               Yes requests the permission if it was never asked, otherwise it opens
 *               the system notification (or channel) settings. No dismisses and does
 *               not auto-nag again this session, and at most once per day, unless the
 *               user triggers an action that needs a notification. With no activity
 *               in front it does not post anything raw; it opens the app through a
 *               launch-allowed path when it can, or waits until the app is opened.
 *               On return, if notifications are now on, it shows "Notifications on ✓".
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast

object NotifyPrompt {

    const val REQ_POST_NOTIFICATIONS = 2801
    const val EXTRA_SHOW = "tz.sinnovate.messenger.SHOW_NOTIF_PROMPT"
    const val ENABLED_TOAST = "Notifications on ✓"
    const val DIALOG_TITLE = "Allow notifications for SINNOGRAM?"

    @Volatile private var declinedThisSession = false
    @Volatile private var autoShownThisSession = false
    @Volatile private var awaitingEnable = false
    @Volatile private var pending = false
    @Volatile private var pendingTriggered = false
    @Volatile private var pendingChannel: String? = null
    @Volatile private var showing = false
    @Volatile private var wasBlocked = false
    private val main = Handler(Looper.getMainLooper())

    fun notificationsOn(ctx: Context): Boolean {
        val nm = nm(ctx)
        if (!nm.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return false
        return true
    }

    fun channelBlocked(ctx: Context, channelId: String?): Boolean {
        if (!notificationsOn(ctx)) return true
        if (channelId.isNullOrBlank() || Build.VERSION.SDK_INT < 26) return false
        val ch = nm(ctx).getNotificationChannel(channelId) ?: return false
        return ch.importance == NotificationManager.IMPORTANCE_NONE
    }

    fun canPost(ctx: Context, channelId: String? = null): Boolean = !channelBlocked(ctx, channelId)

    // Returns true if a notification may be posted now. If not, shows the in-app
    // dialog (or queues it) and does not post anything raw from a service context.
    fun ensure(ctx: Context, channelId: String? = null, triggered: Boolean = false): Boolean {
        if (canPost(ctx, channelId)) {
            pending = false
            return true
        }
        wasBlocked = true
        prompt(ctx, channelId, triggered)
        return false
    }

    fun prompt(ctx: Context, channelId: String? = null, triggered: Boolean = false) {
        if (canPost(ctx, channelId)) return
        val act = App.top?.takeIf { !it.isFinishing }
        if (act != null) {
            if (!triggered && !shouldAutoPrompt(ctx)) return
            showDialog(act, channelId, triggered)
            return
        }
        pending = true
        pendingTriggered = triggered || pendingTriggered
        pendingChannel = channelId ?: pendingChannel
        if (triggered) launchForPrompt(ctx)
    }

    fun onResume(act: Activity) {
        if (act is LockPanelActivity) return
        val nowOn = notificationsOn(act)
        if (nowOn && (awaitingEnable || wasBlocked || pending)) {
            awaitingEnable = false
            pending = false
            wasBlocked = false
            Toast.makeText(act, ENABLED_TOAST, Toast.LENGTH_SHORT).show()
            return
        }
        if (nowOn) return
        val want = pending || act.intent?.getBooleanExtra(EXTRA_SHOW, false) == true
        if (want) {
            act.intent?.removeExtra(EXTRA_SHOW)
            val trig = pendingTriggered
            val ch = pendingChannel
            pending = false
            pendingTriggered = false
            if (trig || shouldAutoPrompt(act)) showDialog(act, ch, trig)
            return
        }
        if (shouldAutoPrompt(act) && wasBlocked) showDialog(act, pendingChannel, false)
    }

    fun openSettings(ctx: Context, channelId: String? = null) {
        if (channelId != null && channelOnlyBlocked(ctx, channelId)) openChannelSettings(ctx, channelId)
        else openAppNotificationSettings(ctx)
    }

    private fun shouldAutoPrompt(ctx: Context): Boolean {
        if (declinedThisSession || autoShownThisSession) return false
        val today = epochDay()
        return Prefs(ctx).notifPromptDay != today
    }

    private fun showDialog(act: Activity, channelId: String?, triggered: Boolean) {
        if (showing || act.isFinishing) return
        if (!triggered && !shouldAutoPrompt(act)) return
        showing = true
        if (!triggered) {
            autoShownThisSession = true
            Prefs(act).notifPromptDay = epochDay()
        }
        main.post {
            if (act.isFinishing) { showing = false; return@post }
            AlertDialog.Builder(act)
                .setTitle(DIALOG_TITLE)
                .setMessage("SINNOGRAM uses notifications for install progress, opening the app from the floating icon, and auto-reply status.")
                .setPositiveButton("Yes") { _, _ -> onYes(act, channelId) }
                .setNegativeButton("No") { _, _ -> onNo(act) }
                .setOnCancelListener { onNo(act) }
                .setOnDismissListener { showing = false }
                .show()
        }
    }

    // A033: Check setup's "Allow notifications" button runs the same Yes path as the dialog
    fun allow(act: Activity) = onYes(act, null)

    private fun onYes(act: Activity, channelId: String?) {
        awaitingEnable = true
        pending = false
        val prefs = Prefs(act)
        if (Build.VERSION.SDK_INT >= 33 &&
            act.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED &&
            !prefs.notifPermissionAsked) {
            prefs.notifPermissionAsked = true
            try {
                act.requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    REQ_POST_NOTIFICATIONS
                )
                return
            } catch (_: Exception) { }
        }
        openSettings(act, channelId)
    }

    private fun onNo(act: Activity) {
        declinedThisSession = true
        autoShownThisSession = true
        Prefs(act).notifPromptDay = epochDay()
        pending = false
        awaitingEnable = false
    }

    private fun launchForPrompt(ctx: Context) {
        try {
            val i = Intent(ctx, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                )
                .putExtra(EXTRA_SHOW, true)
            ctx.startActivity(i)
        } catch (_: Exception) {
            // Leave pending; the dialog is shown the next time a SINNOGRAM screen opens.
        }
    }

    private fun channelOnlyBlocked(ctx: Context, channelId: String): Boolean {
        if (!notificationsOn(ctx)) return false
        return channelBlocked(ctx, channelId)
    }

    private fun openChannelSettings(ctx: Context, channelId: String) {
        if (Build.VERSION.SDK_INT < 26) {
            openAppNotificationSettings(ctx)
            return
        }
        val flags = activityFlags(ctx)
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
                    .addFlags(flags)
            )
        } catch (_: Exception) {
            openAppNotificationSettings(ctx)
        }
    }

    private fun openAppNotificationSettings(ctx: Context) {
        val flags = activityFlags(ctx)
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    .addFlags(flags)
            )
            return
        } catch (_: Exception) { }
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:" + ctx.packageName))
                    .addFlags(flags)
            )
        } catch (_: Exception) { }
    }

    private fun activityFlags(ctx: Context): Int =
        if (ctx is Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK

    private fun nm(ctx: Context): NotificationManager =
        ctx.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun epochDay(nowMs: Long = System.currentTimeMillis()): Long {
        val tz = java.util.TimeZone.getDefault()
        return (nowMs + tz.getOffset(nowMs)) / 86_400_000L
    }
}
