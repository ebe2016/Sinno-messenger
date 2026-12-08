/*
 * File: AppInfoCards.kt
 * Purpose: Settings sections that used to live on the A019–A021 launcher home screen (A022).
 * What it does: Phone permissions, customers waiting / unanswered, a current-rules
 *               summary, the activity log, a compact update-ready banner, the Cloud API
 *               mode line and the AI provider picker. Search finds each section by tag.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast

object AppInfoCards {

    fun hasNotificationAccess(act: Activity): Boolean {
        val list = Settings.Secure.getString(act.contentResolver, "enabled_notification_listeners") ?: return false
        return list.contains(act.packageName)
    }

    fun addUpdateReady(act: Activity, card: LinearLayout, onLater: () -> Unit) {
        val tag = UpdateCheck.pending(act) ?: return
        card.addView(UiKit.label(act, "⬆  Update $tag is ready", 1f, true, UiKit.GREEN_DARK))
        card.addView(UiKit.label(act,
            "You are on ${AppVersion.installedLabel(act)}. Install the new version now, or later.",
            0.9f, false, UiKit.MUTED))
        val install = UiKit.button(act, "Install $tag") { UpdateProgress.installLatest(act) }
        InfoMode.mark(install, "update_install")
        card.addView(install)
        card.addView(UiKit.button(act, "Later", primary = false) {
            UpdateCheck.later(act)
            onLater()
        })
        UpdateProgress.attachUi(act, card, install)
    }

    fun addPermissions(act: Activity, parent: LinearLayout) {
        val perm = UiKit.card(act, "Phone permissions", "☎")
        perm.tag = "permissions"
        InfoMode.mark(perm, "phone_permissions")
        val access = hasNotificationAccess(act)
        perm.addView(UiKit.label(act,
            if (access) "✔ Notification access granted" else "✖ Notification access NOT granted",
            1f, true, if (access) UiKit.GREEN else UiKit.RED))
        if (!access) {
            perm.addView(UiKit.label(act,
                "Android 13+: if the switch is greyed out, open App info for SINNOGRAM, tap ⋮ " +
                "(top right) → \"Allow restricted settings\", then try again.", 0.85f, false, UiKit.MUTED))
            perm.addView(UiKit.button(act, "Grant notification access") {
                act.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            })
            perm.addView(UiKit.button(act, "Open App info", primary = false) {
                act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${act.packageName}")))
            })
        }
        val pm = act.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(act.packageName)) {
            perm.addView(UiKit.label(act, "Battery saver may stop the app in the background.",
                0.9f, false, UiKit.MUTED))
            perm.addView(UiKit.button(act, "Allow running in background", primary = false) {
                try {
                    act.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${act.packageName}")))
                } catch (_: Exception) {
                    act.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            })
        }
        val over = FloatingBubble.canOverlay(act)
        perm.addView(UiKit.label(act, (if (over) "✔" else "✖") + " Display over other apps",
            1f, true, if (over) UiKit.GREEN else UiKit.RED))
        if (!over) {
            perm.addView(UiKit.label(act,
                "The floating SINNOGRAM icon sits on top of every app (or WhatsApp only, if you choose that). " +
                "Android will not show it until you allow Display over other apps. Tap the button, then turn the switch on for SINNOGRAM.",
                0.85f, false, UiKit.RED))
            perm.addView(UiKit.button(act, "Allow display over other apps") {
                act.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${act.packageName}")))
            })
        }
        // A033: one place that checks everything (notification access, AI key, battery, Auto-reply, ...)
        val chk = UiKit.button(act, "Check setup", primary = false) { SetupScanUi.runManual(act) }
        InfoMode.mark(chk, "check_setup")
        perm.addView(chk)
        parent.addView(perm)
    }

    fun addCoexistAndProvider(act: Activity, prefs: Prefs, card: LinearLayout) {
        card.addView(UiKit.sectionHeading(act, "Cloud API bot mode"))
        val mode = UiKit.label(act,
            if (prefs.coexistActive) "Mode: Cloud API bot active – app is silent (backup)"
            else "Mode: app replies (Cloud API bot not active)",
            0.9f, false, if (prefs.coexistActive) UiKit.RED else UiKit.MUTED)
        InfoMode.mark(mode, "backup")
        card.addView(mode)
        card.addView(UiKit.sectionHeading(act, "AI used for replies"))
        card.addView(providerSpinner(act, prefs))
    }

    fun providerSpinner(act: Activity, prefs: Prefs): Spinner {
        val sp = Spinner(act)
        val labels = AiClient.PROVIDERS.map { AiClient.label(it) }
        sp.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, labels)
        sp.setSelection(AiClient.PROVIDERS.indexOf(prefs.provider).coerceAtLeast(0))
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val p = AiClient.PROVIDERS[pos]
                if (p != prefs.provider) {
                    prefs.provider = p
                    if (prefs.apiKey(p).isBlank()) Toast.makeText(act,
                        "No API key yet for ${AiClient.label(p)} – add it in Settings ⚙", Toast.LENGTH_LONG).show()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        InfoMode.mark(sp, "ai")
        return sp
    }

    fun addWaiting(act: Activity, parent: LinearLayout) {
        val store = ChatStore(act)
        val (waitN, newN) = store.waitingCounts()
        val wait = UiKit.card(act, "Customers waiting", "✉")
        wait.tag = "waiting"
        InfoMode.mark(wait, "customers_waiting")
        wait.addView(UiKit.label(act, AutoReplyLog.statusLine(act, Prefs(act), store), 0.9f, false, UiKit.MUTED))
        wait.addView(UiKit.label(act,
            if (waitN == 0) "Nobody is waiting for a reply." else "$waitN chat(s) not answered · $newN new customer(s)",
            0.95f, waitN > 0, if (newN > 0) UiKit.RED else UiKit.INK))
        wait.addView(UiKit.button(act, "Answer all waiting") {
            val n = WaListenerService.instance?.answerAllWaiting { msg ->
                Toast.makeText(act, msg, Toast.LENGTH_SHORT).show()
            } ?: 0
            if (WaListenerService.instance == null)
                Toast.makeText(act, "Grant notification access first", Toast.LENGTH_LONG).show()
            else if (n > 0) Toast.makeText(act, "Answering $n chat(s) now", Toast.LENGTH_SHORT).show()
        })
        wait.addView(UiKit.button(act, "Unanswered ($waitN)") {
            act.startActivity(Intent(act, UnansweredActivity::class.java))
        })
        val offN = store.officerList().size
        wait.addView(UiKit.button(act, "Officer to respond ($offN)", primary = offN > 0) {
            act.startActivity(Intent(act, UnansweredActivity::class.java).putExtra("officer", true))
        })
        wait.addView(UiKit.button(act, "Import a WhatsApp chat", primary = false) {
            act.startActivity(Intent(act, ImportActivity::class.java))
        })
        wait.addView(UiKit.label(act,
            "The Waiting and Officer tabs on the main screen and in the floating panel also open these lists.",
            0.85f, false, UiKit.MUTED))
        parent.addView(wait)
    }

    fun addRules(act: Activity, prefs: Prefs, parent: LinearLayout) {
        val sum = UiKit.card(act, "Current rules", "☰")
        sum.tag = "rules"
        InfoMode.mark(sum, "current_rules")
        sum.addView(UiKit.label(act,
            "• Groups: " + (if (prefs.groups) "ON" else "off (one-to-one only)") + "\n" +
            "• Reply delay: ${prefs.replyDelayMin}–${prefs.replyDelayMax} s (random for each reply)\n" +
            "• Sleep: " + (SleepSchedule.statusLine(prefs) ?: "off") + "\n" +
            "• Quiet hours: " + (if (prefs.quietOn) prefs.quietWindows.joinToString("; ") { QuietWindows.label(it) }.ifBlank { "no windows" } else "off") + "\n" +
            "• Pause after you reply: ${prefs.pauseMinutes} min\n" +
            "• Max ${prefs.maxPerHour} replies per chat per hour\n" +
            "Change these in the sections below (or search from the top of Settings).", 0.9f))
        parent.addView(sum)
    }

    fun addLog(act: Activity, prefs: Prefs, parent: LinearLayout, onChange: () -> Unit) {
        val store = ChatStore(act)
        val log = UiKit.card(act, "Activity log", "☰")
        log.tag = "log"
        InfoMode.mark(log, "activity_log")
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val refresh = UiKit.button(act, "Refresh", primary = false) { onChange() }
        val clear = UiKit.button(act, "Clear", primary = false) { store.clearLog(); onChange() }
        row.addView(refresh, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { setMargins(0, 0, UiKit.dp(act, 6), 0) })
        row.addView(clear, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        log.addView(row)
        // A045: Back up log to Supabase (default ON) and the last sync status
        val sw = UiKit.switch(act, "Back up log to Supabase", prefs.logBackupOn) { on ->
            prefs.logBackupOn = on
            if (on) LogSync.syncNow(act) { onChange() } else { prefs.logSyncStatus = LogSync.MSG_OFF; onChange() }
        }
        InfoMode.mark(sw, "log_backup")
        log.addView(sw)
        val st = prefs.logSyncStatus.ifBlank {
            if (!prefs.logBackupOn) LogSync.MSG_OFF
            else if (!AuthStore.signedIn(act)) LogSync.MSG_SIGN_IN else "Log backup: not synced yet"
        }
        val pending = LogDb.get(act).pendingCount()
        log.addView(UiKit.label(act, st + (if (pending > 0 && prefs.logBackupOn) " · $pending waiting to upload" else ""),
            0.85f, st.contains("missing") || st.contains("failed"),
            if (st.contains("missing") || st.contains("failed")) UiKit.RED else UiKit.MUTED))
        if (st.contains("missing")) log.addView(UiKit.label(act,
            "The owner must run ${LogSync.SQL_FILE} once in the Supabase SQL editor. Until then the log is kept on this phone.",
            0.8f, false, UiKit.MUTED))
        val acc = UiKit.input(act, "Business WhatsApp number or label (optional)", prefs.logAccount)
        log.addView(UiKit.label(act, "Account label stored with each backed-up line", 0.8f, false, UiKit.MUTED))
        log.addView(acc)
        val syncRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        syncRow.addView(UiKit.button(act, "Save label", primary = false) {
            prefs.logAccount = acc.text.toString().trim(); onChange()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, UiKit.dp(act, 6), 0) })
        syncRow.addView(UiKit.button(act, "Sync now", primary = false) {
            prefs.logSyncStatus = "Log backup: syncing…"; onChange()
            LogSync.syncNow(act) { onChange() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        log.addView(syncRow)
        val entries = store.readLog(80)
        if (entries.isEmpty()) log.addView(UiKit.label(act, "Nothing yet.", 0.9f, false, UiKit.MUTED))
        for (e in entries) {
            val kind = e.optString("kind")
            val color = when (kind) {
                "OUT" -> UiKit.GREEN
                "ERR" -> UiKit.RED
                "IN" -> UiKit.INK
                else -> UiKit.MUTED
            }
            log.addView(UiKit.label(act,
                "${SleepSchedule.dateTime(e.optLong("time"), prefs)}  $kind  ${e.optString("chat")}\n${e.optString("text")}",
                0.85f, false, color).apply {
                setPadding(0, UiKit.dp(act, 8), 0, 0)
                val chat = e.optString("chat")
                if (chat.isNotBlank() && chat != "-") setOnClickListener { WaOpen.openByName(act, chat) }
            })
        }
        parent.addView(log)
    }
}
