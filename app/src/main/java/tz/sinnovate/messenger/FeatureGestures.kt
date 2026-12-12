/*
 * File: FeatureGestures.kt
 * Purpose: The two ways to start "Suggest a feature" from any screen (A074).
 * What it does: - Shake: while "Shake to suggest a feature" is on and the screen is on, listens to the
 *                 accelerometer (gravity removed). Three jolts within 1.2 s (strength from Settings) = a shake.
 *                 SINNOGRAM then takes a screenshot of the screen in front (Accessibility, Android 11+), keeps it,
 *                 and opens Suggest a feature with it attached. If no screenshot can be taken, the screen opens
 *                 without one and says why. 5 s pause between shakes.
 *               - Phone screenshots: while "Offer my phone's screenshots" is on and photo access is allowed, watches
 *                 the photo library. A new screenshot (from the phone's own buttons or three-finger swipe) shows a
 *                 notification "Attach this screenshot to a feature request?"; tapping it opens Suggest a feature
 *                 with that picture. Nothing is attached or sent unless you tap.
 *               sync() is called by the notification-listener service when it starts and by Settings when a switch
 *               changes; stop() when the service ends.
 * Created: 2026-12-11 (A074)
 */
package tz.sinnovate.messenger

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import kotlin.math.sqrt

object FeatureGestures {
    private const val CHANNEL = "feature_requests"
    private const val NOTE_ID = 7401
    private val main = Handler(Looper.getMainLooper())

    private var app: Context? = null
    private var sensors: SensorManager? = null
    private var shakeListener: SensorEventListener? = null
    private var observer: ContentObserver? = null
    private var lastSeenShot = -1L
    @Volatile private var busy = false

    // [P001] Start or stop each watcher to match Settings
    fun sync(ctx: Context) {
        val c = ctx.applicationContext
        app = c
        val prefs = Prefs(c)
        if (prefs.frShake) startShake(c) else stopShake()
        if (prefs.frShotWatch && ImageUtil.access(c) == ImageUtil.Access.FULL) startShots(c) else stopShots(c)
    }

    fun stop(ctx: Context) {
        stopShake()
        stopShots(ctx.applicationContext)
    }

    // ---------------- shake ----------------

    private fun startShake(c: Context) {
        if (shakeListener != null) return
        val sm = c.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val linear = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val acc = linear ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val usesLinear = linear != null
        var peaks: List<Long> = emptyList()
        var lastPeak = 0L
        var lastShake = 0L
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val x = e.values[0]; val y = e.values[1]; val z = e.values[2]
                var g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
                if (!usesLinear) g = kotlin.math.abs(g - 1f)   // plain accelerometer includes gravity
                val now = System.currentTimeMillis()
                val th = FeatureRequests.shakeThreshold(Prefs(c).frShakeLevel)
                if (!FeatureRequests.isJolt(g, th, now, lastPeak)) return
                lastPeak = now
                val (kept, shake) = FeatureRequests.shakeStep(peaks, now, lastShake)
                peaks = kept
                if (shake) { lastShake = now; onShake(c) }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        if (sm.registerListener(l, acc, SensorManager.SENSOR_DELAY_UI)) {
            sensors = sm; shakeListener = l
        }
    }

    private fun stopShake() {
        shakeListener?.let { l -> try { sensors?.unregisterListener(l) } catch (_: Exception) { } }
        shakeListener = null; sensors = null
    }

    // [P002] A shake: screenshot first (so it shows the screen you were on), then open Suggest a feature
    private fun onShake(c: Context) {
        val pm = c.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) return
        if (busy || FeatureRequestActivity.isOpen) return
        if (Prefs(c).locked) return
        busy = true
        Thread {
            var note = ""
            var shotName: String? = null
            val id = FeatureRequests.newId()
            val a11y = WaAccessibilityService.instance
            if (a11y == null) note = "No screenshot: turn on SINNO accessibility to attach the screen automatically."
            else {
                val (b64, why) = a11y.screenshotBase64()
                if (b64 != null) {
                    shotName = FeatureRequests.keepShot(c, id, android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
                    if (shotName == null) note = "No screenshot: it could not be saved."
                } else note = "No screenshot: $why."
            }
            main.post {
                busy = false
                FeatureRequestActivity.openWith(c, id, shotName, null, note)
            }
        }.start()
    }

    // ---------------- phone screenshots ----------------

    private fun startShots(c: Context) {
        if (observer != null) return
        val o = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean, uri: Uri?) { checkNewest(c) }
        }
        try {
            c.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, o)
            observer = o
            lastSeenShot = newestId(c)?.first ?: -1L
        } catch (_: Exception) { observer = null }
    }

    private fun stopShots(c: Context) {
        observer?.let { o -> try { c.contentResolver.unregisterContentObserver(o) } catch (_: Exception) { } }
        observer = null
    }

    // The newest picture: (id, is it a screenshot, added within the last 20 s)
    private fun newestId(c: Context): Triple<Long, Boolean, Boolean>? {
        val cols = if (Build.VERSION.SDK_INT >= 29)
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.DATE_ADDED)
        else arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, "_data", MediaStore.Images.Media.DATE_ADDED)
        return try {
            c.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, null, null,
                MediaStore.Images.Media.DATE_ADDED + " DESC")?.use { cur ->
                if (!cur.moveToFirst()) return null
                val id = cur.getLong(0)
                val name = cur.getString(1)
                val path = cur.getString(2)
                val added = cur.getLong(3) * 1000L
                Triple(id, FeatureRequests.isScreenshotPath(path, name), System.currentTimeMillis() - added < 20_000L)
            }
        } catch (_: Exception) { null }
    }

    // [P003] A new screenshot appeared: offer it (once) in a notification
    private fun checkNewest(c: Context) {
        if (Prefs(c).locked) return
        val (id, isShot, fresh) = newestId(c) ?: return
        if (id == lastSeenShot) return
        lastSeenShot = id
        if (!isShot || !fresh) return
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
        notifyOffer(c, uri)
    }

    private fun notifyOffer(c: Context, uri: Uri) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Suggest a feature",
            NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Offers a new screenshot for a feature request" })
        val open = FeatureRequestActivity.intentWith(c, FeatureRequests.newId(), null, uri.toString(), "")
        val pi = PendingIntent.getActivity(c, NOTE_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = android.app.Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Attach this screenshot to a feature request?")
            .setContentText("Tap to describe the feature in SINNOGRAM")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setTimeoutAfter(120_000L)
            .build()
        try { nm.notify(NOTE_ID, n) } catch (_: SecurityException) { }
    }
}
