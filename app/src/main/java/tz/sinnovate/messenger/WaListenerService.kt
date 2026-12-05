/*
 * File: WaListenerService.kt
 * Purpose: The engine of SINNO MESSENGER - reads WhatsApp notifications and replies through them.
 * What it does: Listens to WhatsApp / WhatsApp Business notifications, pulls out new incoming
 *               messages, applies the rules (on/off, backup mode, groups, filters, quiet hours,
 *               pauses, hourly cap), waits a random human-like "reading" time, asks the chosen
 *               AI, waits a typing time based on reply length, then sends the reply using the
 *               notification's own Reply button. It stops for a chat when you reply or open it
 *               yourself.
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.random.Random

class WaListenerService : NotificationListenerService() {

    companion object {
        const val WA = "com.whatsapp"
        const val WAB = "com.whatsapp.w4b"

        // Lets the main screen show whether the listener is running
        @Volatile
        var connected = false
    }

    // One chat waiting for (or being given) a reply
    private class Pending(val chatKey: String, var chatName: String, val isGroup: Boolean) {
        var timer: Runnable? = null
        var cancelled = false
        val firstAt = System.currentTimeMillis()
    }

    // One message read from a notification
    private data class WaMsg(val text: String, val time: Long, val sender: String?, val self: Boolean)

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private lateinit var store: ChatStore

    private val waiting = HashMap<String, Pending>()            // chats waiting to "read"
    private val working = HashMap<String, Pending>()            // chats whose reply is being written/typed
    private val latestAction = HashMap<String, Notification.Action>()
    private val lastSeen = HashMap<String, Long>()
    private val lastText = HashMap<String, String>()
    private val pausedUntil = HashMap<String, Long>()
    private val sentByUsAt = HashMap<String, Long>()
    private val sentTimes = HashMap<String, MutableList<Long>>()
    private val sbnToChat = HashMap<String, String>()
    private val chatNames = HashMap<String, String>()
    private var startedAt = System.currentTimeMillis()

    // [P001] Service start-up
    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        store = ChatStore(this)
    }

    // [P002] Listener connected: ignore anything older than this moment
    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        startedAt = System.currentTimeMillis()
        store.log("-", "INFO", "Listener connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
        store.log("-", "INFO", "Listener disconnected")
    }

    // [P003] A notification appeared or was updated
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            handlePosted(sbn)
        } catch (e: Exception) {
            store.log("-", "ERR", "Read failed: ${e.message}")
        }
    }

    // [P004] Read a WhatsApp notification and pass new incoming messages on
    private fun handlePosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg == WA && !prefs.watchWhatsApp) return
        if (pkg == WAB && !prefs.watchBusiness) return
        if (pkg != WA && pkg != WAB) return

        val n = sbn.notification
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val action = findReplyAction(n) ?: return       // only real chat notifications have Reply
        val ex = n.extras

        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val convTitle = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val groupFlag = Build.VERSION.SDK_INT >= 28 &&
            ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val isGroup = groupFlag || !convTitle.isNullOrBlank()
        val chatName = if (!convTitle.isNullOrBlank()) convTitle else title
        val chatKey = pkg + "|" + (sbn.tag ?: chatName)

        sbnToChat[sbn.key] = chatKey
        chatNames[chatKey] = chatName
        latestAction[chatKey] = action

        val msgs = readMessages(ex)
        val incoming = mutableListOf<String>()
        if (msgs.isNotEmpty()) {
            // [P005] Messaging-style notification: take only messages newer than last time
            val since = lastSeen[chatKey] ?: (startedAt - 60_000)
            var newest = since
            for (m in msgs) {
                if (m.time <= since) continue
                if (m.time > newest) newest = m.time
                if (m.self) {
                    val ours = System.currentTimeMillis() - (sentByUsAt[chatKey] ?: 0L) < 30_000
                    if (!ours) userTookOver(chatKey, chatName, "you replied yourself")
                    incoming.clear()                       // anything before your reply is answered
                } else {
                    incoming.add(if (isGroup && m.sender != null) "${m.sender}: ${m.text}" else m.text)
                }
            }
            lastSeen[chatKey] = newest
        } else {
            // [P006] Simple notification: use the text, skipping repeats and old ones
            if (sbn.postTime < startedAt) return
            val t = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
            if (lastText[chatKey] == t) return
            lastText[chatKey] = t
            incoming.add(t)
        }
        if (incoming.isNotEmpty()) onIncoming(chatKey, chatName, isGroup, incoming)
    }

    // [P007] Find the notification's Reply button (the action that takes typed text)
    private fun findReplyAction(n: Notification): Notification.Action? {
        val actions = n.actions ?: return null
        return actions.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
    }

    // [P008] Pull individual messages out of a messaging-style notification
    @Suppress("DEPRECATION")
    private fun readMessages(ex: Bundle): List<WaMsg> {
        val arr = ex.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        var selfName = ex.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()
        if (Build.VERSION.SDK_INT >= 28) {
            val me = ex.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON)
            if (me?.name != null) selfName = me.name.toString()
        }
        val out = mutableListOf<WaMsg>()
        for (p in arr) {
            val b = p as? Bundle ?: continue
            val text = b.getCharSequence("text")?.toString() ?: continue
            val time = b.getLong("time")
            var sender = b.getCharSequence("sender")?.toString()
            if (sender == null && Build.VERSION.SDK_INT >= 28) {
                sender = b.getParcelable<Person>("sender_person")?.name?.toString()
            }
            val self = sender == null || (selfName != null && sender == selfName)
            out.add(WaMsg(text, time, sender, self))
        }
        return out.sortedBy { it.time }
    }

    // [P009] New messages arrived for a chat: log them, check rules, (re)start the reading timer
    private fun onIncoming(chatKey: String, chatName: String, isGroup: Boolean, texts: List<String>) {
        texts.forEach {
            store.log(chatName, "IN", it)
            store.add(chatKey, "user", it, prefs.historySize)
        }
        val why = skipReason(chatKey, chatName, isGroup)
        if (why != null) {
            store.log(chatName, "SKIP", why)
            return
        }
        val p = waiting[chatKey] ?: Pending(chatKey, chatName, isGroup).also { waiting[chatKey] = it }
        p.chatName = chatName
        p.timer?.let { main.removeCallbacks(it) }

        // Random reading delay, restarted on each new message but never beyond twice the maximum
        val now = System.currentTimeMillis()
        var delay = rnd(prefs.readMin, prefs.readMax) * 1000L
        val cap = p.firstAt + prefs.readMax * 2000L
        if (now + delay > cap) delay = maxOf(3000L, cap - now)
        val r = Runnable { think(p) }
        p.timer = r
        main.postDelayed(r, delay)
    }

    // [P010] All the reasons not to reply right now (null = go ahead)
    private fun skipReason(chatKey: String, chatName: String, isGroup: Boolean): String? {
        if (!prefs.enabled) return "auto-reply is off"
        if (prefs.coexistActive) return "backup mode: Cloud API bot is active"
        if (isGroup && !prefs.groups) return "group chat (groups are off)"
        val name = chatName.lowercase()
        if (listOf(prefs.ignoreList).anyMatch(name)) return "chat is on the ignore list"
        if (prefs.onlyList.isNotBlank() && !listOf(prefs.onlyList).anyMatch(name)) return "chat is not on the reply-only list"
        val until = pausedUntil[chatKey] ?: 0L
        if (System.currentTimeMillis() < until) return "paused after you took over"
        if (inQuietHours()) return "quiet hours"
        val hour = recentSends(chatKey)
        if (hour >= prefs.maxPerHour) return "hourly reply limit reached"
        return null
    }

    private fun List<String>.anyMatch(name: String): Boolean =
        this.flatMap { it.split(",") }.map { it.trim().lowercase() }
            .any { it.isNotEmpty() && name.contains(it) }

    private fun inQuietHours(): Boolean {
        if (!prefs.quietOn) return false
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val s = prefs.quietStart
        val e = prefs.quietEnd
        return if (s == e) false else if (s < e) h in s until e else (h >= s || h < e)
    }

    private fun recentSends(chatKey: String): Int {
        val list = sentTimes.getOrPut(chatKey) { mutableListOf() }
        val cutoff = System.currentTimeMillis() - 3_600_000
        list.removeAll { it < cutoff }
        return list.size
    }

    // [P011] Reading time is over: ask the AI in the background
    private fun think(p: Pending) {
        if (waiting[p.chatKey] === p) waiting.remove(p.chatKey)
        if (p.cancelled) return
        val why = skipReason(p.chatKey, p.chatName, p.isGroup)
        if (why != null) {
            store.log(p.chatName, "SKIP", why)
            return
        }
        working[p.chatKey] = p
        val hist = store.history(p.chatKey)
        val system = prefs.systemPrompt + "\n" + if (p.isGroup)
            "This is a WhatsApp group named \"${p.chatName}\"; each message starts with the sender's name."
        else
            "You are chatting with \"${p.chatName}\"."
        io.execute {
            try {
                val (prov, text) = AiClient.askWithFallback(prefs, system, hist)
                main.post { typeThenSend(p, prov, text) }
            } catch (e: Exception) {
                main.post {
                    if (working[p.chatKey] === p) working.remove(p.chatKey)
                    store.log(p.chatName, "ERR", "AI failed: ${e.message}")
                }
            }
        }
    }

    // [P012] Wait a typing time that fits the reply length, then send
    private fun typeThenSend(p: Pending, provider: String, text: String) {
        if (p.cancelled) return
        val cps = rnd(prefs.cpsMin, prefs.cpsMax).coerceAtLeast(1)
        val typing = (text.length * 1000L / cps + Random.nextLong(500, 2500)).coerceIn(2000L, 45_000L)
        main.postDelayed({ send(p, provider, text) }, typing)
    }

    // [P013] Put the reply into the notification's Reply box and send it
    private fun send(p: Pending, provider: String, text: String) {
        if (working[p.chatKey] === p) working.remove(p.chatKey)
        if (p.cancelled) return
        val why = skipReason(p.chatKey, p.chatName, p.isGroup)
        if (why != null) {
            store.log(p.chatName, "SKIP", why)
            return
        }
        val action = latestAction[p.chatKey]
        val inputs = action?.remoteInputs
        if (action == null || inputs.isNullOrEmpty()) {
            store.log(p.chatName, "ERR", "Reply button no longer available")
            return
        }
        try {
            val results = Bundle()
            inputs.forEach { results.putCharSequence(it.resultKey, text) }
            val intent = Intent()
            RemoteInput.addResultsToIntent(inputs, intent, results)
            sentByUsAt[p.chatKey] = System.currentTimeMillis()
            action.actionIntent.send(this, 0, intent)
            sentTimes.getOrPut(p.chatKey) { mutableListOf() }.add(System.currentTimeMillis())
            store.add(p.chatKey, "assistant", text, prefs.historySize)
            store.log(p.chatName, "OUT", "[${AiClient.label(provider)}] $text")
        } catch (e: PendingIntent.CanceledException) {
            store.log(p.chatName, "ERR", "Reply button expired (notification was cleared)")
        } catch (e: Exception) {
            store.log(p.chatName, "ERR", "Send failed: ${e.message}")
        }
    }

    // [P014] You took over a chat: cancel any pending reply and pause the chat
    private fun userTookOver(chatKey: String, chatName: String, reason: String) {
        var hadPending = false
        waiting.remove(chatKey)?.let { it.cancelled = true; it.timer?.let { r -> main.removeCallbacks(r) }; hadPending = true }
        working.remove(chatKey)?.let { it.cancelled = true; hadPending = true }
        val mins = prefs.pauseMinutes
        if (mins > 0) pausedUntil[chatKey] = System.currentTimeMillis() + mins * 60_000L
        store.log(chatName, "INFO", "Paused $mins min: $reason" + if (hadPending) " (pending reply cancelled)" else "")
    }

    // [P015] A notification was cleared: opening it or reading the chat elsewhere means a person took over
    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: NotificationListenerService.RankingMap?,
        reason: Int
    ) {
        if (sbn == null) return
        val chatKey = sbnToChat.remove(sbn.key) ?: return
        val ours = System.currentTimeMillis() - (sentByUsAt[chatKey] ?: 0L) < 30_000
        if (ours) return
        val name = chatNames[chatKey] ?: chatKey.substringAfter("|")
        when (reason) {
            NotificationListenerService.REASON_CLICK -> userTookOver(chatKey, name, "you opened the chat")
            NotificationListenerService.REASON_APP_CANCEL,
            NotificationListenerService.REASON_APP_CANCEL_ALL ->
                if (waiting.containsKey(chatKey) || working.containsKey(chatKey))
                    userTookOver(chatKey, name, "chat was read elsewhere")
        }
    }

    // Random whole number between a and b (in any order)
    private fun rnd(a: Int, b: Int): Int {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return if (lo == hi) lo else Random.nextInt(lo, hi + 1)
    }
}
