/*
 * File: MainActivity.kt
 * Purpose: Home screen of SINNO MESSENGER.
 * What it does: Shows whether the app may read notifications (with buttons to grant it and to
 *               allow background running), the auto-reply on/off switch, the backup-mode
 *               status, a quick picker for the AI (ChatGPT / Claude / Gemini), a summary of
 *               the rules, and the activity log. The gear icon opens Settings.
 *               ver003: "Customers waiting" card with the Unanswered list and chat import.
 *               ver004: "Officer to respond" button; tap a log line to open that chat in WhatsApp.
 *               A021: if the user closed the floating icon, a card at the top offers to open it
 *               again; the launcher long-press shortcut does the same.
 * Created: 2026-12-05 (ver003 changes 2026-12-05)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var store: ChatStore

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!InfoMode.consumeBack()) super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        store = ChatStore(this)
        if (isOpenFloater(intent)) openFloater(rebuild = false)
        // A018: on app start, quietly look for a newer version (Automatic mode only)
        UpdateCheck.auto(this) { runOnUiThread { if (!isFinishing) build() } }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isOpenFloater(intent)) openFloater(rebuild = true)
    }

    // Rebuild every time the screen shows, so settings changes appear at once
    override fun onResume() {
        super.onResume()
        build()
        WaListenerService.instance?.ensureBubble()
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
            "Grant notification access so SINNO can show the floating icon", Toast.LENGTH_LONG).show()
        if (rebuild && !isFinishing) build()
    }

    // [P001] Build the whole screen
    private fun build() {
        val c = UiKit.screen(this, "SINNO MESSENGER",
            onGear = { startActivity(Intent(this, SettingsActivity::class.java)) }, onBack = null)

        // A021: if the user closed the floater, offer to open it again (clears the flag)
        if (!prefs.bubbleOn) {
            val open = UiKit.card(this, "Floating icon", "◉")
            InfoMode.mark(open, "floater_open")
            open.addView(UiKit.label(this,
                "The floating icon is closed. Open it to put the SINNO icon back over your apps. Auto-replies keep running while it is closed.",
                0.9f, false, UiKit.MUTED))
            val btn = UiKit.button(this, "Open floating icon") { openFloater() }
            InfoMode.mark(btn, "floater_open")
            open.addView(btn)
            c.addView(open)
        }

        // A018: non-blocking prompt when the automatic check found a newer version
        UpdateCheck.pending(this)?.let { tag ->
            val up = UiKit.card(this, "⬆  Update $tag is ready")
            InfoMode.mark(up, "update_banner")
            up.addView(UiKit.label(this, "You are on ${AppVersion.installedLabel(this)}. Install the new version now, or later.",
                0.9f, false, UiKit.MUTED))
            up.addView(UiKit.button(this, "Install $tag") { SettingsActivity.launchCheck(this) })
            up.addView(UiKit.button(this, "Later", primary = false) {
                UpdateCheck.later(this)
                build()
            })
            c.addView(up)
        }

        // [P002] Permissions card
        val perm = UiKit.card(this, "Phone permissions")
        val access = hasNotificationAccess()
        perm.addView(UiKit.label(this,
            if (access) "✔ Notification access granted" else "✖ Notification access NOT granted",
            1f, true, if (access) UiKit.GREEN else UiKit.RED))
        if (!access) {
            perm.addView(UiKit.label(this,
                "Android 13+: if the switch is greyed out, open App info for SINNO MESSENGER, tap ⋮ " +
                "(top right) → \"Allow restricted settings\", then try again.", 0.85f, false, UiKit.MUTED))
            perm.addView(UiKit.button(this, "Grant notification access") {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            })
            perm.addView(UiKit.button(this, "Open App info", primary = false) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            })
        }
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            perm.addView(UiKit.label(this, "Battery saver may stop the app in the background.",
                0.9f, false, UiKit.MUTED))
            perm.addView(UiKit.button(this, "Allow running in background", primary = false) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            })
        }
        val over = FloatingBubble.canOverlay(this)
        perm.addView(UiKit.label(this, (if (over) "✔" else "✖") + " Display over other apps",
            1f, true, if (over) UiKit.GREEN else UiKit.RED))
        if (!over) {
            perm.addView(UiKit.label(this,
                "The floating SINNO icon sits on top of every app (or WhatsApp only, if you choose that). " +
                "Android will not show it until you allow Display over other apps. Tap the button, then turn the switch on for SINNO MESSENGER.",
                0.85f, false, UiKit.RED))
            perm.addView(UiKit.button(this, "Allow display over other apps") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
        }
        c.addView(perm)

        // [P003] Control card: on/off, backup mode, AI choice
        val ctl = UiKit.card(this, "Auto-reply")
        ctl.addView(UiKit.switch(this, "Auto-reply ON", prefs.enabled) { on ->
            prefs.enabled = on
            if (on && prefs.apiKey(prefs.provider).isBlank()) {
                Toast.makeText(this, "Add an API key for ${AiClient.label(prefs.provider)} in Settings ⚙",
                    Toast.LENGTH_LONG).show()
            }
        })
        ctl.addView(UiKit.label(this,
            if (prefs.coexistActive) "Mode: Cloud API bot active – app is silent (backup)"
            else "Mode: app replies (Cloud API bot not active)",
            0.9f, false, if (prefs.coexistActive) UiKit.RED else UiKit.MUTED))
        ctl.addView(UiKit.label(this, "AI used for replies", 0.9f, true).apply {
            setPadding(0, UiKit.dp(this@MainActivity, 10), 0, 0)
        })
        ctl.addView(providerSpinner())
        c.addView(ctl)

        // [P007] Customers waiting for a reply (ver003)
        val (waitN, newN) = store.waitingCounts()
        val wait = UiKit.card(this, "Customers waiting")
        wait.addView(UiKit.label(this,
            if (waitN == 0) "Nobody is waiting for a reply." else "$waitN chat(s) not answered · $newN new customer(s)",
            0.95f, waitN > 0, if (newN > 0) UiKit.RED else UiKit.INK))
        wait.addView(UiKit.button(this, "Unanswered ($waitN)") {
            startActivity(Intent(this, UnansweredActivity::class.java))
        })
        val offN = store.officerList().size
        wait.addView(UiKit.button(this, "Officer to respond ($offN)", primary = offN > 0) {
            startActivity(Intent(this, UnansweredActivity::class.java).putExtra("officer", true))
        })
        wait.addView(UiKit.button(this, "Import a WhatsApp chat", primary = false) {
            startActivity(Intent(this, ImportActivity::class.java))
        })
        c.addView(wait)

        // [P004] Rules summary
        val sum = UiKit.card(this, "Current rules")
        sum.tag = "rules"
        // gear: jump to timing in Settings
        sum.addView(UiKit.label(this, "Change these in Settings, or search from the title-bar gear.", 0.85f, false, UiKit.MUTED))
        sum.addView(UiKit.label(this,
            "• Groups: " + (if (prefs.groups) "ON" else "off (one-to-one only)") + "\n" +
            "• Reply delay: ${prefs.replyDelayMin}–${prefs.replyDelayMax} s (random for each reply)\n" +
            "• Sleep: " + (SleepSchedule.statusLine(prefs) ?: "off") + "\n" +
            "• Quiet hours: " + (if (prefs.quietOn) "%02d:00–%02d:00".format(prefs.quietStart, prefs.quietEnd) else "off") + "\n" +
            "• Pause after you reply: ${prefs.pauseMinutes} min\n" +
            "• Max ${prefs.maxPerHour} replies per chat per hour\n" +
            "Change these with the ⚙ gear.", 0.9f))
        c.addView(sum)

        // [P005] Activity log
        val log = UiKit.card(this, "Activity log")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val refresh = UiKit.button(this, "Refresh", primary = false) { build() }
        val clear = UiKit.button(this, "Clear", primary = false) { store.clearLog(); build() }
        row.addView(refresh, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { setMargins(0, 0, UiKit.dp(this@MainActivity, 6), 0) })
        row.addView(clear, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        log.addView(row)
                val entries = store.readLog(80)
        if (entries.isEmpty()) log.addView(UiKit.label(this, "Nothing yet.", 0.9f, false, UiKit.MUTED))
        for (e in entries) {
            val kind = e.optString("kind")
            val color = when (kind) {
                "OUT" -> UiKit.GREEN
                "ERR" -> UiKit.RED
                "IN" -> UiKit.INK
                else -> UiKit.MUTED
            }
            log.addView(UiKit.label(this,
                "${SleepSchedule.dateTime(e.optLong("time"), prefs)}  $kind  ${e.optString("chat")}\n${e.optString("text")}",
                0.85f, false, color).apply {
                setPadding(0, UiKit.dp(this@MainActivity, 8), 0, 0)
                // Tap a log line to open that chat in WhatsApp (ver004)
                val chat = e.optString("chat")
                if (chat.isNotBlank() && chat != "-") setOnClickListener { WaOpen.openByName(this@MainActivity, chat) }
            })
        }
        c.addView(log)
    }

    // [P006] Quick AI picker
    private fun providerSpinner(): Spinner {
        val sp = Spinner(this)
        val labels = AiClient.PROVIDERS.map { AiClient.label(it) }
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        sp.setSelection(AiClient.PROVIDERS.indexOf(prefs.provider).coerceAtLeast(0))
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val p = AiClient.PROVIDERS[pos]
                if (p != prefs.provider) {
                    prefs.provider = p
                    if (prefs.apiKey(p).isBlank()) Toast.makeText(this@MainActivity,
                        "No API key yet for ${AiClient.label(p)} – add it in Settings ⚙", Toast.LENGTH_LONG).show()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        return sp
    }

    private fun hasNotificationAccess(): Boolean {
        val list = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return list.contains(packageName)
    }
}
