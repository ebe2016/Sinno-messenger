/*
 * File: FloatButtons.kt
 * Purpose: Rules for the extra floating buttons (A073), shown next to the main floating button (MFB).
 * What it does: Pure functions only (no Android calls), mirrored by tools/test_float_buttons_a073.py:
 *               - the button record (label, icon, action, send mode, areas, position, on/off) and its JSON storage
 *                 (one Prefs key, fb_buttons, so the SINNOGRAM backup keeps it);
 *               - the actions a button can run, and which of them write text into the chat (those have a send mode:
 *                 follow SINNOGRAM's setting, write only, or write and send);
 *               - the areas a button can show up in (one-to-one chat, group chat, WhatsApp chat list, other apps,
 *                 plus the suggested home screen, unsaved numbers and chats waiting for a reply) and the area tags
 *                 of what is on screen now;
 *               - the positions (left, right, top or bottom edge, floating on its own, or attached to the MFB on
 *                 one of its four sides) and where each button goes on the screen;
 *               - at most MAX extra buttons.
 * Created: 2026-12-11 (A073)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject

object FloatButtons {
    const val MAX = 6

    // ---- actions ----
    const val A_REPLY = "reply"          // SINNO reply on the open chat
    const val A_COURSE = "course"        // send the relevant course link
    const val A_INVITE = "invite"        // send the WhatsApp group invite now
    const val A_CUSTOMER = "customer"    // one customer button (arg = CustomerButtons id)
    const val A_TEXT = "text"            // a saved text you wrote (arg = the text)
    const val A_INBOX = "inbox"          // open SINNOGRAM on Inbox
    const val A_OPEN_APP = "open_app"    // open SINNOGRAM
    val ACTIONS = listOf(A_REPLY, A_COURSE, A_INVITE, A_CUSTOMER, A_TEXT, A_INBOX, A_OPEN_APP)

    fun actionLabel(a: String): String = when (a) {
        A_REPLY -> "SINNO reply / Draft reply"
        A_COURSE -> "Send course link"
        A_INVITE -> "Send group invite now"
        A_CUSTOMER -> "Customer button (menu, courses, pay …)"
        A_TEXT -> "Saved text I write"
        A_INBOX -> "Open Inbox"
        else -> "Open SINNOGRAM"
    }

    fun defaultIcon(a: String, arg: String = ""): String = when (a) {
        A_REPLY -> "🤖"
        A_COURSE -> "🔗"
        A_INVITE -> "👥"
        A_CUSTOMER -> when (arg) {
            CustomerButtons.MENU -> "☰"
            CustomerButtons.COURSES -> "📚"
            CustomerButtons.SESSIONS -> "📅"
            CustomerButtons.CONTENT -> "📖"
            CustomerButtons.PAY -> "💳"
            CustomerButtons.REGISTER -> "📝"
            CustomerButtons.LOGIN -> "🔑"
            CustomerButtons.OFFICER -> "🙋"
            else -> "☰"
        }
        A_TEXT -> "💬"
        A_INBOX -> "📥"
        else -> "↗"
    }

    fun defaultLabel(a: String, arg: String = ""): String = when (a) {
        A_REPLY -> "Reply"
        A_COURSE -> "Course link"
        A_INVITE -> "Invite"
        A_CUSTOMER -> CustomerButtons.label(arg.ifBlank { CustomerButtons.MENU })
        A_TEXT -> "Saved text"
        A_INBOX -> "Inbox"
        else -> "SINNOGRAM"
    }

    // Actions that write text into the WhatsApp chat (they get a send mode); invite has its own flow
    fun writesText(a: String): Boolean = a == A_REPLY || a == A_COURSE || a == A_CUSTOMER || a == A_TEXT

    // Actions that need a WhatsApp chat open in front
    fun needsChat(a: String): Boolean = a == A_REPLY || a == A_COURSE || a == A_INVITE || a == A_CUSTOMER || a == A_TEXT

    // ---- send mode (each button chooses its own) ----
    const val S_APP = "app"       // follow SINNOGRAM's Manual / Automatic setting
    const val S_WRITE = "write"   // write only, you press Send
    const val S_SEND = "send"     // write and press Send
    val SEND_MODES = listOf(S_APP, S_WRITE, S_SEND)

    fun sendLabel(s: String): String = when (s) {
        S_WRITE -> "Write only – I press Send"
        S_SEND -> "Write and press Send"
        else -> "Follow SINNOGRAM's setting"
    }

    fun pressSend(mode: String, appAutomatic: Boolean): Boolean = when (mode) {
        S_WRITE -> false
        S_SEND -> true
        else -> appAutomatic
    }

    // ---- areas ----
    const val AR_CHAT_ONE = "chat_one"
    const val AR_CHAT_GROUP = "chat_group"
    const val AR_WA_LIST = "wa_list"
    const val AR_OTHER = "other"
    const val AR_HOME = "home"            // suggested: the phone's home screen
    const val AR_NEW_NUMBER = "new_number" // suggested: one-to-one chats with a number not saved in contacts
    const val AR_WAITING = "waiting"       // suggested: chats on the Waiting list (not answered yet)
    val AREAS = listOf(AR_CHAT_ONE, AR_CHAT_GROUP, AR_WA_LIST, AR_OTHER, AR_HOME, AR_NEW_NUMBER, AR_WAITING)

    fun areaLabel(a: String): String = when (a) {
        AR_CHAT_ONE -> "Inside one-to-one chats"
        AR_CHAT_GROUP -> "Inside group chats"
        AR_WA_LIST -> "WhatsApp chat list (no chat open)"
        AR_OTHER -> "Other apps"
        AR_HOME -> "Home screen (suggested)"
        AR_NEW_NUMBER -> "Chats with an unsaved number (suggested)"
        else -> "Chats waiting for a reply (suggested)"
    }

    // The areas a new button gets by default: where its action works
    fun defaultAreas(a: String): Set<String> = when (a) {
        A_INBOX, A_OPEN_APP -> setOf(AR_CHAT_ONE, AR_CHAT_GROUP, AR_WA_LIST)
        A_INVITE -> setOf(AR_CHAT_ONE)
        else -> setOf(AR_CHAT_ONE)
    }

    // A WhatsApp chat title that is a phone number (+255 712 345 678, 0712345678 …) = not saved in contacts
    fun looksUnsaved(title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        if (t.any { it.isLetter() }) return false
        val digits = t.count { it.isDigit() }
        return digits >= 7 && t.all { it.isDigit() || it in "+-()  ‪‬" }
    }

    // Tags of what is on screen now. fg: "wa" (WhatsApp in front), "home", "other" or "" (unknown / SINNOGRAM).
    fun screenTags(fg: String, chatOpen: Boolean, group: Boolean, chatTitle: String?, waiting: Boolean): Set<String> {
        return when (fg) {
            "wa" -> if (!chatOpen) setOf(AR_WA_LIST) else if (group) setOf(AR_CHAT_GROUP) else {
                val s = mutableSetOf(AR_CHAT_ONE)
                if (chatTitle != null && looksUnsaved(chatTitle)) s.add(AR_NEW_NUMBER)
                if (waiting) s.add(AR_WAITING)
                s
            }
            "home" -> setOf(AR_HOME)
            "other" -> setOf(AR_OTHER)
            else -> emptySet()
        }
    }

    fun visible(b: Btn, tags: Set<String>): Boolean = b.on && b.areas.any { it in tags }

    // The area of the screen now that a new button gets ("Create a button here", "New button here")
    // (unsaved numbers and waiting chats are one-to-one chats, so the broad "one-to-one chats" is used for those)
    fun mainArea(tags: Set<String>): String? = listOf(AR_CHAT_ONE, AR_CHAT_GROUP,
        AR_WA_LIST, AR_HOME, AR_OTHER).firstOrNull { it in tags }

    // "Hide in this area": drop every area the screen now matches, so the button no longer shows here
    fun hideHere(areas: Set<String>, tags: Set<String>): Set<String> = areas.filterNot { it in tags }.toSet()

    // ---- positions ----
    const val P_FREE = "free"      // floating on its own: stays where you drop it
    const val P_LEFT = "left"
    const val P_RIGHT = "right"
    const val P_TOP = "top"
    const val P_BOTTOM = "bottom"
    const val P_MFB = "mfb"        // attached to the main floating button (side = above / below / left / right)
    val POSITIONS = listOf(P_MFB, P_FREE, P_LEFT, P_RIGHT, P_TOP, P_BOTTOM)

    const val SIDE_ABOVE = "above"
    const val SIDE_BELOW = "below"
    const val SIDE_LEFT = "left"
    const val SIDE_RIGHT = "right"
    val SIDES = listOf(SIDE_ABOVE, SIDE_BELOW, SIDE_LEFT, SIDE_RIGHT)

    fun positionLabel(p: String): String = when (p) {
        P_FREE -> "Floating on its own (drag it anywhere)"
        P_LEFT -> "Left edge"
        P_RIGHT -> "Right edge"
        P_TOP -> "Top"
        P_BOTTOM -> "Bottom (above the message box)"
        else -> "Attached to the main floating button"
    }

    fun sideLabel(s: String): String = when (s) {
        SIDE_BELOW -> "Below it"
        SIDE_LEFT -> "On its left"
        SIDE_RIGHT -> "On its right"
        else -> "Above it"
    }

    // Default side next to the MFB: towards the middle of the screen
    fun defaultSide(mfbX: Int, screenW: Int): String = if (mfbX + 28 < screenW / 2) SIDE_RIGHT else SIDE_LEFT

    data class Geo(val screenW: Int, val screenH: Int, val size: Int, val gap: Int, val top: Int, val bottom: Int,
                   val mfbX: Int, val mfbY: Int, val mfbSize: Int)

    // Where a button goes. slot = its place among the visible buttons that share the same position (and side).
    fun place(pos: String, side: String, slot: Int, freeX: Int, freeY: Int, g: Geo): Pair<Int, Int> {
        val step = g.size + g.gap
        val (x, y) = when (pos) {
            P_FREE -> Pair(if (freeX < 0) g.screenW - g.size - g.gap * 2 else freeX,
                if (freeY < 0) g.screenH / 2 + slot * step else freeY)
            P_LEFT -> Pair(g.gap, (g.screenH * 35 / 100) + slot * step)
            P_RIGHT -> Pair(g.screenW - g.size - g.gap, (g.screenH * 35 / 100) + slot * step)
            P_TOP -> Pair(g.screenW / 2 - g.size / 2 + centred(slot) * step, g.top)
            P_BOTTOM -> Pair(g.screenW / 2 - g.size / 2 + centred(slot) * step, g.screenH - g.bottom - g.size)
            else -> {
                val cx = g.mfbX + (g.mfbSize - g.size) / 2
                val cy = g.mfbY + (g.mfbSize - g.size) / 2
                val n = slot + 1
                when (side) {
                    SIDE_BELOW -> Pair(cx, g.mfbY + g.mfbSize + g.gap + slot * step)
                    SIDE_LEFT -> Pair(g.mfbX - n * step, cy)
                    SIDE_RIGHT -> Pair(g.mfbX + g.mfbSize + g.gap + slot * step, cy)
                    else -> Pair(cx, g.mfbY - n * step)
                }
            }
        }
        return Pair(x.coerceIn(0, maxOf(0, g.screenW - g.size)), y.coerceIn(0, maxOf(0, g.screenH - g.size)))
    }

    // 0, +1, -1, +2, -2 … so a row on the top or bottom grows from the centre outwards
    fun centred(slot: Int): Int = if (slot == 0) 0 else if (slot % 2 == 1) (slot + 1) / 2 else -(slot / 2)

    // Group key for slots: buttons in the same place stack one after another
    fun slotKey(b: Btn): String = if (b.pos == P_MFB) "mfb:" + b.side else b.pos

    // ---- the record ----
    data class Btn(
        val id: String,
        val label: String,
        val icon: String,
        val action: String,
        val arg: String = "",
        val send: String = S_APP,
        val areas: Set<String>,
        val pos: String = P_MFB,
        val side: String = SIDE_ABOVE,
        val x: Int = -1,
        val y: Int = -1,
        val on: Boolean = true
    )

    fun newButton(id: String, action: String, arg: String = "", areas: Set<String>? = null,
                  pos: String = P_MFB, side: String = SIDE_ABOVE): Btn =
        Btn(id, defaultLabel(action, arg), defaultIcon(action, arg), action, arg, S_APP,
            areas ?: defaultAreas(action), pos, side)

    // A button that cannot run (saved text empty, customer button unknown) is not saved
    fun problem(b: Btn): String? = when {
        b.action !in ACTIONS -> "Choose what the button does"
        b.action == A_TEXT && b.arg.isBlank() -> "Write the text this button sends"
        b.action == A_CUSTOMER && b.arg !in CustomerButtons.ALL -> "Choose which customer button"
        b.areas.none { it in AREAS } -> "Tick at least one place where the button shows up"
        b.label.isBlank() && b.icon.isBlank() -> "Give the button a label or an icon"
        else -> null
    }

    fun canAdd(count: Int): Boolean = count < MAX

    fun toJson(list: List<Btn>): String {
        val a = JSONArray()
        list.forEach { b ->
            a.put(JSONObject()
                .put("id", b.id).put("label", b.label).put("icon", b.icon).put("action", b.action)
                .put("arg", b.arg).put("send", b.send).put("areas", JSONArray(b.areas.filter { it in AREAS }))
                .put("pos", b.pos).put("side", b.side).put("x", b.x).put("y", b.y).put("on", b.on))
        }
        return a.toString()
    }

    fun parse(raw: String?): List<Btn> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val action = o.optString("action")
                if (action !in ACTIONS) return@mapNotNull null
                val ar = o.optJSONArray("areas")
                val areas = if (ar == null) defaultAreas(action)
                    else (0 until ar.length()).map { ar.optString(it) }.filter { it in AREAS }.toSet()
                Btn(
                    id = o.optString("id").ifBlank { "fb$i" },
                    label = o.optString("label"),
                    icon = o.optString("icon"),
                    action = action,
                    arg = o.optString("arg"),
                    send = o.optString("send").takeIf { it in SEND_MODES } ?: S_APP,
                    areas = areas,
                    pos = o.optString("pos").takeIf { it in POSITIONS } ?: P_MFB,
                    side = o.optString("side").takeIf { it in SIDES } ?: SIDE_ABOVE,
                    x = o.optInt("x", -1),
                    y = o.optInt("y", -1),
                    on = o.optBoolean("on", true)
                )
            }.take(MAX)
        } catch (_: Exception) { emptyList() }
    }

    // Replace (same id) or append; never more than MAX
    fun upsert(list: List<Btn>, b: Btn): List<Btn> {
        val i = list.indexOfFirst { it.id == b.id }
        if (i >= 0) return list.toMutableList().also { it[i] = b }
        return if (canAdd(list.size)) list + b else list
    }

    fun remove(list: List<Btn>, id: String): List<Btn> = list.filterNot { it.id == id }

    fun move(list: List<Btn>, id: String, by: Int): List<Btn> {
        val i = list.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j < 0 || j >= list.size) return list
        return list.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
    }

    // One line for the list screen
    fun summary(b: Btn): String {
        val what = when (b.action) {
            A_CUSTOMER -> "Customer button: " + CustomerButtons.label(b.arg)
            A_TEXT -> "Saved text: " + b.arg.replace("\n", " ").take(40) + if (b.arg.length > 40) "…" else ""
            else -> actionLabel(b.action)
        }
        val where = b.areas.filter { it in AREAS }.sortedBy { AREAS.indexOf(it) }
            .joinToString(", ") { areaLabel(it).replace(" (suggested)", "") }
        val pos = if (b.pos == P_MFB) "attached to the main button, " + sideLabel(b.side).lowercase() else positionLabel(b.pos).lowercase()
        val send = if (writesText(b.action)) " · " + sendLabel(b.send) else ""
        return "$what$send\nShows: $where\nPlace: $pos"
    }
}
