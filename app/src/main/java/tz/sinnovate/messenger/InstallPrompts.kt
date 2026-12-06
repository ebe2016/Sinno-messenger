/*
 * File: InstallPrompts.kt
 * Purpose: SINNOGRAM's own in-app cards for installing an update (A030).
 * What it does: (1) "Allow SINNOGRAM to install its updates?" with Accept / Not now,
 *               shown BEFORE Android's "Install unknown apps" screen opens. Accept sets
 *               the resume flag and opens SINNOGRAM's own "Allow from this source" switch;
 *               the install then continues by itself on return. (2) Google Play Protect
 *               guidance: shown just before the APK is handed to the installer (with
 *               "Don't show again"), and again, with Retry, when the installer reports
 *               STATUS_FAILURE_BLOCKED or a Play-Protect-looking failure.
 *               The cards show on the screen in front, as an overlay dialog when only the
 *               floating icon is running, or on the next app open as a last resort.
 *               Android does not let any app switch "Install unknown apps" on for itself
 *               and nothing here tries to skip Play Protect.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast

object InstallPrompts {

    const val PERM_TITLE = "Allow SINNOGRAM to install its updates?"
    const val PERM_BODY = "Android needs you to turn on \"Allow from this source\" for SINNOGRAM once. " +
        "Tap Accept, switch it on, then press Back — the update continues by itself."
    const val PERM_ACCEPT = "Accept"
    const val PERM_NOT_NOW = "Not now"
    const val PERM_HINT = "Turn on \"Allow from this source\", then press Back"

    const val PP_TITLE = "Google Play Protect"
    const val PP_MESSAGE = "If Google Play Protect says \"App blocked\" or \"Unsafe app\", tap More details, " +
        "then Install anyway (or Install without scanning). SINNOGRAM is safe; it is just not from the Play Store."
    const val PP_BLOCKED_SHORT = "Google Play Protect blocked the install. Tap More details, then Install anyway."
    const val PP_GOT_IT = "Got it"
    const val PP_DONT_SHOW = "Don't show again"
    const val PP_RETRY = "Retry"
    const val PP_CLOSE = "Close"

    const val EXTRA_SHOW = "tz.sinnovate.messenger.SHOW_INSTALL_PROMPT"
    const val WATCH_MS = 1000L

    private val main = Handler(Looper.getMainLooper())

    @Volatile private var permShowing = false
    @Volatile private var ppShowing = false
    @Volatile private var pendingPerm = false
    @Volatile private var pendingKnown: Updater.Release? = null
    @Volatile private var pendingBlocked = false
    @Volatile private var watching = false

    // Does this installer answer look like Google Play Protect stopped the install?
    fun looksLikePlayProtect(status: Int, message: String?): Boolean {
        if (status == PackageInstaller.STATUS_FAILURE_BLOCKED) return true
        val m = (message ?: "").lowercase()
        return m.contains("play protect") || m.contains("verify_apps") ||
            m.contains("verification_failure") || m.contains("blocked") || m.contains("unsafe")
    }

    // The card that comes before Android's own Settings screen. Every install entry
    // reaches it through UpdateProgress.installLatest (or its Open setting button).
    fun askPermission(ctx: Context, known: Updater.Release?) {
        if (permShowing) return
        permShowing = true
        val shown = present(ctx, { permShowing = false }) { c ->
            val app = c.applicationContext
            AlertDialog.Builder(c)
                .setTitle(PERM_TITLE)
                .setMessage(PERM_BODY)
                .setPositiveButton(PERM_ACCEPT) { _, _ -> permShowing = false; accept(c, known) }
                .setNegativeButton(PERM_NOT_NOW) { _, _ -> permShowing = false; UpdateProgress.declineInstallPermission(app) }
                .setOnCancelListener { permShowing = false; UpdateProgress.declineInstallPermission(app) }
                .setOnDismissListener { permShowing = false }
                .create()
        }
        if (!shown) {
            permShowing = false
            pendingPerm = true
            pendingKnown = known
            launchForPrompt(ctx)
        }
    }

    // Accept: set the resume flag and open SINNOGRAM's own unknown-sources switch.
    fun accept(ctx: Context, known: Updater.Release?) {
        pendingPerm = false
        pendingKnown = null
        UpdateProgress.acceptInstallPermission(ctx, known)
        runCatching { Toast.makeText(ctx.applicationContext, PERM_HINT, Toast.LENGTH_LONG).show() }
        // With only the floating icon running, Back may not land on a SINNOGRAM screen,
        // so also watch for the switch coming on.
        if (ctx !is Activity) watchForPermission(ctx.applicationContext)
    }

    private fun watchForPermission(app: Context) {
        if (watching) return
        watching = true
        val until = System.currentTimeMillis() + UpdateProgress.RESUME_INSTALL_MS
        val tick = object : Runnable {
            override fun run() {
                val flag = Prefs(app).resumeInstallWhenAllowed
                if (!flag || System.currentTimeMillis() > until) { watching = false; return }
                if (Updater.canInstall(app)) {
                    watching = false
                    UpdateProgress.resumeIfAllowed(app)
                    return
                }
                main.postDelayed(this, WATCH_MS)
            }
        }
        main.postDelayed(tick, WATCH_MS)
    }

    // Play Protect tip, right before the APK is handed to Android's installer.
    fun showTipBeforeInstall(ctx: Context) {
        if (Prefs(ctx).playProtectTipHidden) return
        if (ppShowing) return
        ppShowing = true
        present(ctx, { ppShowing = false }) { c ->
            AlertDialog.Builder(c)
                .setTitle(PP_TITLE)
                .setMessage(PP_MESSAGE)
                .setPositiveButton(PP_GOT_IT, null)
                .setNeutralButton(PP_DONT_SHOW) { _, _ -> Prefs(c).playProtectTipHidden = true }
                .setOnDismissListener { ppShowing = false }
                .create()
        }.also { if (!it) ppShowing = false }
    }

    // The installer said Play Protect blocked it: same guidance with a Retry button.
    fun showBlocked(ctx: Context) {
        ppShowing = true
        val shown = present(ctx, { ppShowing = false }) { c ->
            val app = c.applicationContext
            AlertDialog.Builder(c)
                .setTitle(PP_TITLE)
                .setMessage(PP_MESSAGE)
                .setPositiveButton(PP_RETRY) { _, _ -> UpdateProgress.retry(app) }
                .setNegativeButton(PP_CLOSE, null)
                .setOnDismissListener { ppShowing = false }
                .create()
        }
        if (!shown) { ppShowing = false; pendingBlocked = true }
    }

    // Called when a SINNOGRAM screen comes to the front: show anything that had no screen.
    fun onResume(act: Activity) {
        if (pendingPerm && !permShowing) {
            val k = pendingKnown
            pendingPerm = false
            pendingKnown = null
            askPermission(act, k)
        }
        if (pendingBlocked) {
            pendingBlocked = false
            showBlocked(act)
        }
    }

    // Show on the screen in front; else as an overlay dialog (floating icon only); else false.
    private fun present(ctx: Context, onFail: () -> Unit, build: (Context) -> AlertDialog): Boolean {
        val act = (ctx as? Activity)?.takeIf { !it.isFinishing }
            ?: App.top?.takeIf { !it.isFinishing }
        if (act != null) {
            main.post {
                if (act.isFinishing) onFail()
                else runCatching { build(act).show() }.onFailure { onFail() }
            }
            return true
        }
        val app = ctx.applicationContext
        if (FloatingBubble.canOverlay(app)) {
            main.post {
                runCatching {
                    val d = build(app)
                    d.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                    d.show()
                }.onFailure { onFail() }
            }
            return true
        }
        return false
    }

    private fun launchForPrompt(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    )
                    .putExtra(EXTRA_SHOW, true)
            )
        } catch (_: Exception) {
            // shown the next time a SINNOGRAM screen opens
        }
    }
}
