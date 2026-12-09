/*
 * File: MainActivity.kt
 * Purpose: Launcher screen of SINNOGRAM (A022).
 * What it does: Opens a full-screen copy of the floating panel (same title bar, tabs and
 *               quick actions, built by FloatingBubble). The old home cards now live in
 *               Settings (the gear). If the floating icon is closed, a compact strip offers
 *               to open it; the launcher long-press shortcut does the same.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

class MainActivity : Activity() {

    companion object {
        // Set when the main screen comes to the front (HomeLaunch checks it after a floating-icon tap)
        @Volatile var lastShownAt = 0L

        // Shared by the launcher shortcuts and the floating icon: one launch path (A024)
        fun openHome(ctx: Context): Boolean = HomeLaunch.open(ctx)
    }

    private lateinit var prefs: Prefs
    private var home: FloatingBubble? = null

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // A063: Inbox / Actions (or an open page) go back to Home first; on Home Back leaves the app as before
        if (InfoMode.consumeBack()) return
        if (home?.navBack() == true) return
        super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (isOpenFloater(intent)) openFloater(rebuild = false)
        attachHome()
        TextScale.bind(this) { if (home == null) attachHome() else home?.rebuildFromScale() }
        UpdateCheck.auto(this) { runOnUiThread { if (!isFinishing) home?.refreshEmbedded() } }
    }

    override fun onDestroy() {
        SetupScanUi.release(this)
        TextScale.removeListener(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        lastShownAt = System.currentTimeMillis()
        HomeLaunch.clearNotification(this)
        if (isOpenFloater(intent)) openFloater(rebuild = true)
    }

    // A024: back from a provider's key page (Settings > AI setup): connect the copied key
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ProviderConnect.checkClipboard(this) { _, msg ->
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        lastShownAt = System.currentTimeMillis()
        UpdateProgress.reconcile(this)
        UpdateProgress.justUpdatedMessage(this)?.let {
            android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show()
        }
        HomeLaunch.clearNotification(this)
        if (home == null) attachHome() else home?.refreshEmbedded()
        WaListenerService.instance?.ensureBubble()
        // A034: the 🔔 list asked for from the floating panel opens first; the setup reminder waits
        // A060: a reply-review notification opens its finding / report first
        if (!ReplyReviewUi.handleIntent(this) && !AiAlertsUi.handleIntent(this)) firstRunCards()
    }

    // ---- A031: first launch after install ----
    private var firstRunShowing = false
    private var backupBusy = false   // A033: a restore-file import is being confirmed; scan waits

    private fun firstRunCards() {
        if (firstRunShowing || isFinishing) return
        when (FirstRun.pending(this)) {
            FirstRun.State.RESTORED -> {
                FirstRun.done(this)
                firstRunShowing = true
                android.app.AlertDialog.Builder(this)
                    .setTitle(FirstRun.RESTORED_TITLE)
                    .setMessage("Your settings, chats, Waiting / answered list and stats came back from your Android backup. AI keys and the PIN are never backed up, so add your AI keys again in Settings and sign in again.")
                    .setPositiveButton("OK") { _, _ -> firstRunShowing = false; afterFirstRun() }
                    .setOnCancelListener { firstRunShowing = false; afterFirstRun() }
                    .show()
            }
            FirstRun.State.FRESH -> {
                firstRunShowing = true
                android.app.AlertDialog.Builder(this)
                    .setTitle(FirstRun.CARD_TITLE)
                    .setMessage("If you saved a SINNOGRAM backup file (usually in Downloads/SINNO), choose it to bring back your settings, chats and lists. Or start fresh.")
                    .setPositiveButton("Choose file") { _, _ ->
                        FirstRun.done(this)
                        firstRunShowing = false
                        BackupUi.pick(this, BackupUi.REQ_IMPORT)
                    }
                    .setNegativeButton("Start fresh") { _, _ ->
                        FirstRun.done(this)
                        firstRunShowing = false
                        afterFirstRun()
                    }
                    .setOnCancelListener { FirstRun.done(this); firstRunShowing = false; afterFirstRun() }
                    .show()
            }
            else -> afterFirstRun()
        }
    }

    // A033: after the restore card and the once-only sign-up offer (so dialogs never stack), run the
    // setup scan. If the sign-up screen was just opened, the scan runs when it closes (onResume).
    private fun afterFirstRun() {
        if (isFinishing || firstRunShowing || backupBusy) return
        if (!maybeOfferSignUp()) SetupScanUi.onOpen(this)
    }

    // Offer Sign in / Sign up once per install; Later keeps using the app without an account.
    // Returns true when the sign-up screen was opened.
    private fun maybeOfferSignUp(): Boolean {
        if (isFinishing) return false
        try {
            if (AuthStore.signedIn(this) || AuthStore.promptShown(this)) return false
            AuthStore.setPromptShown(this)
        } catch (_: Exception) { return false }
        SignUpActivity.open(this, firstLaunch = true)
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != BackupUi.REQ_IMPORT) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) { afterFirstRun(); return }
        backupBusy = true
        BackupUi.onPicked(this, uri) { backupBusy = false; afterFirstRun() }
    }

    private fun attachHome() {
        home = FloatingBubble(this, embedded = true)
        home!!.attachTo(this)
    }

    private fun isOpenFloater(i: Intent?): Boolean =
        i?.action == FloatingBubble.ACTION_OPEN_FLOATER

    fun openFloater(rebuild: Boolean = true) {
        prefs.bubbleOn = true
        if (!FloatingBubble.canOverlay(this)) {
            Toast.makeText(this, "Allow Display over other apps, then tap Open floating icon again",
                Toast.LENGTH_LONG).show()
            FloatingBubble.requestOverlayPermission(this)
        }
        val svc = WaListenerService.instance
        if (svc != null) svc.ensureBubble()
        else Toast.makeText(this,
            "Grant notification access so SINNOGRAM can show the floating icon", Toast.LENGTH_LONG).show()
        if (rebuild && !isFinishing) home?.refreshEmbedded()
    }
}
