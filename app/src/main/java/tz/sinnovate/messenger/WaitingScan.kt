/*
 * File: WaitingScan.kt
 * Purpose: "Scan Waiting list" and "Reply to all now" on the Waiting tab (A045).
 * What it does: Opens every chat on the Waiting list through accessibility, one at a time, with a
 *               determinate progress ("Scanning 3 of 12…"). If the chat was answered since (a reply
 *               from SINNO or from you, not a WhatsApp Business auto-greeting) the row turns green
 *               ✔; if it is still unanswered its last message and reason are refreshed (⏳). Rows
 *               it could not reach stay ❓ and "Continue" checks only those. The final line
 *               ("✔ Scan done – 12 checked, 2 still unanswered" / "⚠ Scan stopped – 5 of 12 not
 *               checked") stays in the status until the next scan. "Reply to all now" then answers
 *               the still-unanswered chats one by one with the normal reply delay between them; it
 *               is an explicit tap, so quiet hours and sleep do not hold it. Group chats are only
 *               answered when group replies are allowed.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

object WaitScanState {
    const val ANSWERED = "A"
    const val NOT_YET = "N"
    private const val SP = "sinno_wait_scan"

    // ✔ answered, ⏳ not yet, ❓ not checked (pure; mirrored in tools/test_waiting_scan.py)
    fun badge(state: String?): String = when (state) {
        ANSWERED -> "✔"
        NOT_YET -> "⏳"
        else -> "❓"
    }

    // The row badge: answered rows ✔; unanswered rows ⏳ once a scan saw them, otherwise ❓
    fun rowBadge(unanswered: Boolean, state: String?): String =
        if (!unanswered) "✔" else if (state == NOT_YET) "⏳" else "❓"

    fun line(checked: Int, total: Int, stillUnanswered: Int, stopped: Boolean): String =
        if (!stopped && checked >= total) "✔ Scan done – $checked checked, $stillUnanswered still unanswered"
        else "⚠ Scan stopped – ${total - checked} of $total not checked ($stillUnanswered still unanswered so far)"

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
    fun get(ctx: Context, key: String): String? = sp(ctx).getString(key, null)
    fun set(ctx: Context, key: String, state: String) { sp(ctx).edit().putString(key, state).apply() }
    fun clear(ctx: Context) { sp(ctx).edit().clear().apply() }
    fun hasAny(ctx: Context): Boolean = sp(ctx).all.isNotEmpty()
}

class WaitingScan(
    private val ctx: Context,
    private val prefs: Prefs,
    private val store: ChatStore,
    private val onProgress: (ChatScan.Progress) -> Unit,
    private val onDone: (String, List<String>) -> Unit     // final line, keys not checked
) {
    companion object {
        @Volatile var busy = false
            private set
        @Volatile var notChecked: List<String> = emptyList()
            private set
        @Volatile var replying = false
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stop = false
    fun requestStop() { stop = true }

    private fun pause(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) try { Thread.sleep(150) } catch (_: InterruptedException) { return }
    }
    private fun screenOn() = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
    private fun progress(d: Int, t: Int, s: String) { main.post { onProgress(ChatScan.Progress(d, t, s)) } }

    // only = keys to check (Continue); null = the whole Waiting list
    fun start(only: List<String>? = null) {
        if (busy || ChatScan.busy) return
        busy = true
        stop = false
        Thread({
            var left: List<String> = emptyList()
            val line = try {
                val r = scanList(only); left = r.second; r.first
            } catch (e: Exception) { "⚠ Scan stopped – ${e.message ?: "error"}" } finally { busy = false }
            notChecked = left
            main.post {
                prefs.lastWaitScanLine = line
                store.log("-", "SCAN", "Waiting list: $line")
                onDone(line, left)
            }
        }, "waiting-scan").start()
    }

    private fun scanList(only: List<String>?): Pair<String, List<String>> {
        val a = WaAccessibilityService.instance ?: return Pair("⚠ Scan stopped – turn on SINNO accessibility first", only ?: emptyList())
        val list = store.waiting().filter { only == null || it.key in only }
        if (only == null) WaitScanState.clear(ctx)
        val total = list.size
        if (total == 0) return Pair("✔ Scan done – nobody is waiting", emptyList())
        val learned = AutoGreeting.learned(ctx)
        var checked = 0; var still = 0
        val left = mutableListOf<String>()
        for ((i, ch) in list.withIndex()) {
            if (stop || !screenOn()) { left.addAll(list.drop(i).map { it.key }); break }
            progress(checked, total, "Scanning ${i + 1} of $total… ${ch.name}")
            val opened = ChatOpener.open(ctx, a, ch.name, ch.pkg) { stop }
            val chat = if (opened) { pause(700); a.readOpenChat() } else null
            if (chat == null || chat.messages.isEmpty()) { left.add(ch.key); if (chat != null) a.goBack(); continue }
            val j = ChatScan.judge(chat.messages, true, ch.answeredEver, learned + store.greetingsFor(ch.key), strict = true)
            if (!j.unanswered) {
                store.markReplied(ch.key, "answered (seen by the Waiting scan)")
                WaitScanState.set(ctx, ch.key, WaitScanState.ANSWERED)
            } else {
                still++
                val why = if (j.greetingOnly) "checked by scan · still unanswered (only an auto-greeting followed)"
                    else "checked by scan · still unanswered"
                store.refreshFromScan(ch.key, j.text, why)
                WaitScanState.set(ctx, ch.key, WaitScanState.NOT_YET)
            }
            checked++
            a.goBack(); pause(500)
        }
        progress(checked, total, "Finishing…")
        return Pair(WaitScanState.line(checked, total, still, left.isNotEmpty()), left)
    }

    // "Reply to all now": one chat at a time, the normal reply delay between chats
    fun replyAll(onLine: (String) -> Unit) {
        if (replying || busy) return
        replying = true
        stop = false
        Thread({
            var sent = 0; var failed = 0
            try {
                val a = WaAccessibilityService.instance
                val svc = WaListenerService.instance
                val todo = store.waitingUnanswered()
                for ((i, ch) in todo.withIndex()) {
                    if (stop || a == null || svc == null) break
                    if (ch.group && !GroupGuard.canAutoSend(true, prefs.groups, prefs.groupApprovalRequired,
                            prefs.isGroupAutoAllowed(ch.key, ch.name), false)) continue
                    progress(i, todo.size, "Replying ${i + 1} of ${todo.size}… ${ch.name}")
                    val latch = CountDownLatch(1)
                    var result = ""
                    val cb: (String) -> Unit = { m -> result = m; latch.countDown() }
                    var started = false
                    val ready = CountDownLatch(1)
                    if (svc.isLive(ch.key)) {
                        main.post { started = svc.answerNow(ch.key, cb, approvedByTap = true); ready.countDown() }
                    } else if (ChatOpener.open(ctx, a, ch.name, ch.pkg) { stop }) {
                        pause(600)
                        main.post { started = svc.replyNowOnScreen(cb, true); ready.countDown() }
                    } else ready.countDown()
                    ready.await(10, TimeUnit.SECONDS)
                    if (started) latch.await(120, TimeUnit.SECONDS)
                    if (started && !result.contains("fail", true) && !result.contains("error", true)) sent++ else failed++
                    if (i < todo.size - 1) {
                        val lo = minOf(prefs.replyDelayMin, prefs.replyDelayMax); val hi = maxOf(prefs.replyDelayMin, prefs.replyDelayMax)
                        pause(1000L * (if (hi <= lo) lo else Random.nextInt(lo, hi + 1)))
                    }
                }
            } finally { replying = false }
            val line = "Reply to all: $sent replied" + (if (failed > 0) ", $failed not replied" else "") + (if (stop) " (stopped)" else "")
            main.post { store.log("-", "INFO", line); onLine(line) }
        }, "reply-all").start()
    }
}
