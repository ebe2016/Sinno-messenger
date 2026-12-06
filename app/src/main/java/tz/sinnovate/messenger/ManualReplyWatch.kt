/*
 * File: ManualReplyWatch.kt
 * Purpose: After a Waiting row is opened, watch the WhatsApp chat for a manual reply (A026).
 * What it does: For a few minutes, reads the open chat through the accessibility service
 *               (same approach as beginWatchManualSend). When a new outgoing message appears
 *               that SINNO did not send, the row is marked green "replied by you" immediately.
 *               Auto-reply is not paused unless the admin turns that option on.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.os.Handler
import android.os.Looper

object ManualReplyWatch {
    const val WINDOW_MS = 5 * 60_000L
    private val main = Handler(Looper.getMainLooper())
    private var tick: Runnable? = null

    fun start(ctx: Context, chatKey: String, name: String) {
        stop()
        val app = ctx.applicationContext
        val until = System.currentTimeMillis() + WINDOW_MS
        val already = WaAccessibilityService.instance?.readOpenChat()
            ?.takeIf { it.name.equals(name, true) }
            ?.messages?.filter { it.first }?.map { it.second.trim() }?.toSet()
            ?: emptySet()
        val r = object : Runnable {
            override fun run() {
                if (System.currentTimeMillis() > until) { tick = null; return }
                val a11y = WaAccessibilityService.instance
                val chat = a11y?.readOpenChat()
                if (chat != null && chat.name.equals(name, true)) {
                    val outs = chat.messages.filter { it.first }.map { it.second.trim() }
                    val neu = outs.lastOrNull { it.isNotEmpty() && it !in already }
                    val entry = a11y.entryText()?.trim() ?: ""
                    val svc = WaListenerService.instance
                    if (neu != null && entry != neu && svc?.justSent(chatKey, name) != true &&
                        !AutoGreeting.matchesKnown(neu, AutoGreeting.learned(app))) {
                        val prefs = Prefs(app)
                        val store = ChatStore(app)
                        store.add(chatKey, "assistant", neu, prefs.historySize)
                        store.markReplied(chatKey, "replied by you")
                        store.log(name, "OUT", "[you] $neu")
                        AutoReplyLog.record(app, name, "SENT", "Replied by you")
                        svc?.onManualReply(chatKey, name)
                        tick = null
                        return
                    }
                }
                main.postDelayed(this, 500)
            }
        }
        tick = r
        main.postDelayed(r, 600)
    }

    fun stop() {
        tick?.let { main.removeCallbacks(it) }
        tick = null
    }

    fun open(ctx: Context, ch: ChatStore.Chat) {
        WaOpen.open(ctx, ch.number, ch.pkg, null)
        start(ctx, ch.key, ch.name)
        // A027: once WhatsApp has the chat on screen, SINNO can reply there if the
        // notification RemoteInput was cancelled by the open.
        Handler(Looper.getMainLooper()).postDelayed({
            WaListenerService.instance?.onOpenChatMaybeChanged()
        }, 900)
    }
}
