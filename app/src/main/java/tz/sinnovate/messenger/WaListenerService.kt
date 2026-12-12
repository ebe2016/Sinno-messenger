/*
 * File: WaListenerService.kt
 * Purpose: The engine of SINNO MESSENGER - reads WhatsApp notifications and replies through them.
 * What it does: Listens to WhatsApp / WhatsApp Business notifications, pulls out new incoming
 *               messages, applies the rules (on/off, backup mode, groups, filters, quiet hours,
 *               pauses, hourly cap), waits a random human-like "reading" time, asks the chosen
 *               AI, waits a typing time based on reply length, then sends the reply using the
 *               notification's own Reply button. It stops for a chat when you reply or open it
 *               yourself.
 *               ver003: records every chat still waiting for a reply (and why) for the Unanswered
 *               screen, lets that screen ask for an immediate AI reply, and can show the AI the
 *               photos WhatsApp auto-downloaded for photo messages.
 *               ver004: gives the AI the live svt.ac.tz course list, puts chats the AI hands over
 *               on the "Officer to respond" list, and hosts the floating SINNO-MSG icon.
 *               ver005: pause / "sent by SINNO" marks by chat name, for replies made on the open chat.
 * Created: 2026-12-05 (ver003 and ver004 changes 2026-12-05)
 */
package tz.sinnovate.messenger

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.PowerManager
import android.app.Person
import android.app.RemoteInput
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors
import kotlin.random.Random

class WaListenerService : NotificationListenerService() {

    companion object {
        const val WA = "com.whatsapp"
        const val WAB = "com.whatsapp.w4b"
        const val RECOVER_WINDOW_MS = 6 * 3_600_000L     // A048

        // Lets the main screen show whether the listener is running
        @Volatile
        var connected = false

        // The running service, so the Unanswered screen can ask for an immediate reply
        @Volatile
        var instance: WaListenerService? = null
    }

    // One chat waiting for (or being given) a reply
    private class Pending(
        val chatKey: String, var chatName: String, val isGroup: Boolean, val pkg: String,
        val force: Boolean = false, val approvedByTap: Boolean = false,
        var viaScreen: Boolean = false
    ) {
        var timer: Runnable? = null
        var cancelled = false
        var officer = false
        var onDone: ((String) -> Unit)? = null
        val firstAt = System.currentTimeMillis()
        var sendAt = 0L          // A018: when the reply is due (one random delay per reply)
        var gathered = 0         // A018: unanswered customer messages the AI was given
        var regathers = 0        // A018: times the reply was redone because new messages arrived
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
    private val chatGroup = HashMap<String, Boolean>()
    private val chatPkg = HashMap<String, String>()
    private val pausedByName = HashMap<String, Long>()   // ver005: pauses set from the open chat
    private val sentByName = HashMap<String, Long>()     // ver005: SINNO replied on the open chat
    private val photoMsgs = mutableListOf<Pair<String, Long>>()   // (chat, time) of recent photo messages
    private var startedAt = System.currentTimeMillis()
    private var bubble: FloatingBubble? = null
    @Volatile private var lastChatKey: String? = null
    private val screenDraft = HashMap<String, String>()
    private val sending = HashSet<String>()
    @Volatile private var lastOpenCheck = 0L

    // [P001] Service start-up
    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        store = ChatStore(this)
        instance = this
        // Start the floating icon as soon as the service exists so it comes back after a restart
        if (bubble == null) bubble = FloatingBubble(this).also { it.start() }
        LockNotify.sync(this)
        FeatureGestures.sync(this)   // A074: shake / phone-screenshot watchers, when switched on
        main.post {
            bindActionsFromActive()
            catchUpWaiting("service-start")
        }
    }

    override fun onDestroy() {
        bubble?.stop(); bubble = null
        LockNotify.cancel(this)
        FeatureGestures.stop(this)
        if (instance === this) instance = null
        super.onDestroy()
    }

