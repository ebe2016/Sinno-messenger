/*
 * File: GroupCheck.kt
 * Purpose: Walks through people who have written in, and adds them to a WhatsApp group
 *          (or checks whether they are already in it).
 * What it does: Opens each 1-to-1 chat, looks for WhatsApp's "Add to group" (or the Swahili
 *               wording), picks the target group, and records added / already in / invite sent /
 *               failed. If adding is blocked (privacy, invite-only, or any other failure) and
 *               the setting is on, it sends the group invite link once (WhatsApp's own Send
 *               invite button when it is there, otherwise a typed message). Joined people are
 *               remembered per group and skipped next time; invite-sent people are retried on
 *               the next run but not invited again. Never runs while the screen is off.
 *               Delays between contacts so WhatsApp is less likely to restrict the account.
 * Created: 2026-12-05 (ver009)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.concurrent.CountDownLatch

class GroupCheck(
    private val ctx: Context,
    private val prefs: Prefs,
    private val store: ChatStore,
    private val onProgress: (String) -> Unit,
    private val onDone: (String) -> Unit
) {
    data class Row(val name: String, val outcome: String, val detail: String)

    @Volatile var running = false
        private set
    @Volatile private var stop = false

    private val main = Handler(Looper.getMainLooper())
    private val rnd = Random()

    private val addLabels = listOf("add to group", "ongeza kwenye kikundi")
    private val alreadyWords = listOf(
        "already in group", "already a member", "already a participant", "already added",
        "tayari yuko", "yupo kwenye kikundi"
    )
    private val inviteBtn = listOf(
        "send invite", "invite to group via link", "invite to group", "invite via link",
        "tuma mwaliko", "alika kwenye kikundi", "alika kupitia kiungo"
    )
    private val cantAdd = listOf(
        "can't add", "cannot add", "can't be added", "could not add", "unable to add",
        "only invite", "invite only", "via link", "privacy",
        "haiwezi kuongeza", "hakuwezi", "alika tu", "kiungo tu"
    )
    private val confirmAdd = listOf("add", "ongeza", "invite", "alika", "ok", "sawa")

    fun requestStop() { stop = true }

    fun start() {
        if (running) return
        running = true
        stop = false
        Thread({ run() }, "group-check").start()
    }

    private fun a11y(): WaAccessibilityService? = WaAccessibilityService.instance

    private fun screenOn(): Boolean {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isInteractive
    }

    private fun sleep(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) {
            try { Thread.sleep(200) } catch (_: InterruptedException) { return }
        }
    }

    private fun waitFor(ms: Long, pred: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stop) {
            if (pred()) return true
            sleep(200)
        }
        return pred()
    }

    private fun delayBetween() {
        var a = prefs.groupDelayMin
        var b = prefs.groupDelayMax
        if (a > b) { val t = a; a = b; b = t }
        val sec = if (a == b) a else a + rnd.nextInt(b - a + 1)
        sleep(sec * 1000L)
    }

    private fun run() {
        val group = prefs.groupCheckName.trim()
        if (group.isEmpty()) {
            finish("Set the group name in the gear first.")
            return
        }
        val a11y = a11y()
        if (a11y == null) {
            finish("Turn on SINNO accessibility first.")
            return
        }
        if (!screenOn()) {
            finish("The screen is off – turn it on and try again.")
            return
        }
        SleepSchedule.skipNote(prefs)?.let { finish(it); return }

        val people = store.allPeople()
        val skipped = people.filter { store.isJoined(group, it.number, it.name) }
        val todo = people.filter { !store.isJoined(group, it.number, it.name) }
        val rows = mutableListOf<Row>()
        var i = 0
        progress("Skipping ${skipped.size} already joined. Starting ${todo.size} contact(s)…")

        for (p in todo) {
            if (stop) { rows.add(Row(p.name, "stopped", "stopped by you")); break }
            if (!screenOn()) { rows.add(Row(p.name, "failed", "screen is off")); break }
            val sleepStop = SleepSchedule.skipNote(prefs)
            if (sleepStop != null) { rows.add(Row(p.name, "stopped", sleepStop)); break }
            i++
            progress("$i/${todo.size} – ${p.name} – working…  (Skipping ${skipped.size} already joined)")
            val row = try { processOne(p, group, a11y) } catch (e: Exception) {
                Row(p.name, "failed", e.message ?: "error")
            }
            rows.add(row)
            val extra = (if (row.detail.isNotBlank()) " (${row.detail})" else "") +
                "  (Skipping ${skipped.size} already joined)"
            progress("$i/${todo.size} – ${p.name} – ${row.outcome}$extra")
            if (stop || !screenOn()) break
            if (i < todo.size) delayBetween()
        }

        val report = buildReport(group, skipped.size, rows, stop)
        store.saveGroupReport(report)
        store.log("-", "INFO", "Group check: $group – " +
            "added ${rows.count { it.outcome == "added" }}, " +
            "already ${rows.count { it.outcome == "already in group" }}, " +
            "invited ${rows.count { it.outcome == "invite sent" }}, " +
            "failed ${rows.count { it.outcome == "failed" }}")
        finish(report)
    }

    private fun processOne(p: ChatStore.Chat, group: String, a11y: WaAccessibilityService): Row {
        val number = p.number ?: WaOpen.numberFromName(p.name)
        if (number == null) return Row(p.name, "failed", "no phone number – cannot open the chat")

        // Open the 1-to-1 chat (no pre-typed text)
        main.post { WaOpen.open(ctx, number, p.pkg, null) }
        if (!waitFor(12_000) { a11y.readOpenChat() != null }) {
            return Row(p.name, "failed", "chat did not open in time")
        }
        sleep(800)

        if (!a11y.clickContactName()) {
            return Row(p.name, "failed", "could not open contact info")
        }
        if (!waitFor(8_000) { a11y.findPhrase(addLabels) != null || a11y.screenWords().isNotBlank() }) {
            backToChat(a11y)
            return Row(p.name, "failed", "contact info did not open")
        }

        // Scroll to "Add to group"
        var foundAdd = a11y.findPhrase(addLabels) != null
        repeat(8) {
            if (foundAdd || stop) return@repeat
            a11y.scrollForward(); sleep(400)
            foundAdd = a11y.findPhrase(addLabels) != null
        }
        if (!foundAdd) {
            backToChat(a11y)
            return Row(p.name, "failed", "Add to group was not found")
        }
        if (!a11y.clickPhrase(addLabels)) {
            backToChat(a11y)
            return Row(p.name, "failed", "could not tap Add to group")
        }
        sleep(1000)

        // Find the target group, scrolling if needed
        var state = a11y.groupRowState(group)
        repeat(10) {
            if (state != null || stop) return@repeat
            a11y.scrollForward(); sleep(400)
            state = a11y.groupRowState(group)
        }
        if (state == "already" || alreadyOnScreen(a11y)) {
            store.markJoined(group, number, p.name, "already")
            backToChat(a11y)
            return Row(p.name, "already in group", "")
        }
        if (state == null && a11y.findPhrase(listOf(group)) == null) {
            backToChat(a11y)
            return Row(p.name, "failed", "group \"$group\" was not in the list")
        }

        if (prefs.groupCheckOnly) {
            backToChat(a11y)
            return Row(p.name, "failed", "not in group (check only – not added)")
        }

        // Try to add
        if (!a11y.clickPhrase(listOf(group))) {
            backToChat(a11y)
            return maybeInvite(p, number, group, a11y, "could not tap the group")
        }
        sleep(1200)
        // Confirm dialog if any
        a11y.clickPhrase(confirmAdd)
        sleep(1200)

        val words = a11y.screenWords()
        when {
            alreadyWords.any { words.contains(it) } -> {
                store.markJoined(group, number, p.name, "already")
                backToChat(a11y)
                return Row(p.name, "already in group", "")
            }
            cantAdd.any { words.contains(it) } || inviteBtn.any { words.contains(it) } -> {
                return maybeInvite(p, number, group, a11y, "privacy or invite-only")
            }
            words.contains("add") && words.contains("fail") -> {
                return maybeInvite(p, number, group, a11y, "WhatsApp would not add them")
            }
            else -> {
                // Assume success if no error wording appeared
                store.markJoined(group, number, p.name, "added")
                backToChat(a11y)
                return Row(p.name, "added", "")
            }
        }
    }

    private fun alreadyOnScreen(a11y: WaAccessibilityService): Boolean {
        val w = a11y.screenWords()
        return alreadyWords.any { w.contains(it) }
    }

    private fun maybeInvite(
        p: ChatStore.Chat, number: String, group: String,
        a11y: WaAccessibilityService, why: String
    ): Row {
        if (!prefs.groupInviteOnFail) {
            backToChat(a11y)
            return Row(p.name, "failed", why)
        }
        if (store.isInvited(group, number, p.name)) {
            backToChat(a11y)
            return Row(p.name, "failed", "$why – invite already sent in an earlier run")
        }
        val link = prefs.groupInviteLink
        if (link.isBlank()) {
            backToChat(a11y)
            return Row(p.name, "failed", "$why – no invite link set")
        }

        // Prefer WhatsApp's own invite button if it is on screen
        val usedBtn = a11y.clickPhrase(inviteBtn)
        if (usedBtn) {
            sleep(1500)
            // Some versions still need a Send tap
            a11y.clickPhrase(listOf("send", "tuma", "invite", "alika"))
            sleep(800)
            store.markInvited(group, number, p.name)
            backToChat(a11y)
            return Row(p.name, "invite sent", "via WhatsApp invite button")
        }

        // Fall back: open the chat and send the template once
        backToChat(a11y)
        sleep(600)
        main.post { WaOpen.open(ctx, number, p.pkg, null) }
        if (!waitFor(10_000) { a11y.readOpenChat() != null }) {
            return Row(p.name, "failed", "$why – could not reopen the chat to send the invite")
        }
        sleep(500)
        val msg = prefs.groupInviteTemplate
            .replace("{name}", p.name.substringBefore(" ").ifBlank { p.name })
            .replace("{link}", link)
        var sent = false
        var err = "no response"
        val done = CountDownLatch(1)
        main.post {
            a11y.fillAndSend(msg, true) { r ->
                sent = r == "Sent"
                err = r
                done.countDown()
            }
        }
        try { done.await(15, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { }
        if (sent) {
            store.markInvited(group, number, p.name)
            return Row(p.name, "invite sent", "via chat message")
        }
        return Row(p.name, "failed", "$why – invite not sent ($err)")
    }

    private fun backToChat(a11y: WaAccessibilityService) {
        repeat(4) {
            a11y.goBack()
            sleep(350)
            if (a11y.readOpenChat() != null) return
        }
    }

    private fun progress(s: String) { main.post { onProgress(s) } }

    private fun finish(report: String) {
        running = false
        main.post { onDone(report) }
    }

    private fun buildReport(group: String, skipped: Int, rows: List<Row>, stopped: Boolean): String {
        val fmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.US)
        fun sect(title: String, want: String) = buildString {
            val list = rows.filter { it.outcome == want }
            append("\n$title (${list.size})\n")
            if (list.isEmpty()) append("  (none)\n")
            else list.forEach { append("  • ${it.name}" + if (it.detail.isBlank()) "\n" else " – ${it.detail}\n") }
        }
        return buildString {
            append("WhatsApp group check: $group\n")
            append(fmt.format(Date()) + " (Africa/Dar es Salaam)\n")
            if (stopped) append("Stopped early by you, or the screen went off.\n")
            append("Skipped $skipped already joined (not opened this run).\n")
            append("Processed ${rows.size} contact(s).\n")
            append(sect("Added", "added"))
            append(sect("Already in group", "already in group"))
            append(sect("Invite sent", "invite sent"))
            append(sect("Failed", "failed"))
            val other = rows.filter { it.outcome !in listOf("added", "already in group", "invite sent", "failed") }
            if (other.isNotEmpty()) {
                append("\nOther (${other.size})\n")
                other.forEach { append("  • ${it.name} – ${it.outcome}" + if (it.detail.isBlank()) "\n" else " – ${it.detail}\n") }
            }
            append("\nNote: Adding many people to a WhatsApp group in a short time can lead WhatsApp to restrict the account. The delay between contacts is there to lower that risk.\n")
        }
    }
}
