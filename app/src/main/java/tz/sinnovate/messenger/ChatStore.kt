/*
 * File: ChatStore.kt
 * Purpose: Keeps the short chat history the AI needs, the activity log, and (ver003) the list of
 *          chats still waiting for a reply.
 * What it does: Saves the last few messages of each chat (for context); appends every incoming
 *               message, reply, skip and error to a small log file that is trimmed automatically;
 *               and keeps a record per chat of the customer's unanswered messages (with photos
 *               from imported chats), why the app did not reply, and whether the customer is new.
 *               A chat leaves the waiting list when you or the app reply, or you mark it handled.
 *               ver004: the "Officer to respond" list – chats the AI handed over to the Officer.
 * Created: 2026-12-05 (waiting list ver003; Officer list ver004 – both 2026-12-05)
 */
package tz.sinnovate.messenger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ChatStore(ctx: Context) {

    private val app = ctx.applicationContext
    private val sp = app.getSharedPreferences("sinno_messenger_chats", Context.MODE_PRIVATE)
    private val logFile = File(app.filesDir, "log.jsonl")
    private val chatsFile = File(app.filesDir, "chats.json")

    // One waiting customer message (img = saved photo file, imported chats only)
    data class WaitMsg(val text: String, val time: Long, val img: String?)

    // One chat record
    data class Chat(
        val key: String, val name: String, val pkg: String, val number: String?,
        val group: Boolean, val firstSeen: Long, val lastInAt: Long, val answeredEver: Boolean,
        val reason: String, val imported: Boolean, val pending: List<WaitMsg>,
        val answeredAt: Long = 0L
    ) {
        val isNew: Boolean get() = !answeredEver
    }

    companion object { const val SCAN_TAG = "found by scan" }

    private fun key(chatKey: String) = "h_" + chatKey.hashCode()

    // [P001] Recent messages of one chat, oldest first
    @Synchronized
    fun history(chatKey: String): List<AiClient.Msg> {
        val arr = JSONArray(sp.getString(key(chatKey), "[]") ?: "[]")
        val out = mutableListOf<AiClient.Msg>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(AiClient.Msg(o.getString("r"), o.getString("t")))
        }
        return out
    }

    // [P002] Add one message to a chat's history, keeping only the newest `keep` lines
    @Synchronized
    fun add(chatKey: String, role: String, text: String, keep: Int) {
        val arr = JSONArray(sp.getString(key(chatKey), "[]") ?: "[]")
        arr.put(JSONObject().put("r", role).put("t", text))
        val trimmed = JSONArray()
        val from = maxOf(0, arr.length() - keep)
        for (i in from until arr.length()) trimmed.put(arr.get(i))
        sp.edit().putString(key(chatKey), trimmed.toString()).apply()
    }

    // Replace a chat's whole history (used when a chat is imported)
    @Synchronized
    fun setHistory(chatKey: String, msgs: List<AiClient.Msg>) {
        val arr = JSONArray()
        msgs.forEach { arr.put(JSONObject().put("r", it.role).put("t", it.text)) }
        sp.edit().putString(key(chatKey), arr.toString()).apply()
    }

    // [P003] Append a log line. kind: IN, OUT, SKIP, ERR, INFO
    @Synchronized
    fun log(chat: String, kind: String, text: String) {
        val line = JSONObject().put("time", System.currentTimeMillis())
            .put("chat", chat).put("kind", kind).put("text", text.take(500))
        logFile.appendText(line.toString() + "\n")
        if (kind == "OUT" || kind == "IN") Stats.note(app, kind, chat)
        val lines = logFile.readLines()
        if (lines.size > 400) logFile.writeText(lines.takeLast(300).joinToString("\n") + "\n")
    }

    // Newest log lines first
    @Synchronized
    fun readLog(limit: Int): List<JSONObject> {
        if (!logFile.exists()) return emptyList()
        return logFile.readLines().filter { it.isNotBlank() }.takeLast(limit).reversed()
            .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
    }

    @Synchronized
    fun clearLog() {
        if (logFile.exists()) logFile.writeText("")
    }

    // ---------------- Waiting list (ver003) ----------------

    // [P004] Read / write all chat records
    private fun loadAll(): JSONObject =
        if (chatsFile.exists()) runCatching { JSONObject(chatsFile.readText()) }.getOrElse { JSONObject() }
        else JSONObject()

    private fun saveAll(all: JSONObject) = chatsFile.writeText(all.toString())

    private fun toChat(o: JSONObject): Chat {
        val p = o.optJSONArray("pending") ?: JSONArray()
        val list = (0 until p.length()).map {
            val m = p.getJSONObject(it)
            WaitMsg(m.optString("text"), m.optLong("time"), m.optString("img").ifEmpty { null })
        }
        return Chat(o.getString("key"), o.optString("name"), o.optString("pkg"),
            o.optString("number").ifEmpty { null }, o.optBoolean("group"), o.optLong("firstSeen"),
            o.optLong("lastInAt"), o.optBoolean("answeredEver"), o.optString("reason"),
            o.optBoolean("imported"), list, o.optLong("answeredAt"))
    }

    private fun record(all: JSONObject, chatKey: String, name: String, pkg: String, group: Boolean): JSONObject {
        val o = all.optJSONObject(chatKey) ?: JSONObject()
            .put("key", chatKey).put("firstSeen", System.currentTimeMillis())
            .put("answeredEver", false).put("pending", JSONArray())
        // A026: once a chat is known to be a group, that flag sticks (never downgraded).
        o.put("name", name).put("pkg", pkg).put("group", group || o.optBoolean("group"))
        WaOpen.numberFromName(name)?.let { o.put("number", it) }
        all.put(chatKey, o)
        return o
    }

    // [P005] New customer messages arrived (live): add them to the chat's waiting list
    @Synchronized
    fun noteIncoming(chatKey: String, name: String, pkg: String, group: Boolean, msgs: List<Pair<String, Long>>) {
        val all = loadAll()
        val o = record(all, chatKey, name, pkg, group)
        val p = o.getJSONArray("pending")
        msgs.forEach { (t, time) -> p.put(JSONObject().put("text", t).put("time", time)) }
        while (p.length() > 30) p.remove(0)
        o.put("lastInAt", System.currentTimeMillis()).put("reason", "waiting for the reading time")
        saveAll(all)
    }

    // [P006] Why the app did not (yet) reply to this chat
    @Synchronized
    fun noteReason(chatKey: String, reason: String) {
        val all = loadAll()
        val o = all.optJSONObject(chatKey) ?: return
        if ((o.optJSONArray("pending")?.length() ?: 0) == 0) return
        // A044: a chat found by the scan keeps saying so, with the newest reason after it
        val old = o.optString("reason")
        o.put("reason", if (old.startsWith(SCAN_TAG) && !reason.startsWith(SCAN_TAG)) "$SCAN_TAG · $reason" else reason)
        saveAll(all)
    }

    // A044: the scan found a customer message nobody answered: put it on Waiting, reason "found by scan"
    @Synchronized
    fun noteScanFound(chatKey: String, name: String, pkg: String, text: String, greetingOnly: Boolean) {
        val all = loadAll()
        val o = record(all, chatKey, name, pkg, false)
        val p = o.getJSONArray("pending")
        val last = if (p.length() > 0) p.getJSONObject(p.length() - 1).optString("text") else null
        if (last != text) p.put(JSONObject().put("text", text).put("time", System.currentTimeMillis()))
        while (p.length() > 30) p.remove(0)
        o.put("lastInAt", System.currentTimeMillis()).put("answeredAt", 0L)
            .put("reason", SCAN_TAG + (if (greetingOnly) " (only an auto-greeting followed)" else ""))
        saveAll(all)
        val h = history(chatKey)
        if (h.isEmpty() || h.last().role != "user") add(chatKey, "user", text, 30)
    }

    // [P007] You or the app replied (or you marked it handled): the chat is no longer waiting
    @Synchronized
    fun noteAnswered(chatKey: String) {
        val all = loadAll()
        val o = all.optJSONObject(chatKey) ?: return
        deleteImages(o)
        o.put("pending", JSONArray()).put("answeredEver", true).put("reason", "").put("answeredAt", 0L)
        saveAll(all)
    }

    // A reply was sent (SINNO or a manual WhatsApp reply): stay on the Waiting list as green ✓
    @Synchronized
    fun markReplied(chatKey: String, reason: String = "replied") {
        val all = loadAll()
        val o = all.optJSONObject(chatKey) ?: return
        deleteImages(o)
        // A023: stay on the Waiting list as a green ✓ once a reply has actually been sent
        o.put("pending", JSONArray())
            .put("answeredAt", System.currentTimeMillis())
            .put("answeredEver", true)
            .put("reason", reason)
        saveAll(all)
    }

    @Synchronized
    fun markGroup(chatKey: String) {
        val all = loadAll()
        val o = all.optJSONObject(chatKey) ?: return
        o.put("group", true)
        saveAll(all)
    }

    // Last history line is the customer (or there is no reply recorded) → still unanswered
    fun isUnanswered(chatKey: String): Boolean {
        val h = history(chatKey)
        if (h.isNotEmpty()) return h.last().role == "user"
        val c = chat(chatKey) ?: return false
        return c.pending.isNotEmpty() && c.answeredAt == 0L
    }

    // [P008] Save a chat brought in from WhatsApp "Export chat"
    @Synchronized
    fun saveImported(chatKey: String, name: String, pkg: String, number: String?,
                     answeredEver: Boolean, pending: List<WaitMsg>, lastInAt: Long) {
        val all = loadAll()
        all.optJSONObject(chatKey)?.let { deleteImages(it) }
        val p = JSONArray()
        pending.forEach { m ->
            p.put(JSONObject().put("text", m.text).put("time", m.time).put("img", m.img ?: ""))
        }
        all.put(chatKey, JSONObject().put("key", chatKey).put("name", name).put("pkg", pkg)
            .put("number", number ?: "").put("group", false).put("firstSeen", System.currentTimeMillis())
            .put("lastInAt", lastInAt).put("answeredEver", answeredEver)
            .put("reason", "imported – needs a reply").put("imported", true).put("pending", p))
        saveAll(all)
    }

    private fun deleteImages(o: JSONObject) {
        val p = o.optJSONArray("pending") ?: return
        for (i in 0 until p.length()) {
            val f = p.getJSONObject(i).optString("img")
            if (f.isNotEmpty()) File(f).delete()
        }
    }

    // [P009] Chats waiting for a reply, newest first
    @Synchronized
    fun waiting(): List<Chat> {
        pruneAnswered()
        val hideGroups = Prefs(app).hideGroupFromWaiting(true)
        val all = loadAll()
        val out = mutableListOf<Chat>()
        all.keys().forEach { k ->
            val c = toChat(all.getJSONObject(k))
            if (c.pending.isEmpty()) return@forEach
            // A026: hide stored group chats from Waiting, badges and counts while the option is on
            if (hideGroups && c.group) return@forEach
            out.add(c)
        }
        return sortWaiting(out)
    }

    // Unanswered (red) chats only — used for badges and "Waiting (N)"
    fun waitingUnanswered(): List<Chat> = waiting().filter { isUnanswered(it.key) }

    fun sortWaiting(list: List<Chat>): List<Chat> {
        val red = list.filter { isUnanswered(it.key) }.sortedByDescending { it.lastInAt }
        val green = list.filter { !isUnanswered(it.key) }.sortedByDescending { it.lastInAt }
        return red + green
    }

    // Drop green chats older than the keep window (24h), unless "until cleared" (0)
    @Synchronized
    fun pruneAnswered() {
        val hours = Prefs(app).keepAnsweredHours
        if (hours <= 0) return
        val cutoff = System.currentTimeMillis() - hours * 3_600_000L
        val all = loadAll()
        var changed = false
        all.keys().forEach { k ->
            val o = all.optJSONObject(k) ?: return@forEach
            if ((o.optJSONArray("pending")?.length() ?: 0) == 0) return@forEach
            if (isUnanswered(k)) return@forEach
            val at = o.optLong("answeredAt")
            if (at in 1 until cutoff) {
                deleteImages(o)
                o.put("pending", JSONArray()).put("reason", "").put("answeredAt", 0L).put("answeredEver", true)
                changed = true
            }
        }
        if (changed) saveAll(all)
    }

    @Synchronized
    fun chat(chatKey: String): Chat? = loadAll().optJSONObject(chatKey)?.let { toChat(it) }

    // Pair(total waiting, of which new customers)
    fun waitingCounts(): Pair<Int, Int> {
        val w = waitingUnanswered()
        return Pair(w.size, w.count { it.isNew })
    }

    // [P012] ver005: chats with this name are answered (SINNO replied on the open chat)
    fun answeredByName(name: String) {
        waiting().filter { it.name == name }.forEach { markReplied(it.key) }
    }

    // ver005: the stored key for a chat name (live chats first), or a key made from the name
    fun keyForName(name: String, pkg: String): String =
        waiting().firstOrNull { it.name == name }?.key ?: "screen|$pkg|$name"

    // ---------------- Officer to respond (ver004) ----------------

    private val officerFile = File(app.filesDir, "officer.json")

    // One chat the AI handed over to the Officer
    data class Officer(val key: String, val name: String, val pkg: String, val number: String?,
                       val question: String, val aiReply: String, val time: Long)

    private fun loadOfficer(): JSONObject =
        if (officerFile.exists()) runCatching { JSONObject(officerFile.readText()) }.getOrElse { JSONObject() }
        else JSONObject()

    // [P010] The AI told the customer the Officer will follow up: put the chat on the Officer list
    @Synchronized
    fun noteOfficer(chatKey: String, name: String, pkg: String, question: String, aiReply: String) {
        val all = loadOfficer()
        all.put(chatKey, JSONObject().put("key", chatKey).put("name", name).put("pkg", pkg)
            .put("number", WaOpen.numberFromName(name) ?: "").put("question", question.take(600))
            .put("aiReply", aiReply.take(600)).put("time", System.currentTimeMillis()))
        officerFile.writeText(all.toString())
    }

    // [P011] The Officer has dealt with it (Done button, or you replied in WhatsApp)
    @Synchronized
    fun officerDone(chatKey: String) {
        val all = loadOfficer()
        if (all.remove(chatKey) != null) officerFile.writeText(all.toString())
    }

    // Newest first
    @Synchronized
    fun officerList(): List<Officer> {
        val all = loadOfficer()
        val out = mutableListOf<Officer>()
        all.keys().forEach { k ->
            val o = all.getJSONObject(k)
            out.add(Officer(o.getString("key"), o.optString("name"), o.optString("pkg"),
                o.optString("number").ifEmpty { null }, o.optString("question"),
                o.optString("aiReply"), o.optLong("time")))
        }
        return out.sortedByDescending { it.time }
    }

    // ---------------- Everyone who has written (ver009) ----------------

    // Non-group chats, newest first (people who have sent a message)
    @Synchronized
    fun allPeople(): List<Chat> {
        val all = loadAll()
        val out = mutableListOf<Chat>()
        all.keys().forEach { k ->
            val c = toChat(all.getJSONObject(k))
            if (!c.group) out.add(c)
        }
        return out.sortedByDescending { it.lastInAt }
    }

    // ---------------- Group membership / invites (ver009) ----------------

    private val joinedFile = File(app.filesDir, "group_joined.json")
    private val invitedFile = File(app.filesDir, "group_invited.json")
    private val reportFile = File(app.filesDir, "group_check_report.txt")

    private fun loadMap(f: File): JSONObject =
        if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrElse { JSONObject() } else JSONObject()

    private fun groupObj(all: JSONObject, group: String): JSONObject {
        val g = all.optJSONObject(group) ?: JSONObject()
        all.put(group, g)
        return g
    }

    fun contactId(number: String?, name: String): String =
        (number?.filter { it.isDigit() }?.ifEmpty { null } ?: name.trim()).lowercase()

    @Synchronized
    fun isJoined(group: String, number: String?, name: String): Boolean {
        if (group.isBlank()) return false
        val id = contactId(number ?: WaOpen.numberFromName(name), name)
        return loadMap(joinedFile).optJSONObject(group)?.has(id) == true
    }

    // True if this person is already on the joined list for any saved group
    @Synchronized
    fun isJoinedAny(number: String?, name: String): Boolean = joinedGroupName(number, name) != null

    // The group name they were marked as joined in, preferring the default group if present
    @Synchronized
    fun joinedGroupName(number: String?, name: String, prefer: String? = null): String? {
        val id = contactId(number ?: WaOpen.numberFromName(name), name)
        val all = loadMap(joinedFile)
        if (!prefer.isNullOrBlank() && all.optJSONObject(prefer)?.has(id) == true) return prefer
        all.keys().forEach { k ->
            val key = k as? String ?: k.toString()
            if (all.optJSONObject(key)?.has(id) == true) return key
        }
        return null
    }

    @Synchronized
    fun markJoined(group: String, number: String?, name: String, how: String) {
        if (group.isBlank()) return
        val all = loadMap(joinedFile)
        val g = groupObj(all, group)
        val id = contactId(number ?: WaOpen.numberFromName(name), name)
        g.put(id, JSONObject().put("name", name).put("number", number ?: "")
            .put("how", how).put("at", System.currentTimeMillis()))
        joinedFile.writeText(all.toString())
    }

    @Synchronized
    fun joinedCount(group: String): Int =
        if (group.isBlank()) 0 else loadMap(joinedFile).optJSONObject(group)?.length() ?: 0

    @Synchronized
    fun clearJoined(group: String) {
        val all = loadMap(joinedFile)
        all.remove(group)
        joinedFile.writeText(all.toString())
    }

    @Synchronized
    fun isInvited(group: String, number: String?, name: String): Boolean {
        if (group.isBlank()) return false
        val id = contactId(number ?: WaOpen.numberFromName(name), name)
        return loadMap(invitedFile).optJSONObject(group)?.has(id) == true
    }

    @Synchronized
    fun markInvited(group: String, number: String?, name: String) {
        if (group.isBlank()) return
        val all = loadMap(invitedFile)
        val g = groupObj(all, group)
        val id = contactId(number ?: WaOpen.numberFromName(name), name)
        g.put(id, JSONObject().put("name", name).put("at", System.currentTimeMillis()))
        invitedFile.writeText(all.toString())
    }

    @Synchronized
    fun clearInvited(group: String) {
        val all = loadMap(invitedFile)
        all.remove(group)
        invitedFile.writeText(all.toString())
    }

    fun saveGroupReport(text: String) = reportFile.writeText(text)
    fun lastGroupReport(): String? = if (reportFile.exists()) reportFile.readText() else null
}
