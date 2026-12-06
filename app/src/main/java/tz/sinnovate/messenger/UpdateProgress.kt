/*
 * File: UpdateProgress.kt
 * Purpose: A visible, shared install/update progress indicator (A025, A027).
 * What it does: Any Install / Update / Update now tap immediately shows "Starting
 *               download…" (spinner + notification) and then % / MB, Verifying,
 *               and "Opening installer…". State lives in this singleton so an
 *               activity recreation or a move to the background cannot drop it;
 *               any screen that opens re-attaches. A short data-sync foreground
 *               service keeps the progress notification visible. Failures show a
 *               reason and Retry; backing out of the installer shows Cancelled.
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
    const val REQ_POST_NOTIFICATIONS = 2501

    enum class Phase { IDLE, STARTING, FETCHING, DOWNLOADING, VERIFYING, INSTALLING, INSTALLED, FAILED, CANCELLED }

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
        return p == Phase.STARTING || p == Phase.FETCHING || p == Phase.DOWNLOADING ||
            p == Phase.VERIFYING || p == Phase.INSTALLING
    }

    // start() may be called while we are already in STARTING/FETCHING (installLatest
    // sets that so the spinner appears at once). Do not treat that as a second run.
    private fun alreadyRunningDownload(): Boolean {
        val p = state.phase
        return p == Phase.DOWNLOADING || p == Phase.VERIFYING || p == Phase.INSTALLING
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var apkUrl: String = ""
    @Volatile var sessionId: Int = -1
    @Volatile private var appCtx: Context? = null
    @Volatile private var fetchInFlight = false
    private var callback: PackageInstaller.SessionCallback? = null

    fun bind(ctx: Context) { appCtx = ctx.applicationContext }

    fun addListener(l: () -> Unit) { if (l !in listeners) listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    // Paint immediately when already on the main thread so the spinner appears
    // within 100 ms of the tap, not after a posted frame.
    private fun fire() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listeners.forEach { runCatching { it.invoke() } }
        } else {
            main.post { listeners.forEach { runCatching { it.invoke() } } }
        }
    }

    fun mb(n: Long): String = if (n < 0) "?" else "%.1f".format(n / (1024.0 * 1024.0))

    fun line(s: State = state): String {
        val v = s.version
        return when (s.phase) {
            Phase.IDLE -> ""
            Phase.STARTING, Phase.FETCHING ->
                if (v.isBlank()) "Starting download…" else "Starting download… $v"
            Phase.DOWNLOADING -> {
                if (s.total > 0)
                    "Downloading $v… ${mb(s.done)} / ${mb(s.total)} MB (${(s.done * 100 / s.total).toInt()}%)"
                else
                    "Downloading $v… ${mb(s.done)} MB"
            }
            Phase.VERIFYING -> "Verifying…"
            Phase.INSTALLING -> "Opening installer… confirm Install when Android asks."
            Phase.INSTALLED -> "Installed ✓  Updated to $v"
            Phase.FAILED -> "Failed: ${s.error}"
            Phase.CANCELLED -> "Cancelled"
        }
    }

    // Returns a one-shot message when this process first notices a newer installed versionCode.
    fun justUpdatedMessage(ctx: Context): String? {
        bind(ctx)
        val prefs = Prefs(ctx)
        val now = AppVersion.installedCode(ctx)
        val seen = prefs.lastSeenVersionCode
        if (seen == 0) { prefs.lastSeenVersionCode = now; return null }
        if (now > seen) {
            val label = AppVersion.installedLabel(ctx)
            prefs.lastSeenVersionCode = now
            set(State(Phase.INSTALLED, label))
            persist(ctx)
            notify(ctx)
            fire()
            return "Updated to $label"
        }
        return null
    }

    fun reconcile(ctx: Context) {
        bind(ctx)
        justUpdatedMessage(ctx)
        notify(ctx)
        fire()
    }

    fun onPackageReplaced(ctx: Context) {
        bind(ctx)
        val label = AppVersion.installedLabel(ctx)
        Prefs(ctx).lastSeenVersionCode = AppVersion.installedCode(ctx)
        set(State(Phase.INSTALLED, label))
        persist(ctx)
        FloatingBubble.suppressUntil = 0L
        notify(ctx)
        fire()
    }

    fun requestNotifications(ctx: Context) {
        if (Build.VERSION.SDK_INT < 33) return
        val act = ctx as? Activity ?: return
        if (act.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            runCatching { act.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIFICATIONS) }
        }
    }

    // From any Install / Update button. Uses an Activity when one is given (permission + confirm).
    // The spinner and notification go up immediately, even when no Activity is on screen.
    fun installLatest(ctx: Context, known: Updater.Release? = null) {
        bind(ctx)
        if (alreadyRunningDownload()) return
        // A second tap while a fetch is already running is ignored. STARTING/FETCHING
        // alone must not return, so Settings coming to the front can continue the run
        // after a missing install-permission (the smoking-gun isBusy/start bug).
        if (fetchInFlight && known == null) return
        requestNotifications(ctx)
        val act = ctx as? Activity
        val version = known?.version ?: ""
        set(State(Phase.STARTING, version))
        persist(ctx)
        notify(ctx)
        fire()

        if (act != null && !Updater.canInstall(act)) {
            AlertDialog.Builder(act)
                .setTitle("Allow updates")
                .setMessage("Android needs your OK once. On the next screen turn on " +
                    "\"Allow from this source\", come back, and tap Install again.")
                .setPositiveButton("Open setting") { _, _ -> Updater.openInstallPermission(act) }
                .setNegativeButton("Cancel") { _, _ -> cancelled(); notify(act); fire() }
                .show()
            return
        }
        if (act == null && !Updater.canInstall(ctx)) {
            // Keep "Starting download…" visible and open Settings so the user can allow installs.
            SettingsActivity.launchInstall(ctx)
            return
        }
        val rel = known
        if (rel != null) {
            start(ctx, rel)
            return
        }
        set(State(Phase.FETCHING, version))
        persist(ctx)
        notify(ctx)
        fire()
        val app = ctx.applicationContext
        fetchInFlight = true
        io.execute {
            try {
                val got = Updater.fetchLatest()
                val mine = AppVersion.installedCode(app)
                if (AppVersion.code(got.version) <= mine) {
                    main.post {
                        set(State(Phase.FAILED, got.version, error = "You're already on ${Updater.installedVersion(app)}"))
                        persist(app); notify(app); fire()
                    }
                    return@execute
                }
                main.post { start(app, got) }
            } catch (e: Exception) {
                main.post {
                    failed(AutoReplyLog.scrub(e.message ?: "could not fetch the update"))
                    notify(app); fire()
                }
            } finally {
                fetchInFlight = false
            }
        }
    }

    fun retry(ctx: Context) {
        bind(ctx)
        if (alreadyRunningDownload()) return
        if (apkUrl.isNotBlank() && state.version.isNotBlank()) {
            val rel = Updater.Release(state.version, apkUrl, "")
            installLatest(ctx, rel)
        } else installLatest(ctx)
    }

    fun start(ctx: Context, rel: Updater.Release) {
        bind(ctx)
        // A027: do not bail out when installLatest already set STARTING/FETCHING (isBusy).
        if (alreadyRunningDownload()) return
        apkUrl = rel.apkUrl
        Prefs(ctx).updateApkUrl = rel.apkUrl
        set(State(Phase.DOWNLOADING, rel.version, 0, -1))
        persist(ctx)
        notify(ctx)
        fire()
        registerCallback(ctx)
        val app = ctx.applicationContext
        io.execute {
            try {
                Updater.downloadAndInstall(app, rel.apkUrl, rel.version) { done, total ->
                    main.post {
                        if (state.phase == Phase.DOWNLOADING || state.phase == Phase.FETCHING ||
                            state.phase == Phase.STARTING) {
                            set(State(Phase.DOWNLOADING, rel.version, done, total))
                            notify(app)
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
                main.post { failed(AutoReplyLog.scrub(e.message ?: "download failed")); notify(app); fire() }
            }
        }
    }

    fun verifying(version: String) { set(State(Phase.VERIFYING, version)); persist(); notify(); fire() }
    fun installing(version: String = state.version) {
        set(State(Phase.INSTALLING, version))
        persist()
        notify()
        fire()
    }
    fun installed(version: String = state.version) {
        set(State(Phase.INSTALLED, version))
        persist()
        FloatingBubble.suppressUntil = 0L
        notify()
        fire()
    }
    fun failed(reason: String) {
        set(state.copy(phase = Phase.FAILED, error = reason.ifBlank { "unknown error" }))
        persist()
        FloatingBubble.suppressUntil = 0L
        notify()
        fire()
    }
    fun cancelled() {
        set(state.copy(phase = Phase.CANCELLED, error = ""))
        persist()
        FloatingBubble.suppressUntil = 0L
        notify()
        fire()
    }

    fun handleInstallerStatus(ctx: Context, intent: Intent?): String? {
        bind(ctx)
        val msg = Updater.handleStatus(ctx, intent) ?: return null
        when {
            msg == "Update installed" -> installed()
            msg.contains("cancelled", ignoreCase = true) ||
                intent?.getIntExtra(PackageInstaller.EXTRA_STATUS, -999) ==
                PackageInstaller.STATUS_FAILURE_ABORTED -> cancelled()
            msg.startsWith("Update not installed") ->
                failed(msg.removePrefix("Update not installed").trim().trimStart(':', ' '))
        }
        notify(ctx)
        fire()
        return when (state.phase) {
            Phase.INSTALLED -> "Installed ✓  Updated to ${state.version}"
            Phase.CANCELLED -> "Cancelled"
            Phase.FAILED -> "Failed: ${state.error}"
            else -> msg
        }
    }

    // Attach a status block under an Install / Check button. Returns the status TextView.
    // Re-attaches automatically when the parent is put back on a window after a recreate.
    fun attachUi(ctx: Context, parent: LinearLayout, installBtn: Button? = null): TextView {
        bind(ctx)
        val pad = UiKit.space(ctx, 6)
        val status = UiKit.label(ctx, line(), 0.9f, true, UiKit.INK).apply {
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
            status.text = line(s)
            status.visibility = if (s.phase == Phase.IDLE && s.error.isEmpty()) View.GONE else View.VISIBLE
            status.setTextColor(when (s.phase) {
                Phase.FAILED -> UiKit.RED
                Phase.INSTALLED -> UiKit.GREEN
                Phase.CANCELLED -> UiKit.INK
                else -> UiKit.INK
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
                Phase.STARTING, Phase.FETCHING, Phase.VERIFYING, Phase.INSTALLING -> {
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
            override fun onViewAttachedToWindow(v: View) {
                addListener(l)
                paint()
            }
            override fun onViewDetachedFromWindow(v: View) { removeListener(l) }
        })
        InfoMode.mark(status, "update_progress")
        return status
    }

    fun notification(ctx: Context): Notification {
        bind(ctx)
        ensureChannel(ctx)
        val app = ctx.applicationContext
        val s = state
        val open = PendingIntent.getActivity(
            app, NOTIF_ID,
            Intent(app, SettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(SettingsActivity.EXTRA_SECTION, "updates"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(app, CHANNEL)
            .setSmallIcon(
                if (s.phase == Phase.INSTALLED) android.R.drawable.stat_sys_download_done
                else android.R.drawable.stat_sys_download
            )
            .setContentTitle(
                if (s.phase == Phase.INSTALLED) "SINNOGRAM ${s.version}"
                else "SINNOGRAM update ${s.version}".trim()
            )
            .setContentText(line(s).ifBlank { "Starting download…" })
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(isBusy)
            .setAutoCancel(!isBusy)
        when (s.phase) {
            Phase.DOWNLOADING -> {
                if (s.total > 0) b.setProgress(100, (s.done * 100 / s.total).toInt(), false)
                else b.setProgress(100, 0, true)
            }
            Phase.STARTING, Phase.FETCHING, Phase.VERIFYING, Phase.INSTALLING -> b.setProgress(100, 0, true)
            else -> b.setProgress(0, 0, false)
        }
        return b.build()
    }

    fun notify(ctx: Context? = appCtx) {
        val app = (ctx ?: appCtx)?.applicationContext ?: return
        bind(app)
        val s = state
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (s.phase == Phase.IDLE) {
            runCatching { app.stopService(Intent(app, UpdateInstallService::class.java)) }
            nm.cancel(NOTIF_ID)
            return
        }
        val denied = Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        // Always keep the foreground service up while busy so the status survives
        // even if POST_NOTIFICATIONS is not yet granted (the FGS notification is
        // still posted by startForeground on many devices).
        if (isBusy) {
            try {
                val i = Intent(app, UpdateInstallService::class.java)
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i)
                else app.startService(i)
            } catch (_: Exception) { }
        } else {
            runCatching { app.stopService(Intent(app, UpdateInstallService::class.java)) }
        }
        if (denied && !isBusy) return
        try {
            nm.notify(NOTIF_ID, notification(app))
        } catch (_: Exception) { }
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Install progress",
                NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Shows download and install progress for a SINNOGRAM update"
                setShowBadge(false)
            })
        }
    }

    private fun set(s: State) { state = s }
    private fun persist(ctx: Context? = appCtx) {
        val c = (ctx ?: appCtx)?.applicationContext ?: return
        val p = Prefs(c)
        p.updatePhase = state.phase.name
        p.updateTarget = state.version
        p.updateError = state.error
        if (apkUrl.isNotBlank()) p.updateApkUrl = apkUrl
    }

    private fun registerCallback(ctx: Context) {
        val installer = ctx.applicationContext.packageManager.packageInstaller
        callback?.let { runCatching { installer.unregisterSessionCallback(it) } }
        val app = ctx.applicationContext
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
                        installed()
                    } else if (state.phase == Phase.INSTALLING) {
                        cancelled()
                    }
                    notify(app)
                }
            }
        }
        callback = cb
        installer.registerSessionCallback(cb, main)
    }
}
