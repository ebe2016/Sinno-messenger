/*
 * File: QuickActionsConfig.kt
 * Purpose: Which rows the Quick actions menu shows, in what order, and the action buttons you add (A074).
 * What it does: Pure rules (mirrored by tools/test_quick_actions_a074.py). The built-in rows are Reply with SINNO,
 *               Send course link, Create post, Select & Sender, More actions and Floating buttons; each can be
 *               shown or hidden and moved. You can add up to MAX_CUSTOM rows of your own, of the same kinds as the
 *               floating buttons (SINNO reply, course link, group invite, a customer button, a saved text, Inbox,
 *               open SINNOGRAM), each with its own send mode. "Close" is not in the list: it is always last.
 *               Stored as JSON in the Prefs key qa_rows; "" (or Restore) = the original list. Built-in rows that a
 *               newer version adds appear at the end, switched on.
 * Created: 2026-12-11 (A074)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject

object QuickActionsConfig {
    const val MAX_CUSTOM = 8

    const val REPLY = "reply"
    const val COURSE = "course"
    const val POST = "post"
    const val SENDER = "sender"
    const val MORE = "more"
    const val FLOATING = "floating"
    val BUILTIN = listOf(REPLY, COURSE, POST, SENDER, MORE, FLOATING)

    fun builtinLabel(id: String): String = when (id) {
        REPLY -> "Reply with SINNO / Draft reply"
        COURSE -> "Send course link"
        POST -> "Create post"
        SENDER -> "Select & Sender"
        MORE -> "More actions"
        else -> "Floating buttons"
    }

    data class Row(
        val id: String,
        val on: Boolean = true,
        // custom rows only (builtin rows leave these blank)
        val label: String = "",
        val icon: String = "",
        val action: String = "",
        val arg: String = "",
        val send: String = FloatButtons.S_APP
    ) {
        val custom: Boolean get() = id !in BUILTIN
    }

    fun original(): List<Row> = BUILTIN.map { Row(it) }

    // Saved order; unknown or broken rows dropped; missing built-in rows appended (on); custom rows capped
    fun parse(raw: String?): List<Row> {
        if (raw.isNullOrBlank()) return original()
        val rows = mutableListOf<Row>()
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank() || rows.any { it.id == id }) continue
                if (id in BUILTIN) { rows.add(Row(id, o.optBoolean("on", true))); continue }
                val action = o.optString("action")
                if (action !in FloatButtons.ACTIONS) continue
                if (rows.count { it.custom } >= MAX_CUSTOM) continue
                rows.add(Row(id, o.optBoolean("on", true), o.optString("label"), o.optString("icon"), action,
                    o.optString("arg"), o.optString("send").takeIf { it in FloatButtons.SEND_MODES } ?: FloatButtons.S_APP))
            }
        } catch (_: Exception) { return original() }
        BUILTIN.filter { b -> rows.none { it.id == b } }.forEach { rows.add(Row(it)) }
        return rows
    }

    fun toJson(rows: List<Row>): String {
        val a = JSONArray()
        rows.forEach { r ->
            val o = JSONObject().put("id", r.id).put("on", r.on)
            if (r.custom) o.put("label", r.label).put("icon", r.icon).put("action", r.action).put("arg", r.arg).put("send", r.send)
            a.put(o)
        }
        return a.toString()
    }

    fun visible(rows: List<Row>): List<Row> = rows.filter { it.on }

    fun canAddCustom(rows: List<Row>): Boolean = rows.count { it.custom } < MAX_CUSTOM

    fun upsert(rows: List<Row>, r: Row): List<Row> {
        val i = rows.indexOfFirst { it.id == r.id }
        if (i >= 0) return rows.toMutableList().also { it[i] = r }
        return if (!r.custom || canAddCustom(rows)) rows + r else rows
    }

    // Built-in rows cannot be deleted, only hidden
    fun remove(rows: List<Row>, id: String): List<Row> = rows.filterNot { it.id == id && it.custom }

    fun move(rows: List<Row>, id: String, by: Int): List<Row> {
        val i = rows.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j < 0 || j >= rows.size) return rows
        return rows.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
    }

    // A custom row that cannot run is not saved
    fun problem(r: Row): String? = when {
        !r.custom -> null
        r.action !in FloatButtons.ACTIONS -> "Choose what the action does"
        r.action == FloatButtons.A_TEXT && r.arg.isBlank() -> "Write the text this action sends"
        r.action == FloatButtons.A_CUSTOMER && r.arg !in CustomerButtons.ALL -> "Choose which customer button"
        r.label.isBlank() -> "Give the action a name"
        else -> null
    }

    fun newCustom(id: String, action: String = FloatButtons.A_TEXT, arg: String = ""): Row =
        Row(id, true, FloatButtons.defaultLabel(action, arg), FloatButtons.defaultIcon(action, arg), action, arg, FloatButtons.S_APP)

    fun customSub(r: Row): String = when (r.action) {
        FloatButtons.A_CUSTOMER -> "Customer button: " + CustomerButtons.label(r.arg)
        FloatButtons.A_TEXT -> r.arg.replace("\n", " ").take(50) + if (r.arg.length > 50) "…" else ""
        else -> FloatButtons.actionLabel(r.action)
    } + if (FloatButtons.writesText(r.action)) " · " + FloatButtons.sendLabel(r.send) else ""
}
