/*
 * File: Updater.kt
 * Purpose: Lets SINNO MESSENGER update itself from the public GitHub releases repo.
 * What it does: Reads the latest release of ebe2016/sinno-messenger-releases, compares its
 *               version (e.g. A018, or an older ver017) with the installed one, downloads the APK, and hands it
 *               to Android's installer. If Android has not yet allowed this app to install
 *               apps, it opens that exact permission screen first (one switch to turn on).
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Updater {

    const val RELEASES_API = "https://api.github.com/repos/ebe2016/sinno-messenger-releases/releases/latest"
    const val ACTION_INSTALL_STATUS = "tz.sinnovate.messenger.INSTALL_STATUS"

    // Latest release found online
    data class Release(val version: String, val apkUrl: String, val notes: String)

    // [P001] Version number from a tag: "A018" -> 18, "B001" -> 1000, old "ver017" -> 17 (0 if none)
    fun versionNumber(v: String): Int = AppVersion.code(v)

    // The installed version as shown to people (A017, A018, …), taken from Android's versionCode
    fun installedVersion(ctx: Context): String = AppVersion.installedLabel(ctx)

    // [P002] Ask GitHub for the latest release (call off the main thread)
    fun fetchLatest(): Release {
        val c = URL(RELEASES_API).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            val code = c.responseCode
            if (code == 404) throw IOException("No release published yet")
            if (code !in 200..299) throw IOException("GitHub answered HTTP $code")
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val assets = j.getJSONArray("assets")
            var url = ""
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) {
                    url = a.getString("browser_download_url"); break
                }
            }
            if (url.isEmpty()) throw IOException("Release has no APK file")
            return Release(j.getString("tag_name"), url, j.optString("body", ""))
        } finally {
            c.disconnect()
        }
    }

    // [P003] Has the user allowed this app to install updates?
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    // Opens the "Install unknown apps → Allow from this source" screen for this app only
    // (package:<this app>). A030: falls back to the general security settings if that
    // screen cannot be opened. Returns true if some screen opened.
    fun permissionIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))

    fun openInstallPermission(ctx: Context): Boolean {
        val i = permissionIntent(ctx)
        if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(i); return true } catch (_: Exception) { }
        val f = Intent(Settings.ACTION_SECURITY_SETTINGS)
        if (ctx !is Activity) f.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(f); true } catch (_: Exception) { false }
    }

    // [P004] Download the APK straight into an install session and commit it (call off the main thread)
    // onProgress(doneBytes, totalBytes) — total is -1 when the size is not known.
    fun downloadAndInstall(ctx: Context, apkUrl: String, version: String = "", onProgress: (Long, Long) -> Unit) {
        // A019: keep the floating icon out of the way while Android's installer is on screen
        FloatingBubble.suppressUntil = System.currentTimeMillis() + 3 * 60_000L
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        val sessionId = installer.createSession(params)
        UpdateProgress.sessionId = sessionId
        val session = installer.openSession(sessionId)
        try {
            val c = openFollowingRedirects(apkUrl)
            val total = c.contentLengthLong
            onProgress(0L, total)
            c.inputStream.use { input ->
                session.openWrite("update.apk", 0, if (total > 0) total else -1).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = -1L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val step = if (total > 0) done * 100 / total else done / (64 * 1024)
                        if (step != last) { last = step; onProgress(done, total) }
                    }
                    session.fsync(out)
                }
            }
            c.disconnect()
            UpdateProgress.verifying(version)

            // [P005] Android reports back to InstallStatusReceiver (works if Settings is not in front)
            val intent = Intent(ctx, InstallStatusReceiver::class.java)
                .setAction(ACTION_INSTALL_STATUS)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, sessionId, intent, flags)
            session.commit(pi.intentSender)
        } catch (e: Exception) {
            session.abandon()
            throw e
        } finally {
            session.close()
        }
    }

    // GitHub download links redirect to another host; follow them by hand
    private fun openFollowingRedirects(start: String): HttpURLConnection {
        var url = start
        repeat(5) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000
            c.readTimeout = 60000
            val code = c.responseCode
            if (code in 300..399) {
                url = c.getHeaderField("Location") ?: throw IOException("Bad redirect")
                c.disconnect()
            } else if (code in 200..299) {
                return c
            } else {
                c.disconnect()
                throw IOException("Download failed: HTTP $code")
            }
        }
        throw IOException("Too many redirects")
    }

    // [P006] Handle Android's answer after commit; returns a message to show, or null
    @Suppress("DEPRECATION")
    fun handleStatus(ctx: Context, intent: Intent?): String? {
        if (intent?.action != ACTION_INSTALL_STATUS) return null
        return when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                UpdateProgress.installing()
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(confirm)
                }
                null
            }
            PackageInstaller.STATUS_SUCCESS -> { FloatingBubble.suppressUntil = 0L; "Update installed" }
            PackageInstaller.STATUS_FAILURE_ABORTED -> { FloatingBubble.suppressUntil = 0L; "cancelled" }
            // A030: Google Play Protect / the system blocked it; UpdateProgress shows the guidance
            PackageInstaller.STATUS_FAILURE_BLOCKED -> { FloatingBubble.suppressUntil = 0L; "Update not installed (" + status + "): " +
                (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "blocked") }
            else -> { FloatingBubble.suppressUntil = 0L; "Update not installed (" + status + "): " +
                (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "cancelled") }
        }
    }
}
