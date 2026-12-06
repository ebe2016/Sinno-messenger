/*
 * File: UpdateProgress.kt
 * Purpose: A visible, shared install/update progress indicator (A025).
 * What it does: When you tap Install / Update / Update now, a status line and bar appear
 *               next to the button and in a notification, and stay until the install finishes
 *               or fails. Download shows a determinate bar with % and MB (or an indeterminate
 *               bar if the size is unknown), then "Verifying…", then "Installing…" with a
 *               spinner while Android's installer is on screen. After a successful install
 *               the next launch shows "Updated to A0xx". Failures show a reason and Retry;
 *               backing out of the installer shows "Cancelled". The Install button is disabled
 *               while a run is in progress so it cannot be double-tapped.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

object UpdateProgress {

    const val CHANNEL = "install_progress"
    const val NOTIF_ID = 2501

    enum class Phase { IDLE, FETCHING, DOWNLOADING, VERIFYING, INSTALLING, INSTALLED, FAILED, CANCELLED }

    data class State(
        val phase: Phase = Phase.IDLE,
        val version: String = "",
        val done: Long = 0L,
        val total: Long = -1L,
        val error: String = ""
    )

    @Volatile var state: State = State()
        private set

    val isBusy: Boolean get() {
        val p = state.phase
        return p == Phase.FETCHING || p == Phase.DOWNLOADING || p == Phase.VERIFYING || p == Phase.INSTALLING
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var apkUrl: String = ""
    @Volatile var sessionId: Int = -1
    private var callback: PackageInstaller.SessionCallback? = null

    fun addListener(l: () -> Unit) { if (l !in listeners) listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private fun fire() { main.post { listeners.forEach { runCatching { it.invoke() } } } }

    fun mb(n: Long): String = if (n < 0) "?" else "%.1f".format(n / (1024.0 * 1024.0))

    fun line(s: State = state): String {
        val v = s.version
        return when (s.phase) {
            Phase.IDLE -> ""
            Phase.FETCHING -> "Getting the update…"
            Phase.DOWNLOADING -> {
                if (s.total > 0)
                    "Downloading $v… ${mb(s.done)} / ${mb(s.total)} MB (${(s.done * 100 / s.total).toInt()}%)"
                else
                    "Downloading $v… ${mb(s.done)} MB"
            }
            Phase.VERIFYING -> "Verifying…"
            Phase.INSTALLING -> "Installing… confirm Install when Android asks."
            Phase.INSTALLED -> "Installed ✓  Updated to $v"
            Phase.FAILED -> "Failed: ${s.error}"
            Phase.CANCELLED -> "Cancelled"
        }
    }

    // Returns a one-shot message when this process first notices a newer installed versionCode.
    fun justUpdatedMessage(ctx: Context): String? {
        val prefs = Prefs(ctx)
        val now = AppVersion.installedCode(ctx)
        val seen = prefs.lastSeenVersionCode
        if (seen == 0) { prefs.lastSeenVersionCode = now; return null }
        if (now > seen) {
            val label = AppVersion.installedLabel(ctx)
            prefs.lastSeenVersionCode = now
            set(State(Phase.INSTALLED, label))
            prefs.updatePhase = Phase.INSTALLED.name
            prefs.updateTarget = label
            notify(ctx)
            fire()
            return "Updated to $label"
        }
        return null
    }

    fun reconcile(ctx: Context) {
        justUpdatedMessage(ctx)
        // Do not treat a committed session as cancelled: after commit the system installer
        // is in front and mySessions may already be empty. sessionId stays set in this process.
        notify(ctx)
    }

    fun onPackageReplaced(ctx: Context) {
        val label = AppVersion.installedLabel(ctx)
        Prefs(ctx).lastSeenVersionCode = AppVersion.installedCode(ctx)
        set(State(Phase.INSTALLED, label))
        persist(ctx)
        FloatingBubble.suppressUntil = 0L
        notify(ctx)
    }

    // From any Install / Update button. Uses an Activity when one is given (permission + confirm).
    fun installLatest(ctx: Context, known: Updater.Release? = null) {
        if (isBusy) return
        val act = ctx as? Activity
        if (act != null && !Updater.canInstall(act)) {
            AlertDialog.Builder(act)
                .setTitle("Allow updates")
                .setMessage("Android needs your OK once. On the next screen turn on " +
                    "\"Allow from this source\", come back, and tap Install again.")
                .setPositiveButton("Open setting") { _, _ -> Updater.openInstallPermission(act) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (act == null) {
            SettingsActivity.launchInstall(ctx)
            return
        }
        val rel = known
        if (rel != null) {
            start(act, rel)
            return
        }
        set(State(Phase.FETCHING))
        persist(act)
        notify(act)
        fire()
        io.execute {
            try {
                val got = Updater.fetchLatest()
                val mine = AppVersion.installedCode(act)
                if (AppVersion.code(got.version) <= mine) {
                    main.post {
                        set(State(Phase.FAILED, got.version, error = "You're already on ${Updater.installedVersion(act)}"))
                        persist(act); notify(act); fire()
                    }
                    return@execute
                }
                main.post { start(act, got) }
            } catch (e: Exception) {
                main.post {
                    failed(AutoReplyLog.scrub(e.message ?: "could not fetch the update"))
                    notify(act); fire()
                }
            }
        }
    }

    fun retry(ctx: Context) {
        if (isBusy) return
        if (apkUrl.isNotBlank() && state.version.isNotBlank()) {
            val rel = Updater.Release(state.version, apkUrl, "")
            installLatest(ctx, rel)
        } else installLatest(ctx)
    }

    fun start(ctx: Context, rel: Updater.Release) {
        if (isBusy) return
        apkUrl = rel.apkUrl
        Prefs(ctx).updateApkUrl = rel.apkUrl
        set(State(Phase.DOWNLOADING, rel.version, 0, -1))
        persist(ctx)
        notify(ctx)
        fire()
        registerCallback(ctx)
        io.execute {
            try {
                Updater.downloadAndInstall(ctx, rel.apkUrl, rel.version) { done, total ->
                    main.post {
                        if (state.phase == Phase.DOWNLOADING || state.phase == Phase.FETCHING) {
                            set(State(Phase.DOWNLOADING, rel.version, done, total))
                            notify(ctx)
                            fire()
                        }
                    }
                }
                main.post {
                    if (state.phase == Phase.DOWNLOADING || state.phase == Phase.VERIFYING) {
                        installing(rel.version)
                    }
                }
            } catch (e: Exception) {
                main.post { failed(AutoReplyLog.scrub(e.message ?: "download failed")); notify(ctx); fire() }
            }
        }
    }

    fun verifying(version: String) { set(State(Phase.VERIFYING, version)); fire() }
    fun installing(version: String = state.version) {
        set(State(Phase.INSTALLING, version))
        persist(null)
        fire()
    }
    fun installed(version: String = state.version) {
        set(State(Phase.INSTALLED, version))
        persist(null)
        FloatingBubble.suppressUntil = 0L
        fire()
    }
    fun failed(reason: String) {
        set(state.copy(phase = Phase.FAILED, error = reason.ifBlank { "unknown error" }))
        persist(null)
        FloatingBubble.suppressUntil = 0L
        fire()
    }
    fun cancelled() {
        set(state.copy(phase = Phase.CANCELLED, error = ""))
        persist(null)
        FloatingBubble.suppressUntil = 0L
        fire()
    }

    fun handleInstallerStatus(act: Activity, intent: Intent?): String? {
        val msg = Updater.handleStatus(act, intent) ?: return null
        // handleStatus already started the confirm screen for PENDING_USER_ACTION (returns null)
        when {
            msg == "Update installed" -> installed()
            msg.contains("cancelled", ignoreCase = true) ||
                intent?.getIntExtra(PackageInstaller.EXTRA_STATUS, -999) ==
                PackageInstaller.STATUS_FAILURE_ABORTED -> cancelled()
            msg.startsWith("Update not installed") -> failed(msg.removePrefix("Update not installed").trim().trimStart(':', ' '))
        }
        notify(act)
        fire()
        return when (state.phase) {
            Phase.INSTALLED -> "Installed ✓  Updated to ${state.version}"
            Phase.CANCELLED -> "Cancelled"
            Phase.FAILED -> "Failed: ${state.error}"
            else -> msg
        }
    }

    // Attach a status block under an Install / Check button. Returns the status TextView.
    fun attachUi(ctx: Context, parent: LinearLayout, installBtn: Button? = null): TextView {
        val pad = UiKit.space(ctx, 6)
        val status = UiKit.label(ctx, line(), 0.9f, false, UiKit.MUTED).apply {
            tag = "update_progress_line"
        }
        val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            tag = "update_progress_bar"
            max = 100
            isIndeterminate = false
            visibility = View.GONE
        }
        val spin = ProgressBar(ctx).apply {
            tag = "update_progress_spin"
            isIndeterminate = true
            visibility = View.GONE
            val d = UiKit.dp(ctx, 28)
            layoutParams = LinearLayout.LayoutParams(d, d).apply { topMargin = pad }
        }
        val retry = UiKit.button(ctx, "Retry", primary = true) { retry(ctx) }.apply {
            tag = "update_progress_retry"
            visibility = View.GONE
        }
        parent.addView(status)
        parent.addView(bar)
        parent.addView(spin)
        parent.addView(retry)
        fun paint() {
            val s = state
            status.text = line(s).ifBlank { status.tag?.toString()?.let { "" } ?: "" }
            status.visibility = if (s.phase == Phase.IDLE && s.error.isEmpty()) View.GONE else View.VISIBLE
            status.setTextColor(when (s.phase) {
                Phase.FAILED -> UiKit.RED
                Phase.INSTALLED -> UiKit.GREEN
                else -> UiKit.MUTED
            })
            when (s.phase) {
                Phase.DOWNLOADING -> {
                    bar.visibility = View.VISIBLE
                    if (s.total > 0) {
                        bar.isIndeterminate = false
                        bar.progress = (s.done * 100 / s.total).toInt().coerceIn(0, 100)
                    } else {
                        bar.isIndeterminate = true
                    }
                    spin.visibility = View.GONE
                    retry.visibility = View.GONE
                }
                Phase.FETCHING, Phase.VERIFYING, Phase.INSTALLING -> {
                    bar.visibility = View.GONE
                    spin.visibility = View.VISIBLE
                    retry.visibility = View.GONE
                }
                Phase.FAILED, Phase.CANCELLED -> {
                    bar.visibility = View.GONE
                    spin.visibility = View.GONE
                    retry.visibility = View.VISIBLE
                }
                else -> {
                    bar.visibility = View.GONE
                    spin.visibility = View.GONE
                    retry.visibility = View.GONE
                }
            }
            installBtn?.isEnabled = !isBusy
            installBtn?.alpha = if (isBusy) 0.5f else 1f
        }
        paint()
        val l = { paint() }
        addListener(l)
        parent.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { removeListener(l) }
        })
        InfoMode.mark(status, "update_progress")
        return status
    }

    fun notify(ctx: Context) {
        val app = ctx.applicationContext
        val s = state
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (s.phase == Phase.IDLE) { nm.cancel(NOTIF_ID); return }
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        try {
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Install progress",
                    NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Shows download and install progress for a SINNOGRAM update"
                    setShowBadge(false)
                })
            }
            val open = PendingIntent.getActivity(
                app, NOTIF_ID,
                Intent(app, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(SettingsActivity.EXTRA_SECTION, "updates"),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val b = Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(
                    if (s.phase == Phase.INSTALLED) "SINNOGRAM ${s.version}"
                    else "SINNOGRAM update ${s.version}".trim()
                )
                .setContentText(line(s))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(isBusy)
                .setAutoCancel(!isBusy)
            when (s.phase) {
                Phase.DOWNLOADING -> {
                    if (s.total > 0) b.setProgress(100, (s.done * 100 / s.total).toInt(), false)
                    else b.setProgress(100, 0, true)
                }
                Phase.FETCHING, Phase.VERIFYING, Phase.INSTALLING -> b.setProgress(100, 0, true)
                else -> b.setProgress(0, 0, false)
            }
            if (s.phase == Phase.INSTALLED)
                b.setSmallIcon(android.R.drawable.stat_sys_download_done)
            nm.notify(NOTIF_ID, b.build())
        } catch (_: Exception) { }
    }

    private fun set(s: State) { state = s }
    private fun persist(ctx: Context?) {
        val c = ctx ?: return
        val p = Prefs(c)
        p.updatePhase = state.phase.name
        p.updateTarget = state.version
        p.updateError = state.error
        if (apkUrl.isNotBlank()) p.updateApkUrl = apkUrl
    }

    private fun registerCallback(ctx: Context) {
        val installer = ctx.applicationContext.packageManager.packageInstaller
        callback?.let { runCatching { installer.unregisterSessionCallback(it) } }
        val cb = object : PackageInstaller.SessionCallback() {
            override fun onCreated(id: Int) {}
            override fun onBadgingChanged(id: Int) {}
            override fun onActiveChanged(id: Int, active: Boolean) {}
            override fun onProgressChanged(id: Int, progress: Float) {
                if (sessionId >= 0 && id != sessionId) return
                if (state.phase == Phase.INSTALLING || state.phase == Phase.VERIFYING) fire()
            }
            override fun onFinished(id: Int, success: Boolean) {
                if (sessionId >= 0 && id != sessionId) return
                main.post {
                    if (success) {
                        // The process may already be restarting; still record success.
                        installed()
                        notify(ctx)
                    } else if (state.phase == Phase.INSTALLING) {
                        cancelled()
                        notify(ctx)
                    }
                }
            }
        }
        callback = cb
        installer.registerSessionCallback(cb, main)
    }
}
