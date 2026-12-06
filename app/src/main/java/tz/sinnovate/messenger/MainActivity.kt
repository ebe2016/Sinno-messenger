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
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private var home: FloatingBubble? = null

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!InfoMode.consumeBack()) super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (isOpenFloater(intent)) openFloater(rebuild = false)
        attachHome()
        UpdateCheck.auto(this) { runOnUiThread { if (!isFinishing) home?.refreshEmbedded() } }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isOpenFloater(intent)) openFloater(rebuild = true)
    }

    override fun onResume() {
        super.onResume()
        if (home == null) attachHome() else home?.refreshEmbedded()
        WaListenerService.instance?.ensureBubble()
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
