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
    private val onProgress: (String) -> Unit,
    private val onDone: (String) -> Unit
) {
    // One chats-list row as WhatsApp shows it. tick = the delivery tick's description (Sent /
    // Delivered / Read) when the last message is yours; unread = the unread badge number.
    data class Row(val name: String, val preview: String, val date: String, val unread: Int, val tick: String?) {
        val outgoing: Boolean get() = tick != null || preview.trim().lowercase().let { it.startsWith("you:") || it.startsWith("wewe:") }
    }

    enum class Verdict { UNANSWERED, ANSWERED, CHECK }
    data class Judge(val unanswered: Boolean, val text: String?, val greetingOnly: Boolean)

    companion object {
        @Volatile var busy = false
            private set
        private val gate = Any()
        fun tryBegin(): Boolean = synchronized(gate) { if (busy) false else { busy = true; true } }
        fun end() { synchronized(gate) { busy = false } }

        const val MAX_OPENS = 25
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
        fun judge(msgs: List<Pair<Boolean, String>>, includeGreeting: Boolean, everAnswered: Boolean, learned: Set<String>): Judge {
            val lastIn = msgs.indexOfLast { !it.first }
            if (lastIn < 0) return Judge(false, null, false)
            val text = msgs[lastIn].second
            val trailing = msgs.drop(lastIn + 1)
            if (trailing.isEmpty()) return Judge(true, text, false)
            if (!includeGreeting) return Judge(false, text, false)
            val hadOutBefore = msgs.take(lastIn).any { it.first }
            val greeting = trailing.all { AutoGreeting.matchesKnown(it.second, learned) } ||
                (!everAnswered && !hadOutBefore && trailing.size <= 3)
            return if (greeting) Judge(true, text, true) else Judge(false, text, false)
        }

        fun summary(found: Int, already: Int, scanned: Int, quiet: Boolean, stopped: String?): String {
            val base = "Scan: $found unanswered found" + (if (found > 0) ", queued" else "")
            val extra = mutableListOf<String>()
            if (already > 0) extra.add("$already already in Waiting")
            extra.add("$scanned chat(s) checked")
            if (found > 0 && quiet) extra.add("held for quiet hours")
            if (stopped != null) extra.add(stopped)
            return base + " (" + extra.joinToString(", ") + ")"
        }
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stop = false
    fun requestStop() { stop = true }

    fun start() {
        if (!tryBegin()) return
        stop = false
        Thread({
            val line = try { scanAll() } catch (e: Exception) { "Scan failed: ${e.message ?: "error"}" } finally { end() }
            main.post { prefs.lastScanLine = line; onDone(line); WaListenerService.instance?.catchUpWaiting("scan") }
        }, "chat-scan").start()
    }

    private fun a11y() = WaAccessibilityService.instance
    private fun progress(s: String) { main.post { onProgress(s) } }
    private fun screenOn() = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    private fun pause(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) try { Thread.sleep(150) } catch (_: InterruptedException) { return }
    }

    private fun waitFor(ms: Long, pred: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) { if (pred()) return true; pause(200) }
        return pred()
    }

    private fun packages(): List<String> {
        val out = mutableListOf<String>()
        fun has(p: String) = try { ctx.packageManager.getPackageInfo(p, 0); true } catch (_: Exception) { false }
        if (prefs.watchBusiness && has(WaListenerService.WAB)) out.add(WaListenerService.WAB)
        if (prefs.watchWhatsApp && has(WaListenerService.WA)) out.add(WaListenerService.WA)
        return out
    }

    private fun toChatsList(a: WaAccessibilityService, pkg: String): Boolean {
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        main.post { try { ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { } }
        if (!waitFor(6000) { a.whatsAppInFront() }) return false
        repeat(5) {
            if (a.readChatRows() != null) return true
            if (a.readOpenChat() != null) a.goBack() else a.clickExactText(listOf("chats", "gumzo"))
            pause(900)
        }
        return a.readChatRows() != null
    }

    private fun scanAll(): String {
        val a = a11y() ?: return "Scan: turn on SINNO accessibility first"
        if (!screenOn()) return "Scan: the screen is off – turn it on and try again"
        val pkgs = packages()
        if (pkgs.isEmpty()) return "Scan: WhatsApp is not installed or not watched"
        val quiet = SleepSchedule.inQuietHours(prefs) || SleepSchedule.skipNote(prefs) != null
        val windowH = prefs.scanHours.toDouble()
        val learned = AutoGreeting.learned(ctx)
        var scanned = 0; var found = 0; var already = 0; var opens = 0
        var stopped: String? = null
        val groupNames = setOf(GroupFlow.norm(GroupFlow.GROUP_1), GroupFlow.norm(GroupFlow.GROUP_2),
            GroupFlow.norm(prefs.groupCheckName))

        for (pkg in pkgs) {
            progress("Scan: opening ${if (pkg == WaListenerService.WAB) "WhatsApp Business" else "WhatsApp"}…")
            if (!toChatsList(a, pkg)) { stopped = "couldn't reach the chats list"; continue }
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
                    if (stop) break
                    val id = row.name + "|" + row.date
                    if (!seen.add(id)) continue
                    fresh++
                    val age = ageHours(row.date)
                    if (age != null && age > windowH) { oldRun++; continue }
                    oldRun = 0
                    scanned++
                    progress("Scan: $scanned chat(s) checked, $found unanswered…")
                    val key = store.keyForName(row.name, pkg)
                    val stored = store.chat(key)
                    val knownGroup = stored?.group == true || GroupFlow.norm(row.name) in groupNames
                    if (knownGroup && !prefs.groups) continue
                    val groupish = Regex("^[^:\\n]{1,40}: ").containsMatchIn(row.preview) && !row.outgoing
                    val everAnswered = stored?.answeredEver == true
                    val maybeGreeting = AutoGreeting.matchesKnown(row.preview, learned) || !everAnswered
                    var verdict = classify(row, prefs.scanIncludeGreeting, prefs.scanConfirmOpen, maybeGreeting)
                    if (groupish && !prefs.groups && verdict != Verdict.CHECK && prefs.scanConfirmOpen) verdict = Verdict.CHECK
                    var text = row.preview.trim()
                    var greetingOnly = false
                    if (verdict == Verdict.CHECK) {
                        if (opens >= MAX_OPENS) { stopped = "stopped opening chats after $MAX_OPENS"; verdict = Verdict.ANSWERED }
                        else {
                            opens++
                            val j = confirmByOpening(a, row.name, prefs.scanIncludeGreeting, everAnswered, learned)
                            if (j == null) verdict = Verdict.ANSWERED
                            else if (j.second) verdict = Verdict.ANSWERED          // a group chat and groups are off
                            else {
                                verdict = if (j.first.unanswered) Verdict.UNANSWERED else Verdict.ANSWERED
                                j.first.text?.let { text = it }
                                greetingOnly = j.first.greetingOnly
                            }
                        }
                    }
                    if (verdict == Verdict.UNANSWERED) {
                        if (store.waitingUnanswered().any { it.key == key }) { already++; continue }
                        store.noteScanFound(key, row.name, pkg, text.ifBlank { "(message)" }, greetingOnly)
                        store.log(row.name, "INFO", "Scan found an unanswered chat" + if (greetingOnly) " (only an auto-greeting followed)" else "")
                        found++
                    }
                }
                if (stop || oldRun >= 4) break
                scrolls++
                if (fresh == 0) emptyScrolls++ else emptyScrolls = 0
                if (!a.scrollForward()) emptyScrolls++
                pause(700)
            }
        }
        if (stop) stopped = "stopped by you"
        return summary(found, already, scanned, quiet, stopped)
    }

    // Open the chat, read its bubbles, go back. Pair(judge, isGroupAndSkipped); null if it could not be opened.
    private fun confirmByOpening(
        a: WaAccessibilityService, name: String, includeGreeting: Boolean, everAnswered: Boolean, learned: Set<String>
    ): Pair<Judge, Boolean>? {
        if (!a.clickChatsRow(name)) return null
        if (!waitFor(4000) { a.isChatInFront(name) }) { if (a.readChatRows() == null) a.goBack(); return null }
        pause(700)
        val chat = a.readOpenChat()
        val group = a.isLikelyGroupChat()
        val res = if (chat == null) null else Pair(judge(chat.messages, includeGreeting, everAnswered, learned), group && !prefs.groups)
        a.goBack()
        waitFor(3000) { a.readChatRows() != null }
        pause(400)
        return res
    }
}