    // [P002] Listener connected
    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        instance = this
        startedAt = System.currentTimeMillis()
        store.log("-", "INFO", "Listener connected")
        if (bubble == null) bubble = FloatingBubble(this).also { it.start() }
        LockNotify.sync(this)
        // A023: rebuild Reply actions from notifications still on the shade, then
        // catch up Waiting chats (including ones older than startedAt).
        main.post {
            bindActionsFromActive()
            recoverActiveNotifications()
            GroupGuardUpgrade.purgeIfNeeded(this)
            rearmPersistedJobs()
            catchUpWaiting("listener-connected")
            GroupAddAfterReply.resume(this)
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
        store.log("-", "INFO", "Listener disconnected")
        // Keep the floating icon up; it is stopped in onDestroy when the service itself goes away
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

    // A048: after an update / restart / reconnect, read the customer messages that are still in
    // WhatsApp notifications (they arrived while the app was not listening)
    private fun recoverActiveNotifications() {
        val list = try { activeNotifications } catch (_: Exception) { return }
        var n = 0
        for (sbn in list) {
            try { handlePosted(sbn, recover = true); n++ } catch (_: Exception) { }
        }
        if (n > 0) store.log("-", "INFO", "Re-read $n WhatsApp notification(s) after the listener connected")
    }

    // [P004] Read a WhatsApp notification and pass new incoming messages on
    // A048: recover = true when re-reading notifications that were already on the shade when the
    // listener (re)connected (after an update, a restart or a phone that was offline)
    private fun handlePosted(sbn: StatusBarNotification, recover: Boolean = false) {
        val pkg = sbn.packageName
        if (pkg == WA && !prefs.watchWhatsApp) return
        if (pkg == WAB && !prefs.watchBusiness) return
        if (pkg != WA && pkg != WAB) return

        val n = sbn.notification
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val ex = n.extras
        // A044: a chat notification without a Reply button (some ad / business chats) is still a
        // customer message that must reach Waiting; only the Reply route is missing then.
        val action = findReplyAction(n)
        if (action == null && !(n.category == Notification.CATEGORY_MESSAGE && readMessages(ex).isNotEmpty())) return

        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val convTitle = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val chatName = if (!convTitle.isNullOrBlank()) convTitle else title
        val chatKey = pkg + "|" + (sbn.tag ?: chatName)
        val msgsEarly = readMessages(ex)
        val isGroup = detectGroup(ex, n, sbn, chatName, msgsEarly, store.chat(chatKey)?.group == true)

        sbnToChat[sbn.key] = chatKey
        chatNames[chatKey] = chatName
        chatGroup[chatKey] = isGroup
        chatPkg[chatKey] = pkg
        if (action != null) latestAction[chatKey] = action

        val msgs = msgsEarly
        val incoming = mutableListOf<Pair<String, Long>>()
        if (msgs.isNotEmpty()) {
            // [P005] Messaging-style notification: take only messages newer than last time
            // A048: the first look at a chat since the app started accepts the last 6 hours, not only
            // messages newer than the app's start. A message delivered late (phone offline, app being
            // updated) keeps its old WhatsApp timestamp and used to be dropped here.
            val since = lastSeen[chatKey] ?: (System.currentTimeMillis() - RECOVER_WINDOW_MS)
            var newest = since
            // A044: first customer message of a new chat; an outgoing message right after it is the
            // WhatsApp Business auto-greeting, not a reply, so it must not clear the customer's message
            val stored = store.chat(chatKey)
            val newChat = stored?.answeredEver != true
            val firstIn = listOfNotNull(
                msgs.filter { !it.self }.minOfOrNull { it.time },
                stored?.pending?.minOfOrNull { it.time }
            ).minOrNull()
            val learned = AutoGreeting.learned(this)
            // When SINNOGRAM first saw this customer's message (late delivery makes it differ from WhatsApp's time)
            val receivedAt = stored?.firstSeen?.takeIf { it > 0L } ?: sbn.postTime
            val doneAt = maxOf(stored?.repliedAt ?: 0L, stored?.answeredAt ?: 0L)
            val seenTimes = stored?.pending?.map { it.time }?.toSet() ?: emptySet()
            var prevGreeting = false; var prevTime = 0L; var chain = 0
            for (m in msgs) {
                if (m.time <= since) continue
                // A048: already answered / already on Waiting (the notification repeats its history)
                if (m.time <= doneAt) continue
                if (!m.self && m.time in seenTimes) { if (m.time > newest) newest = m.time; continue }
                if (m.time > newest) newest = m.time
                if (m.self) {
                    val now = System.currentTimeMillis()
                    val ours = now - (sentByUsAt[chatKey] ?: 0L) < 30_000 || now - (sentByName[chatName] ?: 0L) < 60_000
                    val greet = !ours && (
                        AutoGreeting.isGreeting(m.text, m.time, firstIn, newChat, learned, receivedAt) ||
                            AutoGreeting.continuesBurst(prevGreeting, prevTime, m.time, chain))
                    if (greet) {
                        chain = if (prevGreeting && m.time - prevTime in 0L..AutoGreeting.BURST_GAP_MS) chain + 1 else 1
                        prevGreeting = true; prevTime = m.time
                        if (!AutoGreeting.matchesKnown(m.text, learned)) AutoGreeting.noteCandidate(this, chatKey, m.text)
                        store.noteGreeting(chatKey, m.text)
                        store.backup("GREETING", chatName, m.text)
                        store.log(chatName, "INFO", "Ignored a WhatsApp auto-greeting (not a reply): ${m.text.take(60)}")
                        continue
                    }
                    prevGreeting = false
                    if (!ours) {
                        if (!recover) userTookOver(chatKey, chatName, "you replied yourself")
                        store.add(chatKey, "assistant", m.text, prefs.historySize)
                        store.markReplied(chatKey, "replied by you")
                    }
                    incoming.clear()                       // anything before your reply is answered
                } else {
                    prevGreeting = false
                    val t = if (isGroup && m.sender != null) "${m.sender}: ${m.text}" else m.text
                    incoming.add(Pair(t, m.time))
                }
            }
            lastSeen[chatKey] = newest
        } else {
            // [P006] Simple notification: use the text, skipping repeats and old ones
            if (sbn.postTime < startedAt) return
            val t = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
            if (lastText[chatKey] == t) return
            lastText[chatKey] = t
            incoming.add(Pair(t, sbn.postTime))
        }
        if (incoming.isNotEmpty()) onIncoming(chatKey, chatName, isGroup, pkg, incoming)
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

    // [P009] New messages arrived for a chat: log them, record them as waiting, check rules,
    // (re)start the reading timer
    private fun onIncoming(chatKey: String, chatName: String, isGroup: Boolean, pkg: String,
                           itemsIn: List<Pair<String, Long>>) {
        // A070: first message ever from this chat (for the customer segment and the first-contact menu)
        val firstContact = store.chat(chatKey) == null
        // A070: an ID number typed during the in-chat registration is masked before it is logged or stored
        val items = if (isGroup) itemsIn else itemsIn.map { (t, time) -> Pair(CustomerFlow.maskForLog(this, chatKey, t), time) }
        val lastRaw = itemsIn.lastOrNull()?.first ?: ""
        items.forEach { (t, time) ->
            store.log(chatName, "IN", t)
            store.add(chatKey, "user", t, maxOf(prefs.historySize, 30))
            if (ImageUtil.isPhotoText(t)) synchronized(photoMsgs) { photoMsgs.add(Pair(chatKey, time)) }
        }
        lastChatKey = chatKey
        // A026: group chats stay off the Waiting list when that option is on (still logged)
        store.noteIncoming(chatKey, chatName, pkg, isGroup, items)
        if (isGroup) store.markGroup(chatKey)
        if (prefs.hideGroupFromWaiting(isGroup)) {
            store.log(chatName, "SKIP", "group chat (groups are off; hidden from Waiting)")
            store.noteReason(chatKey, GroupGuard.GROUPS_OFF)
            return
        }
        val why = skipReason(chatKey, chatName, isGroup)
        if (why != null) {
            store.log(chatName, "SKIP", why)
            // A044: quiet hours / sleep / pause HOLD the reply (queued for when they end) instead of
            // leaving it with only a reason and no job
            val hold = why.lowercase().let { it.contains("quiet") || it.contains("sleep") || it.startsWith("paused until") }
            if (hold) deferStored(chatKey, chatName, isGroup, pkg, why) else store.noteReason(chatKey, why)
            return
        }
        // A070: customer buttons (menu number, keyword, registration form, first-contact menu); off by default
        if (!isGroup && prefs.cbOn && customerButtons(chatKey, chatName, pkg, lastRaw, firstContact)) return
        val now = System.currentTimeMillis()
        // A reply for this chat is already being written or typed. It re-reads every unanswered
        // message just before sending, so this new one is included; do not start a second reply.
        working[chatKey]?.let { w ->
            if (!w.cancelled && !w.force) {
                w.sendAt = maxOf(w.sendAt, now + 4000L)
                return
            }
        }
        val p = waiting[chatKey] ?: Pending(chatKey, chatName, isGroup, pkg).also { waiting[chatKey] = it }
        p.chatName = chatName
        p.timer?.let { main.removeCallbacks(it) }

        // One random delay per reply (uniform between the reply-delay limits), counted from the
        // first unanswered message. Reading, the AI and typing all happen inside it, not on top.
        if (p.sendAt == 0L) {
            p.sendAt = now + replyDelayMs()
        } else {
            val cap = maxOf(p.firstAt + prefs.replyDelayMax * 2000L, now + 4000L)
            p.sendAt = minOf(maxOf(p.sendAt, now + 4000L), cap)
        }
        val delay = ((p.sendAt - now) * 4 / 10).coerceAtLeast(if (prefs.replyDelayMax == 0) 100L else 1200L)
        val r = Runnable { think(p) }
        p.timer = r
        main.postDelayed(r, delay)
    }

    // A070: answer a customer-button reply straight away through the notification's Reply button.
    // Returns true when a button message was sent (then no AI reply is written for this message).
    private fun customerButtons(chatKey: String, chatName: String, pkg: String, text: String, firstContact: Boolean): Boolean {
        val chat = store.chat(chatKey) ?: return false
        if (chat.group) return false
        val action = latestAction[chatKey]
        val inputs = action?.remoteInputs
        if (action == null || inputs.isNullOrEmpty()) return false      // no Reply button: the normal path handles it
        val r = try {
            CustomerFlow.handle(this, prefs, chat, text, firstContact)
        } catch (e: Exception) {
            store.log(chatName, "ERR", "Customer buttons: " + AutoReplyLog.scrub(e.message ?: "failed"))
            null
        } ?: return false
        try {
            val results = Bundle()
            inputs.forEach { results.putCharSequence(it.resultKey, r.text) }
            val intent = Intent()
            RemoteInput.addResultsToIntent(inputs, intent, results)
            waiting.remove(chatKey)?.let { it.cancelled = true; it.timer?.let { t -> main.removeCallbacks(t) } }
            working.remove(chatKey)?.let { it.cancelled = true }
            sentByUsAt[chatKey] = System.currentTimeMillis()
            action.actionIntent.send(this, 0, intent)
            sentTimes.getOrPut(chatKey) { mutableListOf() }.add(System.currentTimeMillis())
            store.add(chatKey, "assistant", r.text, prefs.historySize)
            store.log(chatName, "OUT", "[Customer buttons] " + r.text)
            store.log(chatName, "INFO", "Customer buttons: " + r.logLine)
            store.markReplied(chatKey, "customer button")
            ReplyQueue.remove(this, chatKey)
            AutoReplyLog.record(this, chatName, "SENT", "Customer button: " + r.logLine)
            if (r.officer) {
                store.noteOfficer(chatKey, chatName, pkg, CustomerButtons.maskDigits(text), r.text)
                val mins = PauseLen.minutesNow(prefs)
                pausedUntil[chatKey] = System.currentTimeMillis() + mins * 60_000L
                store.log(chatName, "INFO", "Added to Officer to respond; AI paused $mins min (the customer asked for an officer)")
            }
            r.officerNote?.let {
                store.noteOfficer(chatKey, chatName, pkg, it, r.text)
                store.log(chatName, "INFO", "Added to Officer to respond: $it")
            }
            return true
        } catch (e: Exception) {
            store.log(chatName, "ERR", "Customer buttons: send failed: " + AutoReplyLog.scrub(e.message ?: "failed"))
            return false
        }
    }

    // A018: a random wait in milliseconds, uniform between the reply-delay limits
    private fun replyDelayMs(): Long {
        // A053: "Random reply delay" off = always the minimum
        val lo = minOf(prefs.replyDelayMin, prefs.replyDelayMax) * 1000L
        val hi = maxOf(prefs.replyDelayMin, prefs.replyDelayMax) * 1000L
        return if (hi <= lo || !prefs.replyDelayRandom) lo else Random.nextLong(lo, hi + 1)
    }

    // [P010] All the reasons not to reply right now (null = go ahead)
    private fun skipReason(chatKey: String, chatName: String, isGroup: Boolean): String? {
        if (!prefs.enabled) return "auto-reply is off"
        val pauseAll = prefs.pauseAllUntil
        if (pauseAll > System.currentTimeMillis()) return "paused until " + SleepSchedule.clock(pauseAll, prefs)
        if (prefs.coexistActive) return "backup mode: Cloud API bot is active"
        val group = isGroup || store.chat(chatKey)?.group == true || chatGroup[chatKey] == true
        GroupGuard.skipGroupReason(
            group, prefs.groups, prefs.groupApprovalRequired,
            prefs.isGroupAutoAllowed(chatKey, chatName)
        )?.let { return it }
        val name = chatName.lowercase()
        if (listOf(prefs.ignoreList).anyMatch(name)) return "chat is on the ignore list"
        if (prefs.onlyList.isNotBlank() && !listOf(prefs.onlyList).anyMatch(name)) return "chat is not on the reply-only list"
        val until = maxOf(pausedUntil[chatKey] ?: 0L, pausedByName[chatName] ?: 0L)
        if (System.currentTimeMillis() < until) return "paused after you took over"
        SleepSchedule.skipNote(prefs)?.let { return it }
        if (inQuietHours()) return "quiet hours"
        val hour = recentSends(chatKey)
        if (hour >= prefs.maxPerHour) return "hourly reply limit reached"
        // A053: optional cap on automatic replies per day (0 = no limit)
        if (prefs.maxPerDay > 0 && Stats.day(this, 0).replies >= prefs.maxPerDay) return "daily reply limit reached"
        return null
    }

    private fun List<String>.anyMatch(name: String): Boolean =
        this.flatMap { it.split(",") }.map { it.trim().lowercase() }
            .any { it.isNotEmpty() && name.contains(it) }

    private fun inQuietHours(): Boolean = SleepSchedule.inQuietHours(prefs)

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
        if (!p.force) {
            val why = skipReason(p.chatKey, p.chatName, p.isGroup)
            if (why != null) {
                deferSkip(p, why)
                return
            }
        }
        if (blockGroupSend(p)) return
        working[p.chatKey] = p
        store.noteReason(p.chatKey, if (p.viaScreen) "SINNO is replying…" else "AI is writing a reply")
        if (p.viaScreen) bubble?.noteScreenReply("SINNO is replying…")
        watchUserTyping(p)
        // A018: gather ALL customer messages since the last outgoing one, not just the newest
        // A027: when the chat is open, merge on-screen messages with the stored history
        val storedHist = store.history(p.chatKey)
        val visible = visibleHistory(p.chatName)
        val full = if (visible.isEmpty()) storedHist else FollowUp.mergeVisible(visible, storedHist)
        p.gathered = FollowUp.runLength(full)
        if (p.gathered > 1) store.log(p.chatName, "INFO", "Answering ${p.gathered} unanswered messages together")
        io.execute {
            try {
                CourseData.refreshIfStale(prefs)
                val hist = withLivePhotos(p, FollowUp.window(full, prefs.historySize))
                val system = AiClient.systemFor(prefs, p.chatName, p.isGroup, hist) +
                    FollowUp.directive(FollowUp.trailing(hist))
                val (prov, raw) = AiClient.askWithFallback(prefs, system, hist)
                val (text, officer) = AiClient.splitOfficer(raw)
                p.officer = officer
                main.post { if (p.force) send(p, prov, text) else typeThenSend(p, prov, text) }
            } catch (e: Exception) {
                main.post {
                    if (working[p.chatKey] === p) working.remove(p.chatKey)
                    val msg = AutoReplyLog.scrub(e.message ?: "AI failed")
                    store.log(p.chatName, "ERR", "AI failed: $msg")
                    store.noteReason(p.chatKey, "AI failed: $msg")
                    AutoReplyLog.record(this, p.chatName, "ERR", "AI failed: $msg")
                    p.onDone?.invoke("AI failed: $msg")
                    scheduleRetry(p, "AI failed: $msg")
                }
            }
        }
    }

    // [P012] Photo messages waiting in this chat? Attach the matching auto-downloaded photos to the
    // newest customer message (runs on the background thread). A049: every outcome is logged and
    // shown as a plain reason on the Quick actions card; when the file is not found, a screenshot of
    // the open chat (Android 11+) is the fallback. Image bytes are never logged.
    private fun withLivePhotos(p: Pending, hist: List<AiClient.Msg>): List<AiClient.Msg> {
        if (hist.isEmpty() || hist.last().role != "user") return hist
        val photos = store.chat(p.chatKey)?.pending?.filter { ImageUtil.isPhotoText(it.text) } ?: return hist
        if (photos.isEmpty()) return hist
        if (!prefs.livePhotos) {
            photoStatus(p, "Photo skipped: \"Let the AI see photos in live messages\" is off.", ImageUtil.FIX_NONE)
            return hist
        }
        val since = photos.minOf { it.time } - 30_000
        val clash = synchronized(photoMsgs) {
            photoMsgs.removeAll { it.second < System.currentTimeMillis() - 3_600_000 }
            photoMsgs.any { it.first != p.chatKey && it.second >= since - 60_000 }
        }
        val access = ImageUtil.access(this)
        var reason: String
        var fix = ImageUtil.FIX_NONE
        var imgs: List<String> = emptyList()
        when {
            clash -> reason = ImageUtil.REASON_CLASH
            access != ImageUtil.Access.FULL -> { reason = ImageUtil.reasonNoPermission(access); fix = ImageUtil.FIX_PERMISSION }
            else -> {
                reason = ImageUtil.REASON_NO_FILE; fix = ImageUtil.FIX_AUTODOWNLOAD
                // WhatsApp may still be saving the file: look up to three times, two seconds apart
                for (attempt in 0 until 3) {
                    val uris = ImageUtil.recentWhatsAppPhotos(this, p.pkg, since, minOf(3, photos.size))
                    imgs = uris.mapNotNull { ImageUtil.uriToBase64(this, it) }
                    if (imgs.isNotEmpty()) break
                    if (attempt < 2) try { Thread.sleep(2_000) } catch (_: InterruptedException) { break }
                }
            }
        }
        if (imgs.isNotEmpty()) {
            photoStatus(p, "Photo read: ${imgs.size} photo(s) shown to the AI for ${p.chatName}.", ImageUtil.FIX_NONE)
            val last = hist.last()
            return hist.dropLast(1) + AiClient.Msg(last.role, last.text, imgs)
        }
        // Fallback: the file was not found. Screenshot of the chat, only when it is open on screen.
        val shot = screenshotOfOpenChat(p)
        if (shot.first != null) {
            photoStatus(p, "Photo read from a screenshot of the open chat for ${p.chatName} (the photo file was not found).",
                ImageUtil.FIX_NONE)
            val last = hist.last()
            return hist.dropLast(1) + AiClient.Msg(last.role,
                last.text + "\n[Attached: a screenshot of the WhatsApp chat; the customer's photo is in it.]", listOf(shot.first!!))
        }
        photoStatus(p, reason + " " + shot.second, fix)
        return hist
    }

    // A049: the open chat must be this customer's, the screen on, Android 11+ and Accessibility able to screenshot
    private fun screenshotOfOpenChat(p: Pending): Pair<String?, String> {
        if (android.os.Build.VERSION.SDK_INT < 30) return Pair(null, "(Screenshot fallback needs Android 11 or newer.)")
        val a = WaAccessibilityService.instance ?: return Pair(null, "(Screenshot fallback: turn on SINNO accessibility.)")
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return Pair(null, "(Screenshot fallback: the screen is off.)")
        val open = a.readOpenChat()
        if (open == null || !open.name.equals(p.chatName, true))
            return Pair(null, "(Screenshot fallback only works while this chat is open on screen.)")
        val r = a.screenshotBase64()
        return if (r.first != null) r else Pair(null, "(Screenshot fallback failed: ${r.second}.)")
    }

    private fun photoStatus(p: Pending, line: String, fix: String) {
        val kind = when {
            line.startsWith("Photo read") -> "OK"
            line.startsWith("Photo skipped") -> "SKIPPED"
            else -> "FAILED"
        }
        store.log(p.chatName, "INFO", "Photo $kind: " + line.removePrefix("Photo read: ").removePrefix("Photo skipped: ").removePrefix("Photo not read: ").take(200))
        prefs.photoStatusFix = fix
        prefs.photoStatusPkg = p.pkg
        prefs.photoStatusLine = line
        main.post { try { ReplyStatus.notifyChanged() } catch (_: Exception) { } }
    }

    // [P013] Wait a typing time that fits the reply length, then send
    private fun typeThenSend(p: Pending, provider: String, text: String) {
        if (p.cancelled) return
        if (!p.force) {
            val why = skipReason(p.chatKey, p.chatName, p.isGroup)
            if (why != null) {
                if (working[p.chatKey] === p) working.remove(p.chatKey)
                deferSkip(p, why)
                return
            }
        }
        // A018: the typing time is whatever is left of this reply's random delay (never stacked on
        // top of it). If the AI was slow, send after a short pause.
        if (p.sendAt == 0L) p.sendAt = System.currentTimeMillis() + replyDelayMs()
        val floor = if (prefs.replyDelayMax == 0) 100L else 1200L
        val wait = maxOf(floor, p.sendAt - System.currentTimeMillis())
        main.postDelayed({ afterWait(p, provider, text) }, wait)
    }

    // A018: just before sending, check whether more customer messages arrived while the reply was
    // being written. If so, write it again with all of them (at most three times), then send.
    private fun afterWait(p: Pending, provider: String, text: String) {
        if (p.cancelled) return
        val now = FollowUp.runLength(store.history(p.chatKey))
        if (!p.force && now > p.gathered && p.regathers < 3) {
            p.regathers++
            p.sendAt = maxOf(p.sendAt, System.currentTimeMillis() + 4000L)
            store.log(p.chatName, "INFO", "New message arrived while replying – re-reading all unanswered messages")
            think(p)
            return
        }
        send(p, provider, text)
    }

    // [P014] Put the reply into the notification's Reply box and send it
    private fun send(p: Pending, provider: String, textIn: String) {
        val text = Profile.withSignature(prefs, textIn)
        if (working[p.chatKey] === p) working.remove(p.chatKey)
        if (p.cancelled) return
        if (!p.force) {
            val why = skipReason(p.chatKey, p.chatName, p.isGroup)
            if (why != null) {
                deferSkip(p, why)
                return
            }
        }
        if (blockGroupSend(p)) return
        sending.add(p.chatKey)
        if (p.viaScreen || (!isLive(p.chatKey) && canSendViaScreen(p))) {
            sendViaScreen(p, provider, text)
            return
        }
        val action = latestAction[p.chatKey]
        val inputs = action?.remoteInputs
        if (action == null || inputs.isNullOrEmpty()) {
            if (canSendViaScreen(p)) {
                sendViaScreen(p, provider, text)
                return
            }
            sending.remove(p.chatKey)
            store.log(p.chatName, "ERR", "Reply button no longer available")
            store.noteReason(p.chatKey, "notification gone – reply from WhatsApp")
            AutoReplyLog.record(this, p.chatName, "ERR", "Notification gone – reply from WhatsApp")
            p.onDone?.invoke("Notification is gone – use Draft reply instead")
            scheduleRetry(p, "notification gone")
            return
        }
        try {
            val results = Bundle()
            inputs.forEach { results.putCharSequence(it.resultKey, text) }
            val intent = Intent()
            RemoteInput.addResultsToIntent(inputs, intent, results)
            sentByUsAt[p.chatKey] = System.currentTimeMillis()
            val question = store.chat(p.chatKey)?.pending?.joinToString("\n") { it.text } ?: ""
            val reviewHist = ReplyReview.historyFor(store, p.chatKey)   // A060: before the reply is stored
            action.actionIntent.send(this, 0, intent)
            if (p.officer) {
                store.noteOfficer(p.chatKey, p.chatName, p.pkg, question, text)
                store.log(p.chatName, "INFO", "Added to Officer to respond")
            }
            sentTimes.getOrPut(p.chatKey) { mutableListOf() }.add(System.currentTimeMillis())
            store.add(p.chatKey, "assistant", text, prefs.historySize)
            store.log(p.chatName, "OUT", "[${AiClient.label(provider)}] $text")
            store.markReplied(p.chatKey)
            ReplyQueue.remove(this, p.chatKey)
            AutoReplyLog.record(this, p.chatName, "SENT", "Sent with ${AiClient.label(provider)}")
            p.onDone?.invoke("Sent: $text")
            val ch = store.chat(p.chatKey)
            ReplyReview.record(this, p.chatName, ch?.number, p.pkg, reviewHist, text, provider, "auto-reply")
            GroupAddAfterReply.enqueue(
                this, prefs, store, p.chatKey, p.chatName,
                ch?.number, p.pkg, p.isGroup || ch?.group == true
            )
            sending.remove(p.chatKey)
        } catch (e: PendingIntent.CanceledException) {
            if (canSendViaScreen(p)) {
                p.viaScreen = true
                sendViaScreen(p, provider, text)
                return
            }
            store.log(p.chatName, "ERR", "Reply button expired (notification was cleared)")
            store.noteReason(p.chatKey, "opened in WhatsApp, waiting for the next message")
            AutoReplyLog.record(this, p.chatName, "ERR", "Notification gone – waiting for the next message")
            p.onDone?.invoke("Opened in WhatsApp – will answer the next message")
            // Do not keep retrying a cancelled RemoteInput; the next customer message brings a new one.
            ReplyQueue.remove(this, p.chatKey)
            working.remove(p.chatKey)
            sending.remove(p.chatKey)
        } catch (e: Exception) {
            val msg = AutoReplyLog.scrub(e.message ?: "send failed")
            store.log(p.chatName, "ERR", "Send failed: $msg")
            store.noteReason(p.chatKey, "send failed: $msg")
            AutoReplyLog.record(this, p.chatName, "ERR", "Send failed: $msg")
            p.onDone?.invoke("Send failed: $msg")
            scheduleRetry(p, "send failed: $msg")
            sending.remove(p.chatKey)
        }
    }

    // [P015] You took over a chat: cancel any pending reply and pause the chat
    private fun userTookOver(chatKey: String, chatName: String, reason: String) {
        var hadPending = false
        waiting.remove(chatKey)?.let { it.cancelled = true; it.timer?.let { r -> main.removeCallbacks(r) }; hadPending = true }
        working.remove(chatKey)?.let { it.cancelled = true; hadPending = true }
        ReplyQueue.remove(this, chatKey)
        val extra = if (hadPending) " (pending reply cancelled)" else ""
        if (prefs.pauseAfterManualReply && prefs.pauseMinutes > 0) {
            val mins = prefs.pauseMinutes
            pausedUntil[chatKey] = System.currentTimeMillis() + mins * 60_000L
            store.log(chatName, "INFO", "Paused $mins min: $reason$extra")
        } else {
            store.log(chatName, "INFO", "You replied yourself; auto-reply stays on for the next message$extra")
        }
    }

    fun onManualReply(chatKey: String, chatName: String) {
        main.post { userTookOver(chatKey, chatName, "you replied yourself") }
    }

    fun justSent(chatKey: String, name: String): Boolean {
        val now = System.currentTimeMillis()
        return now - (sentByUsAt[chatKey] ?: 0L) < 30_000 || now - (sentByName[name] ?: 0L) < 60_000
    }

    // Hard stop: never auto-send to a group unless approved by a tap, allow-listed,
    // or approval is off and the groups switch is on.
    private fun blockGroupSend(p: Pending): Boolean {
        val sticky = store.chat(p.chatKey)?.group == true
        val isGroup = p.isGroup || sticky || chatGroup[p.chatKey] == true ||
            GroupGuard.looksLikeGroup(GroupGuard.Signals(
                storedGroup = sticky, notificationTitle = p.chatName
            ))
        if (isGroup) {
            chatGroup[p.chatKey] = true
            store.markGroup(p.chatKey)
        }
        if (GroupGuard.canAutoSend(
                isGroup, prefs.groups, prefs.groupApprovalRequired,
                prefs.isGroupAutoAllowed(p.chatKey, p.chatName), p.approvedByTap
            )) return false
        store.log(p.chatName, "SKIP", GroupGuard.BLOCKED)
        AutoReplyLog.record(this, p.chatName, "SKIP", GroupGuard.BLOCKED)
        store.noteReason(p.chatKey, if (!prefs.groups) GroupGuard.GROUPS_OFF else GroupGuard.NEEDS_APPROVAL)
        if (working[p.chatKey] === p) working.remove(p.chatKey)
        ReplyQueue.remove(this, p.chatKey)
        p.onDone?.invoke(GroupGuard.BLOCKED)
        return true
    }

    private fun detectGroup(
        ex: android.os.Bundle, n: android.app.Notification, sbn: StatusBarNotification,
        chatName: String, msgs: List<WaMsg>, stored: Boolean
    ): Boolean {
        val convTitle = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: chatName
        val flag = if (Build.VERSION.SDK_INT >= 28 &&
            ex.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION))
            ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) else null
        val shortcut = if (Build.VERSION.SDK_INT >= 29) n.shortcutId else null
        val self = msgs.firstOrNull { it.self }?.sender
        return GroupGuard.looksLikeGroup(GroupGuard.Signals(
            isGroupConversation = flag,
            conversationTitle = convTitle,
            notificationTitle = title,
            senders = msgs.mapNotNull { it.sender },
            selfName = self,
            shortcutId = shortcut,
            sbnTag = sbn.tag,
            storedGroup = stored,
            textLines = msgs.map { it.text } +
                listOfNotNull(ex.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        ))
    }

