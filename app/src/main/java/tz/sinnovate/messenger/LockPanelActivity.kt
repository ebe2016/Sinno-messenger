/*
 * File: LockPanelActivity.kt
 * Purpose: A small activity that can appear over the lock screen (setShowWhenLocked).
 * What it does: Shows only controls that do not need WhatsApp or customer message text:
 *               status, auto-reply, Pause AI / Resume, Sleep now / Wake now, waiting and
 *               officer counts, and Refresh knowledge. Opening the main app or WhatsApp
 *               asks the user to unlock first (requestDismissKeyguard).
 * Created: 2026-12-06 (ver015)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.KeyguardManager
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import java.util.Calendar
import java.util.concurrent.Executors

class LockPanelActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var store: ChatStore
    private val io = Executors.newSingleThreadExecutor()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!InfoMode.consumeBack()) super.onBackPressed()
    }

    override fun onDestroy() {
        TextScale.removeListener(this)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TextScale.bind(this) { if (!isFinishing) try { build() } catch (_: Exception) { } }
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        prefs = Prefs(this)
        store = ChatStore(this)
        if (!prefs.bubbleLockScreen) {
            finish()
            return
        }
        build()
    }

    override fun onResume() {
        super.onResume()
        WaListenerService.instance?.ensureBubble()
        if (::prefs.isInitialized) build()
    }

    private fun build() {
        val c = UiKit.screen(this, "SINNOGRAM lock panel", onBack = { finish() }, onGear = null)
        c.addView(UiKit.label(this,
            "These controls work on the lock screen. Customer messages are never shown here. " +
                "Anyone holding the phone can pause or wake the AI.",
            0.85f, false, UiKit.MUTED))

        val status = UiKit.card(this, "Status")
        status.addView(UiKit.label(this, LockNotify.publicStatus(this), 1f, true,
            if (SleepSchedule.isSleeping(prefs) || prefs.pauseAllUntil > System.currentTimeMillis() || !prefs.enabled)
                UiKit.RED else UiKit.GREEN_DARK))
        val waitN = store.waitingUnanswered().size
        val offN = store.officerList().size
        status.addView(UiKit.label(this, "Waiting: $waitN    Officer: $offN", 0.95f, false, UiKit.INK))
        c.addView(status)

        val ctl = UiKit.card(this, "Controls")
        ctl.addView(UiKit.switch(this, "Auto-reply", prefs.enabled) { on ->
            prefs.enabled = on
            LockNotify.sync(this)
            toast(if (on) "Auto-reply ON" else "Auto-reply off")
            WaListenerService.instance?.onAutoReplyToggled()
            build()
        })
        if (prefs.pauseAllUntil > System.currentTimeMillis()) {
            ctl.addView(UiKit.label(this, "Paused until " + SleepSchedule.clock(prefs.pauseAllUntil, prefs),
                0.9f, true, UiKit.RED))
            ctl.addView(UiKit.button(this, "Resume AI") {
                prefs.pauseAllUntil = 0L
                LockNotify.sync(this)
                toast("AI resumed")
                build()
            })
        } else {
            ctl.addView(UiKit.button(this, "Pause AI 1 hour", primary = false) {
                prefs.pauseAllUntil = System.currentTimeMillis() + 3_600_000L
                LockNotify.sync(this)
                toast("Paused until " + SleepSchedule.clock(prefs.pauseAllUntil, prefs))
                build()
            })
        }
        if (SleepSchedule.overrideActive(prefs)) {
            ctl.addView(UiKit.button(this, "Wake now") {
                prefs.sleepOverrideUntil = 0L
                LockNotify.sync(this)
                toast("Woken – the one-off sleep is cleared")
                build()
            })
        } else {
            ctl.addView(UiKit.label(this, "Sleep now until… (does not change the regular schedule)",
                0.85f, false, UiKit.MUTED))
            listOf(
                "1 hour" to { SleepSchedule.plusHours(1) },
                "2 hours" to { SleepSchedule.plusHours(2) },
                "4 hours" to { SleepSchedule.plusHours(4) },
                SleepSchedule.untilChip(5 * 60, prefs) to { SleepSchedule.todayOrTomorrow("05:00") }
            ).forEach { (label, until) ->
                ctl.addView(UiKit.button(this, label, primary = false) { startSleep(until(), label) })
            }
            ctl.addView(UiKit.button(this, "Pick a time…", primary = false) {
                val now = Calendar.getInstance()
                TimePickerDialog(this, { _, h, m ->
                    startSleep(SleepSchedule.todayOrTomorrow(h * 60 + m),
                        SleepSchedule.untilChip(h * 60 + m, prefs))
                }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), SleepSchedule.use24h(prefs)).show()
            })
        }
        c.addView(ctl)

        val know = UiKit.card(this, "Knowledge")
        know.addView(UiKit.button(this, "Refresh knowledge", primary = false) {
            toast("Refreshing…")
            io.execute {
                val msg = try {
                    val n = CourseData.refresh(prefs)
                    "Knowledge updated ($n source(s))"
                } catch (e: Exception) {
                    "Refresh failed: ${e.message}"
                }
                runOnUiThread { toast(msg) }
            }
        })
        c.addView(know)

        c.addView(UiKit.button(this, "Open SINNOGRAM", primary = false) {
            unlockThen {
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
        c.addView(UiKit.button(this, "Close") { finish() })
    }

    private fun startSleep(until: Long, how: String) {
        if (until <= System.currentTimeMillis()) {
            toast("Pick a time later than now")
            return
        }
        prefs.sleepOverrideUntil = until
        LockNotify.sync(this)
        toast("$how – " + (SleepSchedule.skipNote(prefs) ?: "Sleeping until " + SleepSchedule.clock(until, prefs)))
        build()
    }

    // Unlock first, then run — used only for actions that need the main app or WhatsApp
    private fun unlockThen(next: () -> Unit) {
        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked) { next(); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { next() }
            override fun onDismissCancelled() { toast("Unlock the phone to continue") }
        })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
