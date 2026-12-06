/*
 * File: ChatOpener.kt
 * Purpose: Open one WhatsApp chat by name for the scans (A045).
 * What it does: Uses the chats-list row when it is on screen, otherwise opens the chat by its
 *               number (wa.me-style link into WhatsApp / WhatsApp Business), otherwise goes to the
 *               chats list and types the name into WhatsApp's search. Waits until that chat is in
 *               front. Runs on a background thread; `stopped` lets a Stop tap end the wait early.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper

object ChatOpener {
    private val main = Handler(Looper.getMainLooper())

    private fun pause(ms: Long, stopped: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stopped()) try { Thread.sleep(150) } catch (_: InterruptedException) { return }
    }

    private fun waitFor(ms: Long, stopped: () -> Boolean, pred: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !stopped()) { if (pred()) return true; pause(200, stopped) }
        return pred()
    }

    private fun startOnMain(ctx: Context, i: Intent) {
        main.post { try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { } }
    }

    // Bring WhatsApp (this package) to its chats list
    fun toChatsList(ctx: Context, a: WaAccessibilityService, pkg: String, stopped: () -> Boolean): Boolean {
        if (a.readChatRows() != null && a.currentPkg() == pkg) return true
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        startOnMain(ctx, launch)
        if (!waitFor(6000, stopped) { a.whatsAppInFront() }) return false
        repeat(5) {
            if (a.readChatRows() != null) return true
            if (a.readOpenChat() != null) a.goBack() else a.clickExactText(listOf("chats", "gumzo"))
            pause(900, stopped)
        }
        return a.readChatRows() != null
    }

    fun open(ctx: Context, a: WaAccessibilityService, name: String, pkg: String, stopped: () -> Boolean): Boolean {
        if (a.isChatInFront(name)) return true
        // 1. The row is visible on the chats list
        if (a.readChatRows()?.any { it.name.equals(name, true) } == true && a.clickChatsRow(name)) {
            if (waitFor(4000, stopped) { a.isChatInFront(name) }) return true
        }
        // 2. By number
        val number = WaOpen.numberFromName(name)
        if (number != null) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$number"))
            if (pkg.isNotBlank()) i.setPackage(pkg)
            startOnMain(ctx, i)
            if (waitFor(6000, stopped) { a.isChatInFront(name) || a.readOpenChat() != null }) {
                if (a.isChatInFront(name)) return true
                // the header may show the number formatted differently: accept the same digits
                val shown = a.readOpenChat()?.name ?: ""
                if (shown.filter { it.isDigit() }.endsWith(number.takeLast(9))) return true
                a.goBack(); pause(500, stopped)
            }
        }
        // 3. WhatsApp's search on the chats list
        val p = pkg.ifBlank { WaListenerService.WAB }
        if (!toChatsList(ctx, a, p, stopped)) return false
        if (!a.clickSearchIcon()) return false
        pause(700, stopped)
        if (!a.setSearchText(name)) { a.goBack(); return false }
        pause(1200, stopped)
        val ok = a.clickChatsRow(name) || a.clickRowExact(name)
        if (ok && waitFor(4000, stopped) { a.isChatInFront(name) }) return true
        a.goBack(); pause(400, stopped); a.goBack()
        return false
    }
}