    // [P016] A025: opening or clearing a notification is not a takeover. Only a real
    // reply from the owner (MessagingStyle "self", or an outgoing message we did not send)
    // pauses auto-reply. Keep the cached Reply action — it often still works after a view.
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
            NotificationListenerService.REASON_CLICK,
            NotificationListenerService.REASON_APP_CANCEL,
            NotificationListenerService.REASON_APP_CANCEL_ALL -> {
                // Keep the chat waiting. The RemoteInput is cached in latestAction and is
                // tried on the next send; if Android has cancelled it we wait for the next message.
                store.noteReason(chatKey, "opened in WhatsApp, waiting for the next message")
                store.log(name, "INFO", "Chat opened or notification cleared; auto-reply not paused")
                // A027: if this waiting chat is now on screen, reply through accessibility
                main.postDelayed({ engageOpenWaiting() }, 800L)
            }
        }
    }

    // [P017] Is the chat's WhatsApp notification still showing (so the app can reply by itself)?
    fun isLive(chatKey: String): Boolean = sbnToChat.containsValue(chatKey) && latestAction.containsKey(chatKey)

    // [P018] Unanswered screen: reply now, ignoring timing and rules. False if not possible.
    fun answerNow(chatKey: String, onDone: (String) -> Unit, approvedByTap: Boolean = false): Boolean {
        if (!isLive(chatKey)) return false
        waiting.remove(chatKey)?.let { it.cancelled = true; it.timer?.let { r -> main.removeCallbacks(r) } }
        working.remove(chatKey)?.let { it.cancelled = true }
        val stored = store.chat(chatKey)
        val name = chatNames[chatKey] ?: stored?.name ?: chatKey.substringAfter("|")
        val isGroup = chatGroup[chatKey] == true || stored?.group == true ||
            GroupGuard.looksLikeGroup(GroupGuard.Signals(
                storedGroup = stored?.group == true, notificationTitle = name
            ))
        if (isGroup && !approvedByTap && !GroupGuard.canAutoSend(
                true, prefs.groups, prefs.groupApprovalRequired,
                prefs.isGroupAutoAllowed(chatKey, name), false
            )) {
            store.log(name, "SKIP", GroupGuard.BLOCKED)
            AutoReplyLog.record(this, name, "SKIP", GroupGuard.BLOCKED)
            store.noteReason(chatKey, GroupGuard.NEEDS_APPROVAL)
            onDone(GroupGuard.BLOCKED)
            return false
        }
        val p = Pending(chatKey, name, isGroup, chatPkg[chatKey] ?: stored?.pkg ?: WAB,
            force = true, approvedByTap = approvedByTap)
        p.onDone = onDone
        think(p)
        return true
    }

    // [P019] For the floating icon: the chat that last received a message (key, name)
    fun lastChat(): Pair<String, String>? = lastChatKey?.let { Pair(it, chatNames[it] ?: it.substringAfter("|")) }

    // A019: open the floating panel's main gear, optionally at a section or with search focused
    fun openGear(section: String, focusSearch: Boolean = false) {
        main.post {
            if (bubble == null) bubble = FloatingBubble(this).also { it.start() }
            bubble?.openGear(section, focusSearch)
        }
    }

    // A019: launcher, notification tap, or a wake bring the icon back, unless the user
    // closed it by dragging to the close target (A021, prefs.bubbleOn = false).
    fun refreshUpdateUi() {
        main.post { bubble?.refreshUpdates() }
    }

    fun ensureBubble() {
        main.post {
            if (!prefs.bubbleOn) {
                bubble?.dismiss()
                return@post
            }
            if (bubble == null) bubble = FloatingBubble(this).also { it.start() }
            bubble?.restoreNow()
        }
    }

    // A028: fold any overlay panel and leave only the floating icon. Does not stop this
    // service, accessibility, or auto-reply.
    fun minimizeOverlayToIcon() {
        main.post {
            if (!prefs.bubbleOn) return@post
            if (bubble == null) bubble = FloatingBubble(this).also { it.start() }
            bubble?.leaveToIcon()
        }
    }

    // A037: the full-screen app's half-screen button asks the overlay to show the half panel
    fun showOverlayHalf() {
        main.post {
            if (!prefs.bubbleOn) return@post
            if (bubble == null) bubble = FloatingBubble(this).also { it.start() }
            bubble?.goHalfFromApp()
        }
    }

    fun dismissFloater() {
        main.post { bubble?.dismiss() }
    }

    fun pkgOf(chatKey: String): String = chatPkg[chatKey] ?: WAB

    // [P020] Pause the AI for one chat (floating icon button)
    fun pauseChat(chatKey: String, minutes: Int) {
        waiting.remove(chatKey)?.let { it.cancelled = true; it.timer?.let { r -> main.removeCallbacks(r) } }
        working.remove(chatKey)?.let { it.cancelled = true }
        pausedUntil[chatKey] = System.currentTimeMillis() + minutes * 60_000L
        store.log(chatNames[chatKey] ?: chatKey, "INFO", "Paused $minutes min from the floating icon")
    }

    // [P021] ver005: pause a chat known only by its name (the chat open on screen)
    fun pauseByName(name: String, minutes: Int) {
        val until = System.currentTimeMillis() + minutes * 60_000L
        pausedByName[name] = until
        chatNames.filterValues { it == name }.keys.forEach { k ->
            waiting.remove(k)?.let { it.cancelled = true; it.timer?.let { r -> main.removeCallbacks(r) } }
            working.remove(k)?.let { it.cancelled = true }
            pausedUntil[k] = until
        }
        store.log(name, "INFO", "Paused $minutes min from the floating icon")
    }

    // [P022] ver005: SINNO replied on the open chat – don't treat it as you taking over, and
    // stop any timed auto-reply that was still waiting for this chat
    fun markSentByName(name: String) {
        sentByName[name] = System.currentTimeMillis()
        chatNames.filterValues { it == name }.keys.forEach { k ->
            sentByUsAt[k] = System.currentTimeMillis()
            waiting.remove(k)?.let { it.cancelled = true; it.timer?.let { r -> main.removeCallbacks(r) } }
            working.remove(k)?.let { it.cancelled = true }
            sentTimes.getOrPut(k) { mutableListOf() }.add(System.currentTimeMillis())
        }
    }

    // A023: public hook when Auto-reply is turned on, or a sleep/quiet window should be over
    fun bubbleApplyWindow() {
        main.post { bubble?.applyWindowMode() }
    }

    fun onAutoReplyToggled() {
        main.post {
            catchUpWaiting("auto-reply toggled")
            GroupAddAfterReply.resume(this)
        }
    }

    fun answerAllWaiting(onDone: ((String) -> Unit)? = null): Int {
        bindActionsFromActive()
        var n = 0
        for (ch in store.waitingUnanswered()) {
            val group = ch.group || chatGroup[ch.key] == true
            if (group && !GroupGuard.canAutoSend(
                    true, prefs.groups, prefs.groupApprovalRequired,
                    prefs.isGroupAutoAllowed(ch.key, ch.name), false
                )) continue
            if (answerNow(ch.key, { msg -> onDone?.invoke("${ch.name}: $msg") })) n++
        }
        if (n == 0) onDone?.invoke("No live WhatsApp notification to reply through")
        return n
    }

    fun catchUpWaiting(origin: String = "catch-up") {
        if (!connected && instance !== this) return
        bindActionsFromActive()
        scheduleDeferredCatchUp()
        GroupAddAfterReply.resume(this)
        var armed = 0
        for (ch in store.waitingUnanswered()) {
            val why = skipReason(ch.key, ch.name, ch.group)
            if (why != null) {
                deferStored(ch.key, ch.name, ch.group, ch.pkg, why)
                continue
            }
            if (working.containsKey(ch.key) || waiting.containsKey(ch.key)) continue
            if (latestAction[ch.key] == null || !isLive(ch.key)) {
                store.noteReason(ch.key, "waiting for a WhatsApp notification to reply through")
                AutoReplyLog.record(this, ch.name, "WAIT", "No live Reply action ($origin)")
                continue
            }
            scheduleStoreChat(ch.key, ch.name, ch.group, ch.pkg, System.currentTimeMillis() + 1500L, origin)
            armed++
        }
        if (armed > 0) store.log("-", "INFO", "Catch-up ($origin): scheduled $armed waiting chat(s)")
        engageOpenWaiting()
    }

    private fun bindActionsFromActive() {
        val list = try { activeNotifications } catch (_: Exception) { return }
        for (sbn in list) {
            val pkg = sbn.packageName
            if (pkg != WA && pkg != WAB) continue
            if (pkg == WA && !prefs.watchWhatsApp) continue
            if (pkg == WAB && !prefs.watchBusiness) continue
            val n = sbn.notification
            if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
            val action = findReplyAction(n) ?: continue
            val ex = n.extras
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: continue
            val convTitle = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            val chatName = if (!convTitle.isNullOrBlank()) convTitle else title
            val chatKey = pkg + "|" + (sbn.tag ?: chatName)
            val isGroup = detectGroup(ex, n, sbn, chatName, readMessages(ex), store.chat(chatKey)?.group == true)
            sbnToChat[sbn.key] = chatKey
            chatNames[chatKey] = chatName
            chatGroup[chatKey] = isGroup
            chatPkg[chatKey] = pkg
            latestAction[chatKey] = action
            for (ch in store.waiting()) {
                if (ch.name.equals(chatName, ignoreCase = true) &&
                    (ch.pkg.isNullOrBlank() || ch.pkg == pkg)) {
                    latestAction[ch.key] = action
                    chatNames[ch.key] = chatName
                    chatPkg[ch.key] = pkg
                    chatGroup[ch.key] = ch.group || isGroup || chatGroup[ch.key] == true
                    sbnToChat[sbn.key] = ch.key
                }
            }
        }
    }

    private fun rearmPersistedJobs() {
        val now = System.currentTimeMillis()
        for (job in ReplyQueue.load(this)) {
            if (working.containsKey(job.chatKey) || waiting.containsKey(job.chatKey)) continue
            if (store.waitingUnanswered().none { it.key == job.chatKey }) {
                ReplyQueue.remove(this, job.chatKey)
                continue
            }
            val stored = store.chat(job.chatKey)
            val isGroup = job.isGroup || stored?.group == true ||
                GroupGuard.looksLikeGroup(GroupGuard.Signals(
                    storedGroup = stored?.group == true, notificationTitle = job.chatName
                ))
            if (isGroup && !GroupGuard.canAutoSend(
                    true, prefs.groups, prefs.groupApprovalRequired,
                    prefs.isGroupAutoAllowed(job.chatKey, job.chatName), false
                )) {
                ReplyQueue.remove(this, job.chatKey)
                if (isGroup) store.markGroup(job.chatKey)
                store.noteReason(job.chatKey, GroupGuard.skipGroupReason(
                    true, prefs.groups, prefs.groupApprovalRequired,
                    prefs.isGroupAutoAllowed(job.chatKey, job.chatName)
                ) ?: GroupGuard.NEEDS_APPROVAL)
                continue
            }
            val whenAt = if (job.sendAt > now + 500L) job.sendAt else now + 1500L
            scheduleStoreChat(job.chatKey, job.chatName, isGroup, job.pkg, whenAt, job.reason, job.attempts)
        }
    }

    private fun scheduleStoreChat(chatKey: String, chatName: String, isGroup: Boolean, pkg: String,
                                  sendAt: Long, reason: String, attempts: Int = 0) {
        val p = waiting[chatKey] ?: Pending(chatKey, chatName, isGroup, pkg).also { waiting[chatKey] = it }
        p.chatName = chatName
        p.timer?.let { main.removeCallbacks(it) }
        p.sendAt = sendAt
        val delay = (sendAt - System.currentTimeMillis()).coerceAtLeast(400L)
        val r = Runnable { think(p) }
        p.timer = r
        main.postDelayed(r, delay)
        ReplyQueue.upsert(this, ReplyJob(chatKey, chatName, isGroup, pkg, sendAt, reason, attempts))
        chatNames[chatKey] = chatName
        chatGroup[chatKey] = isGroup
        chatPkg[chatKey] = pkg
    }

    private fun deferSkip(p: Pending, why: String) {
        store.log(p.chatName, "SKIP", why)
        val deferred = deferReason(why)
        store.noteReason(p.chatKey, deferred)
        AutoReplyLog.record(this, p.chatName, "SKIP", deferred)
        p.onDone?.invoke(deferred)
        if (isTemporaryGate(why)) {
            val at = SleepSchedule.nextCatchUpAt(prefs) ?: (System.currentTimeMillis() + 60_000L)
            ReplyQueue.upsert(this, ReplyJob(p.chatKey, p.chatName, p.isGroup, p.pkg, at, deferReason(why), 0))
            scheduleDeferredCatchUp()
        } else scheduleRetry(p, why)
    }

    private fun deferStored(chatKey: String, chatName: String, isGroup: Boolean, pkg: String, why: String) {
        val deferred = deferReason(why)
        store.noteReason(chatKey, deferred)
        if (isTemporaryGate(why)) {
            val at = SleepSchedule.nextCatchUpAt(prefs) ?: (System.currentTimeMillis() + 60_000L)
            ReplyQueue.upsert(this, ReplyJob(chatKey, chatName, isGroup, pkg, at, deferred, 0))
            scheduleDeferredCatchUp()
        }
    }

    private fun deferReason(why: String): String =
        if (isTemporaryGate(why)) "deferred: $why" else why

    private fun isTemporaryGate(why: String): Boolean {
        val w = why.lowercase()
        return w.contains("sleep") || w.contains("quiet") || w == "auto-reply is off" ||
            w.startsWith("paused until") || w.contains("hourly reply limit")
    }

    private fun scheduleRetry(p: Pending, why: String) {
        if (p.force) return
        val prev = ReplyQueue.load(this).firstOrNull { it.chatKey == p.chatKey }
        val attempts = (prev?.attempts ?: 0) + 1
        val sendAt = System.currentTimeMillis() + ReplyQueue.backoffMs(attempts)
        ReplyQueue.upsert(this, ReplyJob(p.chatKey, p.chatName, p.isGroup, p.pkg, sendAt, why, attempts))
        store.noteReason(p.chatKey, "$why · retry ${SleepSchedule.clock(sendAt, prefs)}")
        scheduleStoreChat(p.chatKey, p.chatName, p.isGroup, p.pkg, sendAt, why, attempts)
        scheduleDeferredCatchUp()
    }

    private fun scheduleDeferredCatchUp() {
        val at = SleepSchedule.nextCatchUpAt(prefs) ?: ReplyQueue.load(this).map { it.sendAt }.minOrNull() ?: return
        if (at <= System.currentTimeMillis()) {
            main.removeCallbacks(catchUpTick)
            main.postDelayed(catchUpTick, 2_000L)
            return
        }
        val delay = (at - System.currentTimeMillis() + 1_000L).coerceAtLeast(2_000L)
        main.removeCallbacks(catchUpTick)
        main.postDelayed(catchUpTick, delay)
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                this, 17, Intent(this, CatchUpReceiver::class.java).setAction(CatchUpReceiver.ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at + 1_000L, pi)
        } catch (_: Exception) { }
    }

    // A027: the open WhatsApp chat changed — if it is a waiting unanswered chat and the
    // notification Reply action is gone, engage through the accessibility path.
    fun onOpenChatMaybeChanged() {
        if (ChatScan.busy) return
        val now = System.currentTimeMillis()
        if (now - lastOpenCheck < 700L) return
        lastOpenCheck = now
        val open = WaAccessibilityService.instance?.readOpenChat() ?: return
        val ch = store.waitingUnanswered().firstOrNull { it.name.equals(open.name, true) }
        if (ch != null && userTyping(open.name)) {
            if (waiting.containsKey(ch.key) || working.containsKey(ch.key) ||
                (ch.reason ?: "").contains("SINNO is replying")) {
                backOffUserTyped(ch.key, ch.name)
                return
            }
        }
        engageOpenWaiting()
    }

    // A045 "Reply to all now": an explicit tap, so quiet hours and sleep do not hold it
    fun replyNowOnScreen(onDone: (String) -> Unit): Boolean = replyNowOnScreen(onDone, false)

    fun replyNowOnScreen(onDone: (String) -> Unit, overrideQuiet: Boolean): Boolean {
        val open = WaAccessibilityService.instance?.readOpenChat() ?: run {
            onDone("Open the chat in WhatsApp first"); return false
        }
        val key = store.keyForName(open.name, open.pkg)
        val stored = store.chat(key)
        val isGroup = stored?.group == true || chatGroup[key] == true ||
            WaAccessibilityService.instance?.isLikelyGroupChat() == true ||
            GroupGuard.looksLikeGroup(GroupGuard.Signals(
                storedGroup = stored?.group == true, notificationTitle = open.name
            ))
        if (userTyping(open.name) && screenDraft[open.name] == null) {
            backOffUserTyped(key, open.name)
            onDone("replied by you")
            return false
        }
        if (replyInFlight(key)) {
            onDone("SINNO is already replying")
            return false
        }
        val why = skipReason(key, open.name, isGroup)?.takeUnless { r ->
            overrideQuiet && r.lowercase().let { it.contains("quiet") || it.contains("sleep") }
        }
        if (why != null) {
            store.noteReason(key, why)
            bubble?.noteScreenReply(why)
            onDone(why)
            return false
        }
        waiting.remove(key)?.let { it.cancelled = true; it.timer?.let { r -> main.removeCallbacks(r) } }
        working.remove(key)?.let { it.cancelled = true }
        val p = Pending(key, open.name, isGroup, open.pkg.ifBlank { stored?.pkg ?: WAB },
            force = overrideQuiet, approvedByTap = true, viaScreen = true)
        p.onDone = onDone
        store.noteReason(key, "SINNO is replying…")
        bubble?.noteScreenReply("SINNO is replying…")
        think(p)
        return true
    }

    private fun replyInFlight(chatKey: String): Boolean =
        working.containsKey(chatKey) || waiting.containsKey(chatKey) || sending.contains(chatKey)

    fun engageOpenWaiting() {
        if (ChatScan.busy) return
        val open = WaAccessibilityService.instance?.readOpenChat() ?: return
        val ch = store.waitingUnanswered().firstOrNull { it.name.equals(open.name, true) } ?: return
        if (replyInFlight(ch.key)) return
        if (isLive(ch.key)) return
        if (justSent(ch.key, ch.name)) return
        if (userTyping(ch.name)) {
            backOffUserTyped(ch.key, ch.name)
            return
        }
        val why = skipReason(ch.key, ch.name, ch.group)
        if (why != null) {
            deferStored(ch.key, ch.name, ch.group, ch.pkg ?: WAB, why)
            return
        }
        val p = Pending(ch.key, ch.name, ch.group, ch.pkg ?: WAB, force = false, viaScreen = true)
        waiting[ch.key] = p
        store.noteReason(ch.key, "SINNO is replying…")
        bubble?.noteScreenReply("SINNO is replying…")
        val r = Runnable { if (!p.cancelled) think(p) }
        p.timer = r
        main.postDelayed(r, 1200L)
    }

    private fun visibleHistory(chatName: String): List<AiClient.Msg> {
        val chat = WaAccessibilityService.instance?.readOpenChat() ?: return emptyList()
        if (!chat.name.equals(chatName, true)) return emptyList()
        return chat.messages.map { AiClient.Msg(if (it.first) "assistant" else "user", it.second) }
    }

    private fun canSendViaScreen(p: Pending): Boolean {
        val open = WaAccessibilityService.instance?.readOpenChat() ?: return false
        return open.name.equals(p.chatName, true)
    }

    private fun userTyping(name: String): Boolean {
        val a11y = WaAccessibilityService.instance ?: return false
        val chat = a11y.readOpenChat() ?: return false
        if (!chat.name.equals(name, true)) return false
        val entry = a11y.entryText()?.trim().orEmpty()
        if (entry.isEmpty()) return false
        if (entry == screenDraft[name]) return false
        return true
    }

    private fun backOffUserTyped(chatKey: String, name: String) {
        waiting.remove(chatKey)?.let { it.cancelled = true; it.timer?.let { r -> main.removeCallbacks(r) } }
        working.remove(chatKey)?.let { it.cancelled = true }
        store.markReplied(chatKey, "replied by you")
        store.log(name, "INFO", "You started typing; SINNO backed off")
        AutoReplyLog.record(this, name, "SENT", "Replied by you")
        bubble?.noteScreenReply("replied by you")
        userTookOver(chatKey, name, "you started typing")
    }

    private fun watchUserTyping(p: Pending) {
        val r = object : Runnable {
            override fun run() {
                if (p.cancelled) return
                if (working[p.chatKey] !== p && waiting[p.chatKey] !== p) return
                if (userTyping(p.chatName)) {
                    backOffUserTyped(p.chatKey, p.chatName)
                    return
                }
                main.postDelayed(this, 400)
            }
        }
        main.postDelayed(r, 400)
    }

    private fun sendViaScreen(p: Pending, provider: String, text: String) {
        val a11y = WaAccessibilityService.instance
        if (a11y == null || !canSendViaScreen(p)) {
            store.log(p.chatName, "ERR", "Open-chat reply not available")
            store.noteReason(p.chatKey, "opened in WhatsApp, waiting for the next message")
            AutoReplyLog.record(this, p.chatName, "ERR", "Notification gone – waiting for the next message")
            p.onDone?.invoke("Opened in WhatsApp – will answer the next message")
            sending.remove(p.chatKey)
            return
        }
        if (userTyping(p.chatName)) {
            backOffUserTyped(p.chatKey, p.chatName)
            p.onDone?.invoke("replied by you")
            sending.remove(p.chatKey)
            return
        }
        val pressSend = prefs.autoSendScreen
        store.noteReason(p.chatKey, "SINNO is replying…")
        bubble?.noteScreenReply("SINNO is replying…")
        screenDraft[p.chatName] = text
        if (pressSend) {
            sentByUsAt[p.chatKey] = System.currentTimeMillis()
            sentByName[p.chatName] = System.currentTimeMillis()
        }
        // A041: quote the message being answered when it is no longer the newest bubble
        val answering = store.chat(p.chatKey)?.pending?.lastOrNull()?.text
            ?: a11y.readOpenChat()?.messages?.lastOrNull { !it.first }?.second
        val reviewHist = ReplyReview.historyFor(store, p.chatKey)   // A060: before the reply is stored
        a11y.fillAndSend(text, pressSend, quote = answering) { msg ->
            main.post {
                if (screenDraft[p.chatName] == text) screenDraft.remove(p.chatName)
                sending.remove(p.chatKey)
                if (p.cancelled) return@post
                if (msg == "Sent") {
                    sentTimes.getOrPut(p.chatKey) { mutableListOf() }.add(System.currentTimeMillis())
                    store.add(p.chatKey, "assistant", text, prefs.historySize)
                    store.log(p.chatName, "OUT", "[${AiClient.label(provider)} / open chat] $text")
                    store.markReplied(p.chatKey)
                    ReplyQueue.remove(this, p.chatKey)
                    AutoReplyLog.record(this, p.chatName, "SENT", "Sent on screen with ${AiClient.label(provider)}")
                    ReplyReview.record(this, p.chatName, store.chat(p.chatKey)?.number, p.pkg, reviewHist, text, provider, "auto-reply on screen")
                    p.onDone?.invoke("Sent: $text")
                    bubble?.noteScreenReply("Sent: $text")
                    val ch = store.chat(p.chatKey)
                    GroupAddAfterReply.enqueue(
                        this, prefs, store, p.chatKey, p.chatName,
                        ch?.number, p.pkg, p.isGroup || ch?.group == true
                    )
                } else if (msg.startsWith("Reply written")) {
                    store.noteReason(p.chatKey, "draft written – check it and tap Send")
                    store.log(p.chatName, "OUT", "[${AiClient.label(provider)} / draft] $text")
                    AutoReplyLog.record(this, p.chatName, "INFO", "Draft written on screen")
                    p.onDone?.invoke("$msg: $text")
                    bubble?.noteScreenReply("$msg: $text")
                    ManualReplyWatch.start(this, p.chatKey, p.chatName)
                } else {
                    store.noteReason(p.chatKey, msg)
                    AutoReplyLog.record(this, p.chatName, "ERR", msg)
                    p.onDone?.invoke(msg)
                    bubble?.noteScreenReply(msg)
                }
            }
        }
    }

    private val catchUpTick = Runnable { catchUpWaiting("timer") }

    // Random whole number between a and b (in any order)
    private fun rnd(a: Int, b: Int): Int {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return if (lo == hi) lo else Random.nextInt(lo, hi + 1)
    }
}
