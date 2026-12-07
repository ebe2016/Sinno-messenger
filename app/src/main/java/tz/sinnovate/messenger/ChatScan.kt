/*
 * File: ChatScan.kt
 * Purpose: "Scan unanswered chats": find customers nobody has replied to yet (A044).
 * What it does: Through accessibility it opens WhatsApp's chats list, scrolls through it and, for
 *               every chat inside the time window (default 24 h), decides from the unread badge,
 *               the delivery tick and the preview whether the customer's message is still
 *               unanswered. Unclear rows are opened to confirm (and to see whether only a WhatsApp
 *               Business auto-greeting followed). Unanswered chats are added to Waiting with the
 *               reason "found by scan", then SINNO's normal rules decide about sending: in quiet
 *               hours they are held, never sent. Group chats are skipped unless "Reply in group
 *               chats" is on. The pure rules (age, classify, judge) are mirrored in
 *               tools/test_chat_scan.py.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.util.Calendar

class ChatScan(
    private val ctx: Context,
    private val prefs: Prefs,
    private val store: ChatStore,
    private val onProgress: (Progress) -> Unit,
    private val onDone: (String) -> Unit,
    // A048: "Rescan all chats" looks further back (days, not the 24 h default) and opens more chats
    private val windowHoursOverride: Int? = null,
    private val maxOpens: Int = MAX_OPENS
) {
    // One chats-list row as WhatsApp shows it. tick = the delivery tick's description (Sent /
    // Delivered / Read) when the last message is yours; unread = the unread badge number.
    data class Row(val name: String, val preview: String, val date: String, val unread: Int, val tick: String?) {
        // A048: WhatsApp's clock icon = the message has not left this phone yet
        val pendingSend: Boolean get() = tick?.lowercase()?.let {
            it.contains("pending") || it.contains("waiting") || it.contains("clock") || it.contains("inasubiri")
        } == true
        val outgoing: Boolean get() = tick != null || preview.trim().lowercase().let { it.startsWith("you:") || it.startsWith("wewe:") }
    }

    enum class Verdict { UNANSWERED, ANSWERED, CHECK }
    // A045: determinate progress (total 0 = still reading the list)
    data class Progress(val done: Int, val total: Int, val text: String)
    data class Judge(val unanswered: Boolean, val text: String?, val greetingOnly: Boolean)

    companion object {
        @Volatile var busy = false
            private set
        private val gate = Any()
        fun tryBegin(): Boolean = synchronized(gate) { if (busy) false else { busy = true; true } }
        fun end() { synchronized(gate) { busy = false } }

        const val MAX_OPENS = 25
        // A048: Rescan all chats (old and new)
        const val RESCAN_HOURS = 14 * 24
        const val RESCAN_MAX_OPENS = 60
        const val MAX_SCROLLS = 80
        val WINDOW_OPTIONS = listOf("6" to "Last 6 hours", "12" to "Last 12 hours", "24" to "Last 24 hours (default)",
            "48" to "Last 2 days", "72" to "Last 3 days", "168" to "Last 7 days")

        private val timeRe = Regex("^(\\d{1,2})[:.](\\d{2})\\s*([ap])?\\.?m?\\.?$", RegexOption.IGNORE_CASE)
        private val dateRe = Regex("^(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{2,4})$")
        private val days = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
        private val daysSw = listOf("jumapili", "jumatatu", "jumanne", "jumatano", "alhamisi", "ijumaa", "jumamosi")

        // How old the row's date text says the last message is, in hours; null when unknown
        fun ageHours(date: String, now: Calendar = Calendar.getInstance()): Double? {
            val d = date.trim().lowercase()
            val nowMs = now.timeInMillis
            val midnight = (now.clone() as Calendar).also {
                it.set(Calendar.HOUR_OF_DAY, 0); it.set(Calendar.MINUTE, 0); it.set(Calendar.SECOND, 0); it.set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            timeRe.matchEntire(d)?.let { m ->
                var h = m.groupValues[1].toInt()
                val mi = m.groupValues[2].toInt()
                val ap = m.groupValues[3]
                if (ap == "p" && h < 12) h += 12
                if (ap == "a" && h == 12) h = 0
                var at = midnight + (h * 60L + mi) * 60_000L
                if (at > nowMs + 60_000L) at -= 86_400_000L
                return (nowMs - at) / 3_600_000.0
            }
            if (d == "today" || d == "leo") return 0.0
            if (d == "yesterday" || d == "jana") return (nowMs - (midnight - 43_200_000L)) / 3_600_000.0
            val wd = days.indexOf(d).takeIf { it >= 0 } ?: daysSw.indexOf(d).takeIf { it >= 0 }
            if (wd != null) {
                val today = now.get(Calendar.DAY_OF_WEEK) - 1
                val back = ((today - wd + 7) % 7).let { if (it == 0) 7 else it }
                return (nowMs - (midnight - back * 86_400_000L + 43_200_000L)) / 3_600_000.0
            }
            dateRe.matchEntire(d)?.let { m ->
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
                var y = m.groupValues[3].toInt(); if (y < 100) y += 2000
                val c = Calendar.getInstance().also { it.clear(); it.set(y, b - 1, a, 12, 0) }   // day/month/year
                return (nowMs - c.timeInMillis) / 3_600_000.0
            }
            return null
        }

        // maybeGreeting: only an outgoing message that could be an auto-greeting is worth opening
        fun classify(row: Row, includeGreeting: Boolean, confirmOpen: Boolean, maybeGreeting: Boolean): Verdict {
            if (row.outgoing) {
                if (row.unread > 0) return Verdict.CHECK
                return if (includeGreeting && maybeGreeting) Verdict.CHECK else Verdict.ANSWERED
            }
            if (row.unread > 0) return Verdict.UNANSWERED
            return if (confirmOpen) Verdict.CHECK else Verdict.UNANSWERED
        }

        // messages = the visible bubbles of the open chat, oldest first (true = sent by you)
        fun judge(msgs: List<Pair<Boolean, String>>, includeGreeting: Boolean, everAnswered: Boolean, learned: Set<String>,
                  strict: Boolean = false): Judge {
            val lastIn = msgs.indexOfLast { !it.first }
            if (lastIn < 0) return Judge(false, null, false)
            val text = msgs[lastIn].second
            val trailing = msgs.drop(lastIn + 1)
            if (trailing.isEmpty()) return Judge(true, text, false)
            if (!includeGreeting) return Judge(false, text, false)
            val hadOutBefore = msgs.take(lastIn).any { it.first }
            val greeting = trailing.all { AutoGreeting.matchesKnown(it.second, learned) } ||
                (!strict && !everAnswered && !hadOutBefore && trailing.size <= 3)
            return if (greeting) Judge(true, text, true) else Judge(false, text, false)
        }

        // A045: the final state line, kept in the status until the next scan
        fun summary(found: Int, already: Int, checked: Int, total: Int, quiet: Boolean, stopped: String?,
                    pending: Int = 0): String {
            val held = if (found > 0 && quiet) " (held for quiet hours)" else ""
            val queued = if (found > 0) ", queued$held" else ""
            val also = (if (already > 0) ", $already already in Waiting" else "") +
                (if (pending > 0) ", $pending with your reply still pending (clock) – not re-sent" else "")
            return if (stopped == null)
                "✔ Scan done – $checked checked, $found unanswered found$queued$also"
            else
                "⚠ Scan stopped – ${total - checked} of $total not checked ($stopped); $found unanswered found$queued$also"
        }
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stop = false
    fun requestStop() { stop = true }

    fun start() {
        if (!tryBegin()) return
        stop = false
        Thread({
            val line = try { scanAll() } catch (e: Exception) { "⚠ Scan stopped – ${e.message ?: "error"}" } finally { end() }
            main.post {
                prefs.lastScanLine = line
                store.log("-", "SCAN", line)
                onDone(line)
                WaListenerService.instance?.catchUpWaiting("scan")
            }
        }, "chat-scan").start()
    }

    private fun windowLabel(h: Double): String =
        if (h >= 48) "${(h / 24).toInt()} days" else "${h.toInt()} h"

    private fun a11y() = WaAccessibilityService.instance
    private fun progress(done: Int, total: Int, s: String) { main.post { onProgress(Progress(done, total, s)) } }
    private fun screenOn() = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    private fun pause(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) try { Thread.sleep(150) } catch (_: InterruptedException) { return }
    }

    private fun packages(): List<String> {
        val out = mutableListOf<String>()
        fun has(p: String) = try { ctx.packageManager.getPackageInfo(p, 0); true } catch (_: Exception) { false }
        if (prefs.watchBusiness && has(WaListenerService.WAB)) out.add(WaListenerService.WAB)
        if (prefs.watchWhatsApp && has(WaListenerService.WA)) out.add(WaListenerService.WA)
        return out
    }

    private class Item(val row: ChatScan.Row, val pkg: String, val key: String, var verdict: Verdict,
                       val everAnswered: Boolean, var text: String, var greetingOnly: Boolean = false)

    // Phase 1 reads the whole chats list (no opening) so the total is known; phase 2 opens the
    // unclear chats one by one with a determinate "Checking 3 of 12…" progress.
    private fun scanAll(): String {
        val a = a11y() ?: return "⚠ Scan stopped – turn on SINNO accessibility first"
        if (!screenOn()) return "⚠ Scan stopped – the screen is off"
        val pkgs = packages()
        if (pkgs.isEmpty()) return "⚠ Scan stopped – WhatsApp is not installed or not watched"
        val quiet = SleepSchedule.inQuietHours(prefs) || SleepSchedule.skipNote(prefs) != null
        val windowH = (windowHoursOverride ?: prefs.scanHours).toDouble()
        val learned = AutoGreeting.learned(ctx)
        val groupNames = setOf(GroupFlow.norm(GroupFlow.GROUP_1), GroupFlow.norm(GroupFlow.GROUP_2),
            GroupFlow.norm(prefs.groupCheckName))
        val items = mutableListOf<Item>()
        val pendingReplies = mutableListOf<Item>()
        var stopped: String? = null

        for (pkg in pkgs) {
            progress(0, 0, "Reading the chats list…")
            if (!ChatOpener.toChatsList(ctx, a, pkg) { stop }) { stopped = "couldn't reach the chats list"; continue }
            repeat(4) { a.scrollBackward(); pause(250) }
            val seen = HashSet<String>()
            var oldRun = 0; var emptyScrolls = 0; var scrolls = 0
            while (!stop && scrolls <= MAX_SCROLLS && oldRun < 4 && emptyScrolls < 2) {
                if (!screenOn()) { stopped = "screen turned off"; break }
                var rows = a.readChatRows()
                if (rows == null) { pause(600); rows = a.readChatRows() }
                if (rows == null) break
                var fresh = 0
                for (row in rows) {
                    if (!seen.add(row.name + "|" + row.date)) continue
                    fresh++
                    val age = ageHours(row.date)
                    if (age != null && age > windowH) { oldRun++; continue }
                    oldRun = 0
                    val key = store.keyForName(row.name, pkg)
                    val stored = store.chat(key)
                    val knownGroup = stored?.group == true || GroupFlow.norm(row.name) in groupNames
                    if (knownGroup && !prefs.groups) continue
                    val groupish = Regex("^[^:\\n]{1,40}: ").containsMatchIn(row.preview) && !row.outgoing
                    val everAnswered = stored?.answeredEver == true
                    val maybeGreeting = AutoGreeting.matchesKnown(row.preview, learned) || !everAnswered
                    if (row.outgoing && row.pendingSend && row.unread == 0) {
                        // A048: your reply is still waiting to leave the phone: don't send a second one
                        pendingReplies.add(Item(row, pkg, key, Verdict.ANSWERED, everAnswered, row.preview.trim()))
                        continue
                    }
                    var v = classify(row, prefs.scanIncludeGreeting, prefs.scanConfirmOpen, maybeGreeting)
                    if (groupish && !prefs.groups && v != Verdict.CHECK && prefs.scanConfirmOpen) v = Verdict.CHECK
                    items.add(Item(row, pkg, key, v, everAnswered, row.preview.trim()))
                }
                progress(0, 0, "Reading the chats list… ${items.size} chat(s) in the last ${windowLabel(windowH)}")
                if (stop || oldRun >= 4) break
                scrolls++
                if (fresh == 0) emptyScrolls++ else emptyScrolls = 0
                if (!a.scrollForward()) emptyScrolls++
                pause(700)
            }
        }

        val total = items.size
        var checked = items.count { it.verdict != Verdict.CHECK }
        var opens = 0
        for (it in items.filter { it.verdict == Verdict.CHECK }) {
            if (stop) break
            if (!screenOn()) { stopped = "screen turned off"; break }
            if (opens >= maxOpens) { stopped = "opened $maxOpens chats, the most per scan"; break }
            progress(checked, total, "Checking ${checked + 1} of $total… ${it.row.name}")
            opens++
            val chatG = store.greetingsFor(it.key)
            val j = if (ChatOpener.open(ctx, a, it.row.name, it.pkg) { stop }) {
                pause(600)
                val chat = a.readOpenChat()
                val grp = a.isLikelyGroupChat()
                a.goBack(); pause(500)
                if (chat == null || (grp && !prefs.groups)) null
                else judge(chat.messages, prefs.scanIncludeGreeting, it.everAnswered, learned + chatG)
            } else null
            if (j == null) it.verdict = Verdict.ANSWERED
            else {
                it.verdict = if (j.unanswered) Verdict.UNANSWERED else Verdict.ANSWERED
                j.text?.let { t -> it.text = t }
                it.greetingOnly = j.greetingOnly
            }
            checked++
        }
        if (stop) stopped = "stopped by you"

        var found = 0; var already = 0
        for (it in items.filter { it.verdict == Verdict.UNANSWERED }) {
            if (store.waitingUnanswered().any { w -> w.key == it.key }) { already++; continue }
            store.noteScanFound(it.key, it.row.name, it.pkg, it.text.ifBlank { "(message)" }, it.greetingOnly)
            store.log(it.row.name, "SCAN", "Scan found an unanswered chat" + if (it.greetingOnly) " (only an auto-greeting followed)" else "")
            found++
        }
        for (it in pendingReplies) {
            store.log(it.row.name, "SCAN", "Your last reply is still pending in WhatsApp (clock icon) – not re-sent")
        }
        progress(checked, total, "Finishing…")
        return summary(found, already, checked, total, quiet, stopped, pendingReplies.size)
    }
}
