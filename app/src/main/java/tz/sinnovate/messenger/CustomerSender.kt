/*
 * File: CustomerSender.kt
 * Purpose: Sends a customer button (or the menu) from the Customer buttons screen to one chat or to a batch
 *          of selected customers (A070).
 * What it does: One chat at a time: opens the customer's chat in WhatsApp, types the button message and taps Send
 *               (SINNO accessibility), then waits a random 30–90 s (editable) before the next chat. A batch is capped
 *               (30 by default, editable), stops at once with Stop, stops when SINNOGRAM's sleep or quiet hours start,
 *               and never carries a payment link or a personal login link (CustomerButtons.BATCH_OK).
 *               Every send and skip is written to the Activity log.
 * Created: 2026-12-10 (A070)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

object CustomerSender {

    @Volatile var running = false
        private set
    @Volatile private var stop = false
    @Volatile var status: String = ""
        private set

    private val main = Handler(Looper.getMainLooper())

    fun stopNow() {
        if (running) { stop = true; status = "Stopping…" }
    }

    // keys = chat keys of the customers to send to; returns an error to show, or null when started
    fun start(ctx: Context, buttonId: String, keys: List<String>): String? {
        if (running) return "A send is already running. Stop it first."
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        if (!prefs.cbOn) return "Turn on \"Answer customer buttons\" first, so SINNOGRAM can answer the numbers customers reply with."
        if (keys.isEmpty()) return "Choose at least one customer."
        if (keys.size > 1 && !CustomerButtons.batchAllowed(buttonId))
            return "${CustomerButtons.label(buttonId)} can only be sent to one chat at a time (never in a batch)."
        if (keys.size == 1 && buttonId !in CustomerButtons.ONE_CHAT_OK) return "This button cannot be sent from here."
        if (WaAccessibilityService.instance == null) return "Turn on SINNO accessibility first (it opens the chat and taps Send)."
        val targets = CustomerButtons.batchTargets(keys, if (keys.size == 1) 1 else prefs.cbBatchCap)
        stop = false
        running = true
        status = "Starting…"
        Thread { run(app, prefs, buttonId, targets) }.start()
        return null
    }

    // A071: send your own text (AI rule → Customers) to a pool of people: same pacing, cap, quiet-hours stop,
    // Stop button and WhatsApp-through-accessibility sending as the Customer buttons batch.
    fun startText(ctx: Context, text: String, people: List<AudiencePools.Member>): String? {
        if (running) return "A send is already running. Stop it first."
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        if (text.isBlank()) return "Write or polish the message first."
        val targets = AudiencePools.batch(people, prefs.cbBatchCap)
        if (targets.isEmpty()) return "Add at least one person with a phone number to the pool."
        if (WaAccessibilityService.instance == null) return "Turn on SINNO accessibility first (it opens the chat and taps Send)."
        stop = false
        running = true
        status = "Starting…"
        Thread { runText(app, prefs, text.trim(), targets) }.start()
        return null
    }

    private fun runText(ctx: Context, prefs: Prefs, text: String, people: List<AudiencePools.Member>) {
        val store = ChatStore(ctx)
        val known = store.allPeople().filter { !it.number.isNullOrBlank() }
        var sent = 0; var skipped = 0
        try {
            people.forEachIndexed { i, m ->
                if (stop) return@forEachIndexed
                if (SleepSchedule.skipNote(prefs) != null || SleepSchedule.inQuietHours(prefs)) {
                    status = "Stopped: SINNOGRAM is sleeping or in quiet hours ($sent sent)."
                    stop = true
                    return@forEachIndexed
                }
                status = "Sending ${i + 1} of ${people.size}: ${m.name}"
                val chat = known.firstOrNull { AudiencePools.sameNumber(it.number ?: "", m.number) }
                if (sendOne(ctx, chat?.name ?: m.name, chat?.pkg ?: "", m.number, text)) {
                    sent++
                    if (chat != null) {
                        store.add(chat.key, "assistant", text, prefs.historySize)
                        WaListenerService.instance?.markSentByName(chat.name)
                    }
                    store.log(chat?.name ?: m.name, "OUT", "[AI rule pool] " + text)
                } else {
                    skipped++
                    if (!stop) store.log(chat?.name ?: m.name, "ERR", "AI rule pool: could not send in WhatsApp")
                }
                if (i < people.size - 1 && !stop) {
                    val wait = CustomerButtons.delayMs(prefs.cbDelayMin, prefs.cbDelayMax, Random.nextDouble())
                    status = "Sent $sent of ${people.size}. Next in ${wait / 1000} s…"
                    sleep(wait)
                }
            }
        } catch (e: Exception) {
            status = "Stopped: " + AutoReplyLog.scrub(e.message ?: "error")
        }
        if (!status.startsWith("Stopped")) status = (if (stop) "Stopped. " else "Done. ") + "$sent sent, $skipped skipped."
        running = false
    }

    private fun sleep(ms: Long) {
        var left = ms
        while (left > 0 && !stop) { Thread.sleep(minOf(left, 300L)); left -= 300L }
    }

    private fun waitFor(ms: Long, pred: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) {
            if (runCatching(pred).getOrDefault(false)) return true
            sleep(250)
        }
        return runCatching(pred).getOrDefault(false)
    }

    private fun run(ctx: Context, prefs: Prefs, buttonId: String, keys: List<String>) {
        val store = ChatStore(ctx)
        var sent = 0; var skipped = 0
        try {
            keys.forEachIndexed { i, key ->
                if (stop) return@forEachIndexed
                if (SleepSchedule.skipNote(prefs) != null || SleepSchedule.inQuietHours(prefs)) {
                    status = "Stopped: SINNOGRAM is sleeping or in quiet hours ($sent sent)."
                    stop = true
                    return@forEachIndexed
                }
                val chat = store.chat(key)
                val number = chat?.number
                status = "Sending ${i + 1} of ${keys.size}: ${chat?.name ?: key}"
                if (chat == null || number.isNullOrBlank()) {
                    skipped++
                    store.log(chat?.name ?: key, "SKIP", "Customer buttons: no phone number for this chat – not sent")
                    return@forEachIndexed
                }
                if (buttonId == CustomerButtons.LOGIN && !CustomerFlow.loginAllowed(ctx, prefs, key)) {
                    skipped++
                    store.log(chat.name, "SKIP", "Customer buttons: Login link not sent (not registered and matched)")
                    return@forEachIndexed
                }
                val reply = CustomerFlow.button(ctx, prefs, chat, buttonId)
                if (reply == null) {
                    skipped++
                    store.log(chat.name, "SKIP", "Customer buttons: ${CustomerButtons.label(buttonId)} not available (no live course data)")
                    return@forEachIndexed
                }
                if (sendOne(ctx, chat.name, chat.pkg, number, reply.text)) {
                    sent++
                    store.add(key, "assistant", reply.text, prefs.historySize)
                    store.log(chat.name, "OUT", "[Customer buttons] " + reply.text)
                    store.log(chat.name, "INFO", "Customer buttons: ${reply.logLine} (sent from the Customer buttons screen)")
                    WaListenerService.instance?.markSentByName(chat.name)
                } else {
                    skipped++
                    if (!stop) store.log(chat.name, "ERR", "Customer buttons: could not send in WhatsApp")
                }
                if (i < keys.size - 1 && !stop) {
                    val wait = CustomerButtons.delayMs(prefs.cbDelayMin, prefs.cbDelayMax, Random.nextDouble())
                    status = "Sent $sent of ${keys.size}. Next in ${wait / 1000} s…"
                    sleep(wait)
                }
            }
        } catch (e: Exception) {
            status = "Stopped: " + AutoReplyLog.scrub(e.message ?: "error")
        }
        if (!status.startsWith("Stopped")) status = (if (stop) "Stopped. " else "Done. ") + "$sent sent, $skipped skipped."
        running = false
    }

    private fun sendOne(ctx: Context, name: String, pkg: String, number: String, text: String): Boolean {
        val a11y = WaAccessibilityService.instance ?: return false
        val digits = number.filter { it.isDigit() }
        fun inFront(): Boolean {
            val o = a11y.readOpenChat() ?: return false
            val d = o.name.filter { it.isDigit() }
            return o.name.equals(name, true) || (d.length >= 9 && digits.endsWith(d.takeLast(9)))
        }
        var opened = false
        for (attempt in 0 until 2) {
            if (stop) return false
            main.post { WaOpen.open(ctx, digits, pkg.ifBlank { null }, null) }
            opened = waitFor(10_000) { inFront() }
            if (opened) break
        }
        if (!opened || stop) return false
        sleep(600)
        var ok = false
        val done = CountDownLatch(1)
        main.post {
            a11y.fillAndSend(text, true, cancelled = { stop }) { r -> ok = r == "Sent"; done.countDown() }
        }
        try { done.await(20, TimeUnit.SECONDS) } catch (_: InterruptedException) { }
        return ok
    }
}
