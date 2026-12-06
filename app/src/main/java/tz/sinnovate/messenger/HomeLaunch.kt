/*
 * File: HomeLaunch.kt
 * Purpose: Open SINNOGRAM's main screen from the floating icon, reliably (A024).
 * What it does: Fires a PendingIntent for MainActivity (the same launcher intent as the app icon)
 *               with background-activity-start allowed on Android 14+. If the main screen has not
 *               come to the front about a second later (some phones, e.g. One UI, silently refuse
 *               a start from an overlay), it posts a high-priority "Tap to open SINNOGRAM"
 *               notification carrying the same PendingIntent. Failures are shown on screen.
 */
package tz.sinnovate.messenger

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast

object HomeLaunch {
    private const val CHANNEL = "open_home"
    private const val NOTIF_ID = 2401
    private const val REQ = 2401
    private const val CHECK_AFTER_MS = 1100L

    private val main = Handler(Looper.getMainLooper())

    // A026: true while a full-screen open has been requested but no activity has resumed yet
    @Volatile private var launchingUntil = 0L
    fun isLaunching(): Boolean = System.currentTimeMillis() < launchingUntil
    fun markLaunching() { launchingUntil = System.currentTimeMillis() + 1_500L }
    fun markLaunched() { launchingUntil = 0L }

    // The launcher intent: MAIN + LAUNCHER so Android reuses the running task like the app icon
    fun homeIntent(ctx: Context): Intent =
        Intent(ctx, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )

    fun pendingIntent(ctx: Context): PendingIntent =
        PendingIntent.getActivity(
            ctx.applicationContext, REQ, homeIntent(ctx),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    // Call from the tap. Returns false only when nothing could even be attempted.
    fun open(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val startedAt = System.currentTimeMillis()
        markLaunching()
        val pi = pendingIntent(app)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val opts = ActivityOptions.makeBasic()
                opts.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(app, 0, null, null, null, null, opts.toBundle())
            } else {
                pi.send()
            }
        } catch (e: Exception) {
            val why = AutoReplyLog.scrub(e.message ?: e.javaClass.simpleName)
            toast(app, "Could not open SINNOGRAM ($why). Tap the notification to open it.")
            launchingUntil = 0L
            postTapToOpen(app, pi)
            return false
        }
        // Did the main screen really come forward? If not, give the user a tap they can trust.
        main.postDelayed({
            if (MainActivity.lastShownAt < startedAt) {
                toast(app, "Android blocked opening SINNOGRAM from the icon. Tap the notification to open it.")
                postTapToOpen(app, pi)
            }
        }, CHECK_AFTER_MS)
        return true
    }

    private fun toast(ctx: Context, s: String) {
        main.post { Toast.makeText(ctx, s, Toast.LENGTH_LONG).show() }
    }

    private fun canNotify(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun postTapToOpen(ctx: Context, pi: PendingIntent) {
        if (!canNotify(ctx)) {
            toast(ctx, "Allow notifications for SINNOGRAM so the icon can always open the app.")
            return
        }
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Open SINNOGRAM",
                    NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Shown when Android blocks the floating icon from opening the app"
                    setShowBadge(false)
                })
            }
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Tap to open SINNOGRAM")
                .setContentText("Android would not open the app from the floating icon.")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .build()
            nm.notify(NOTIF_ID, n)
        } catch (_: Exception) { }
    }

    fun clearNotification(ctx: Context) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
        } catch (_: Exception) { }
    }
}
