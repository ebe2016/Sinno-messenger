/*
 * File: GroupList.kt
 * Purpose: The list of WhatsApp groups SINNO checks and invites to (A053) – pure logic.
 * What it does: Each group has a name, an invite link and a tick (selected). The earlier single
 *               "group name + invite link" becomes the first, ticked entry. Helpers: which groups
 *               are ticked, which still need an invitation for one customer (the "invited once"
 *               record is per group), the invitation text with the links of all those groups, the
 *               card summary ("Invitation only · 2 groups") and list editing.
 *               Mirrored in tools/test_ui_a053.py.
 * Created: 2026-12-08 (A053)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject

object GroupList {
    data class Group(val id: String, val name: String, val link: String, val selected: Boolean = true)

    fun toJson(gs: List<Group>): String {
        val a = JSONArray()
        gs.forEach { a.put(JSONObject().put("id", it.id).put("n", it.name).put("l", it.link).put("x", it.selected)) }
        return a.toString()
    }

    fun parse(json: String): List<Group> = try {
        val a = JSONArray(json)
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Group(o.optString("id", "g$it"), o.optString("n", ""), o.optString("l", ""), o.optBoolean("x", true))
        }
    } catch (_: Exception) { emptyList() }

    // The earlier single name + link become the first, ticked group
    fun migrate(name: String, link: String): List<Group> =
        if (name.isBlank()) emptyList() else listOf(Group("g1", name.trim(), link.trim(), true))

    fun selected(gs: List<Group>): List<Group> = gs.filter { it.selected && it.name.isNotBlank() }

    // The group the older single-group code reads: the first ticked one, else the first
    fun primary(gs: List<Group>): Group? = selected(gs).firstOrNull() ?: gs.firstOrNull()

    // Ticked groups this customer has not been invited to and is not in yet
    fun pending(gs: List<Group>, invited: (String) -> Boolean, joined: (String) -> Boolean): List<Group> =
        selected(gs).filter { !invited(it.name) && !joined(it.name) }

    fun withLink(gs: List<Group>): List<Group> = gs.filter { it.link.isNotBlank() }

    // {link} becomes the link (one group) or one "• Name: link" line per group (several)
    // A055: {name} = the first word of a saved contact's name, but the COMPLETE number when the chat title is a phone
    // number ("+255 753 676 696"), so the greeting never shows a cut-off "+255"
    fun firstName(title: String): String {
        val t = title.trim()
        if (SavedContact.looksLikeNumber(t)) return t
        return t.substringBefore(" ").ifBlank { t }
    }

    // A062: the link a customer gets is ONLY the URL. WhatsApp's "Share invite link" copies a whole sentence
    // ("Follow this link to join my WhatsApp group: https://chat.whatsapp.com/CODE?s=sh&p=a&iam=2"); when that was
    // pasted into the link box the sentence went out inside every invitation. The first web address in the text
    // is kept (for chat.whatsapp.com without the share tracking query); text without any address is kept as typed.
    private val URL_RX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    fun cleanLink(raw: String): String {
        val t = raw.trim()
        val m = URL_RX.find(t) ?: return t
        val u = m.value.trimEnd('.', ',', ';', ':', ')', ']', '!', '?')
        return if (u.contains("://chat.whatsapp.com/", ignoreCase = true)) u.substringBefore("?").substringBefore("#") else u
    }

    // A062: the groups as the preview shows them while typing: the first ticked group's link is the text now in the
    // link box (not only the saved one). Nothing ticked yet: the link box alone makes one group.
    fun withLiveLink(all: List<Group>, ticked: List<Group>, live: String): List<Group> {
        val primary = primary(all)
        if (ticked.isEmpty()) return if (live.isBlank()) emptyList() else listOf(Group("live", "", live, true))
        return ticked.map { if (primary != null && it.id == primary.id) it.copy(link = live) else it }
    }

    fun inviteText(template: String, firstName: String, groups: List<Group>): String {
        val links = withLink(groups).map { it.copy(link = cleanLink(it.link)) }.filter { it.link.isNotBlank() }
        val linkText = when (links.size) {
            0 -> ""
            1 -> links[0].link
            else -> links.joinToString("") { "\n• ${it.name}: ${it.link}" }
        }
        return template.replace("{name}", firstName).replace("{link}", linkText)
    }

    fun summary(on: Boolean, invitationOnly: Boolean, addMode: Boolean, gs: List<Group>): String {
        if (!on) return "Off"
        val mode = if (addMode) "Check and invite" else if (invitationOnly) "Invitation only" else "Only mark Not joined"
        val n = selected(gs).size
        val total = gs.size
        val g = when {
            total == 0 -> "no groups"
            n == total -> if (n == 1) "1 group" else "$n groups"
            else -> "$n of $total groups"
        }
        return "$mode · $g"
    }

    fun newId(gs: List<Group>): String {
        var n = gs.size + 1
        while (gs.any { it.id == "g$n" }) n++
        return "g$n"
    }

    fun add(gs: List<Group>, name: String, link: String): List<Group> =
        if (name.isBlank()) gs else gs + Group(newId(gs), name.trim(), cleanLink(link), true)
    fun edit(gs: List<Group>, id: String, name: String, link: String): List<Group> =
        gs.map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }, link = cleanLink(link)) else it }
    fun remove(gs: List<Group>, id: String): List<Group> = gs.filter { it.id != id }
    fun tick(gs: List<Group>, id: String, on: Boolean): List<Group> =
        gs.map { if (it.id == id) it.copy(selected = on) else it }

    // One Row outcome for a customer checked against several groups (most important first)
    private val OUTCOME_ORDER = listOf("stopped", "failed", "skipped", "saved contact", "no invite link", "invite sent", "added", "not in group", "already in group")
    fun combineOutcome(outcomes: List<String>): String =
        OUTCOME_ORDER.firstOrNull { it in outcomes } ?: outcomes.firstOrNull() ?: "failed"

    fun names(gs: List<Group>): String = selected(gs).joinToString(", ") { it.name }
}
