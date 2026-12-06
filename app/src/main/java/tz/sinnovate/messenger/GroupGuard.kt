/*
 * File: GroupGuard.kt
 * Purpose: Robust WhatsApp group detection and the hard rule for when a group may be auto-replied (A026).
 * What it does: Decides whether a chat is a group from many signals (MessagingStyle flag,
 *               conversation title, distinct senders, "Name: text" lines, @g.us JIDs, a stored
 *               sticky flag, accessibility markers). When the evidence is unclear, it treats
 *               the chat as a group. A group is never auto-sent unless the send was approved
 *               by a tap, the group is allow-listed, or the admin has turned off "Require my
 *               approval for group replies" and the global groups switch is on. Pure logic,
 *               no Android calls — mirrored by tools/test_group_guard.py.
 */
package tz.sinnovate.messenger

object GroupGuard {

    const val NEEDS_APPROVAL = "Group – needs approval"
    const val BLOCKED = "blocked group auto-reply"
    const val GROUPS_OFF = "group chat (groups are off)"

    data class Signals(
        val isGroupConversation: Boolean? = null,
        val conversationTitle: String? = null,
        val notificationTitle: String? = null,
        val senders: List<String> = emptyList(),
        val selfName: String? = null,
        val shortcutId: String? = null,
        val sbnTag: String? = null,
        val storedGroup: Boolean = false,
        val a11yGroup: Boolean = false,
        val textLines: List<String> = emptyList()
    )

    fun looksLikeGroup(s: Signals): Boolean {
        if (s.storedGroup || s.a11yGroup) return true
        if (s.isGroupConversation == true) return true
        if (!s.conversationTitle.isNullOrBlank()) return true
        if (isGroupJid(s.shortcutId) || isGroupJid(s.sbnTag)) return true
        val others = distinctOthers(s.senders, s.selfName)
        if (others.size >= 2) return true
        val display = s.conversationTitle?.ifBlank { null } ?: s.notificationTitle
        val prefixed = prefixedSenders(s.textLines)
        val names = (others + prefixed).map { norm(it) }.filter { it.isNotEmpty() }.distinct()
        if (display != null && names.isNotEmpty() && names.none { titleMatchesSender(display, it) }) {
            return true
        }
        if (display != null && looksLikeGroupTitle(display)) return true
        if (isDirectJid(s.shortcutId) || isDirectJid(s.sbnTag)) return false
        if (s.isGroupConversation == false) return false
        if (display != null && looksLikeDirectTitle(display) && names.size <= 1) return false
        // Unsure: missing extras, no clear 1-to-1 shape — treat as a group
        if (display.isNullOrBlank() && names.isEmpty() && s.isGroupConversation == null &&
            s.shortcutId.isNullOrBlank() && s.sbnTag.isNullOrBlank()) return false
        return display == null || !looksLikeDirectTitle(display)
    }

    // Hard send rule. approvedByTap always wins. Otherwise a group may auto-send only when
    // the groups switch is on AND (approval is not required, or this group is allow-listed).
    fun canAutoSend(
        isGroup: Boolean,
        groupsSwitchOn: Boolean,
        approvalRequired: Boolean,
        allowListed: Boolean,
        approvedByTap: Boolean
    ): Boolean {
        if (!isGroup) return true
        if (approvedByTap) return true
        if (!groupsSwitchOn) return false
        if (!approvalRequired) return true
        return allowListed
    }

    fun skipGroupReason(
        isGroup: Boolean,
        groupsSwitchOn: Boolean,
        approvalRequired: Boolean,
        allowListed: Boolean
    ): String? {
        if (!isGroup) return null
        if (!groupsSwitchOn) return GROUPS_OFF
        if (approvalRequired && !allowListed) return NEEDS_APPROVAL
        return null
    }

    fun isGroupJid(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val s = raw.lowercase()
        return s.endsWith("@g.us") || s.contains("@g.us") || s.contains("g.us") && s.contains("@")
    }

    fun isDirectJid(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val s = raw.lowercase()
        return s.endsWith("@s.whatsapp.net") || s.contains("@s.whatsapp.net")
    }

    fun looksLikeGroupTitle(title: String): Boolean {
        val n = title.lowercase()
        if (n.contains("group") || n.contains("kikundi") || n.contains("vikundi") ||
            n.contains("committee") || n.contains("family") || n.contains("familia") ||
            n.contains("class") || n.contains("team")) return true
        val words = title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.size >= 4 && !looksLikePhone(title)
    }

    fun looksLikeDirectTitle(title: String): Boolean {
        if (looksLikePhone(title)) return true
        if (looksLikeGroupTitle(title)) return false
        val words = title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.isNotEmpty() && words.size <= 3
    }

    fun looksLikePhone(title: String): Boolean =
        title.trim().matches(Regex("^\\+?\\d[\\d\\s\\-()]{6,}$"))

    fun prefixedSenders(lines: List<String>): List<String> =
        lines.mapNotNull { prefixedSender(it) }

    fun prefixedSender(line: String): String? {
        val m = Regex("^([A-Za-z][A-Za-z0-9 .'\\-]{0,40}):\\s+\\S").find(line.trim()) ?: return null
        val name = m.groupValues[1].trim()
        if (name.equals("http", true) || name.equals("https", true) || name.equals("tel", true)) return null
        return name
    }

    fun distinctOthers(senders: List<String>, selfName: String?): List<String> {
        val self = selfName?.let { norm(it) } ?: ""
        return senders.map { norm(it) }.filter { it.isNotEmpty() && it != self }.distinct()
    }

    fun titleMatchesSender(title: String, sender: String): Boolean {
        val t = norm(title)
        val s = norm(sender)
        if (t.isEmpty() || s.isEmpty()) return false
        return t == s || t.contains(s) || s.contains(t)
    }

    fun norm(s: String): String = s.trim().lowercase().replace(Regex("\\s+"), " ")
}
