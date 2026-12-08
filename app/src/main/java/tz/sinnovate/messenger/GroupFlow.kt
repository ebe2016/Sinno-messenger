/*
 * File: GroupFlow.kt
 * Purpose: Pure text rules for the "Check WhatsApp group" flow (no Android calls, easy to test).
 * What it does: Normalises group names so "SINNOVATE INSTITUTE 🎓" matches "SINNOVATE INSTITUTE"
 *               but never "SINNOVATE INSTITUTE GROUP 2"; reads the lines of WhatsApp's contact
 *               info screen to decide "already joined" (a SINNOVATE group listed under Groups in
 *               common) versus "not joined" (No groups in common, or none with SINNOVATE); knows
 *               the English and Swahili row labels; and holds the default group choices.
 * Created: 2026-12-06 (ver012)
 */
package tz.sinnovate.messenger

object GroupFlow {

    const val GROUP_2 = "SINNOVATE INSTITUTE GROUP 2"   // default
    const val GROUP_1 = "SINNOVATE INSTITUTE"
    const val DEFAULT_GROUP = GROUP_2
    const val KEYWORD = "sinnovate"

    // Letters and digits only, lowercase, single spaces (emoji and punctuation dropped)
    fun norm(s: String): String {
        val sb = StringBuilder()
        var space = true
        for (ch in s.lowercase()) {
            if (Character.isLetterOrDigit(ch)) { sb.append(ch); space = false }
            else if (!space) { sb.append(' '); space = true }
        }
        return sb.toString().trim()
    }

    // A saved name that matches a preset (ignoring case/emoji) becomes the preset; blank = default
    fun canonicalGroup(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return DEFAULT_GROUP
        return when (norm(t)) {
            norm(GROUP_2) -> GROUP_2
            norm(GROUP_1) -> GROUP_1
            else -> t
        }
    }

    // Never allowed as a pick, whatever the user typed
    fun isStatusRow(s: String): Boolean {
        val n = norm(s)
        return n == "my status" || n == "status yangu" || n.startsWith("my status ")
    }

    val addToGroupsLabels = listOf("add to groups", "add to group", "ongeza kwenye vikundi", "ongeza kwenye kikundi")
    private val noGroupsStarts = listOf("no groups in common", "no common groups", "hakuna vikundi", "hakuna kikundi")
    // A055: the "See all" row that expands a long "Groups in common" list
    val seeAllLabels = listOf("see all", "view all", "angalia zote", "ona zote")
    private fun isSeeAll(n: String) = seeAllLabels.any { n == it || n.startsWith("$it ") }
    private val terminators = listOf(
        "create group with", "unda kikundi", "add to group", "ongeza kwenye",
        "clear chat", "futa gumzo", "block", "zuia", "report", "ripoti"
    )
    private val groupsHeading = Regex("^(\\d+ )?groups? in common( \\d+)?$")

    data class Scan(
        val joined: Boolean,
        val noGroups: Boolean,
        val sawGroupsHeading: Boolean,
        val sawAdd: Boolean,
        val sawEnd: Boolean,
        val joinedGroup: String? = null,
        // A053: every line of the "Groups in common" section (to tell WHICH of several groups they are in)
        val commonGroups: List<String> = emptyList(),
        // A055: a "See all" row was seen, and whether the full list was opened and read
        val sawSeeAll: Boolean = false,
        val expanded: Boolean = false
    ) {
        val groupsKnown get() = noGroups || sawGroupsHeading
        // A057: do NOT stop at "Add to groups": in WhatsApp Business the "Groups in common" section can be BELOW
        // "Create group with" and "Add to groups", so the scan keeps scrolling until the real end (Clear chat / Block / Report)
        val done get() = joined || sawEnd
    }

    // A041: "not joined" is certain when the groups section was seen, or the scan reached the
    // Add to group row or the end of contact info (Block / Report) without a SINNOVATE group
    fun notJoinedKnown(scan: Scan): Boolean = !scan.joined && (scan.groupsKnown || scan.sawAdd || scan.sawEnd)

    // A053: is the customer in THIS group (several groups are ticked)? Exact name in "Groups in common"
    // A055: also accepts a name WhatsApp shortened with "…" ("SINNOVATE INSTITUTE GR…")
    // A056: emoji, symbols, case and extra whitespace are ignored ("SINNOVATE INSTITUTE 🎓" = "SINNOVATE INSTITUTE");
    // the group name may also sit inside a longer row text (the subtitle "Hussein, +255 …" merged into the row), as whole
    // words. `others` = the other ticked groups: a row that belongs to a longer-named one ("… GROUP 2") is not a match.
    fun matchesGroup(line: String, group: String, others: List<String> = emptyList()): Boolean {
        val g = norm(group)
        val n = norm(line)
        if (g.isEmpty() || n.isEmpty()) return false
        if (n == g) return true
        val longer = others.map { norm(it) }.filter { it.length > g.length && (it == n || n.startsWith("$it ")) }
        if (longer.isEmpty() && " $n ".contains(" $g ")) return true
        val cut = line.trim().endsWith("…") || line.trim().endsWith("...")
        return cut && n.length >= 8 && g.startsWith(n)
    }

    fun inCommon(scan: Scan, group: String, others: List<String> = emptyList()): Boolean =
        scan.commonGroups.any { matchesGroup(it, group, others) }

    // A057: one group per person. The customer is in SOME SINNOVATE group when a "Groups in common" row contains
    // "sinnovate" (any group, emoji and case ignored) or matches any configured group (any group on the list, ticked or not).
    fun anySinnovateGroup(scan: Scan, configured: List<String> = emptyList()): String? {
        for (line in scan.commonGroups) {
            val n = norm(line)
            if (n.contains(KEYWORD) || configured.any { matchesGroup(line, it) }) {
                val g = configured.firstOrNull { matchesGroup(line, it) }
                return g ?: line.trim()
            }
        }
        if (scan.joined) return scan.joinedGroup?.trim() ?: "a SINNOVATE group"
        return null
    }

    private fun isCreateRow(n: String) = n.startsWith("create group with") || n.startsWith("unda kikundi")
    private fun isAddRow(n: String) = addToGroupsLabels.any { n == it || n.startsWith("$it ") }
    private fun isTerminator(n: String) = terminators.any { n == it || n.startsWith("$it ") }

    // lines = visible texts of the contact info screen in reading order (collected while scrolling)
    fun analyze(lines: List<String>): Scan {
        var inSection = false
        var joined = false
        var noGroups = false
        var heading = false
        var add = false
        var end = false
        var joinedGroup: String? = null
        val common = mutableListOf<String>()
        var seeAll = false
        var afterHeading = false       // A058: the "N Groups in common" heading was seen and the real end not yet
        for (raw in lines) {
            val n = norm(raw)
            if (n.isEmpty()) continue
            if (noGroupsStarts.any { n.startsWith(it) }) { noGroups = true; inSection = false; afterHeading = false; continue }
            if (groupsHeading.matches(n) || (n.startsWith("vikundi") && (n.contains("pamoja") || n.contains("mnavyo")))) {
                heading = true; inSection = true; afterHeading = true; continue
            }
            if (inSection && isSeeAll(n)) { seeAll = true; continue }
            // A058: on WhatsApp Business "Create group with" and "Add to groups" sit BETWEEN the "2 Groups in common"
            // heading and the group rows. They are not the end of the section: keep reading until Clear chat / Block / Report.
            val middleRow = afterHeading && (isAddRow(n) || isCreateRow(n))
            if (isAddRow(n)) { add = true; if (!middleRow) inSection = false; continue }
            if (isTerminator(n)) {
                if (n.startsWith("clear chat") || n.startsWith("futa gumzo") || n.startsWith("block") ||
                    n.startsWith("zuia") || n.startsWith("report") || n.startsWith("ripoti")) { end = true; afterHeading = false }
                if (!middleRow) inSection = false
                continue
            }
            if (inSection) common.add(raw.trim())
            if (inSection && n.contains(KEYWORD)) {
                joined = true
                if (joinedGroup == null) joinedGroup = raw.trim()
            }
        }
        return Scan(joined, noGroups, heading, add, end, joinedGroup, common, seeAll)
    }

    private val selectedCount = Regex("(\\d+) (of|kati ya) (\\d+)")

    // "0 of 10 selected" -> 0 ; null when this is not the Add to groups picker
    fun selectedOf(lines: List<String>): Int? {
        for (raw in lines) {
            val m = selectedCount.find(norm(raw)) ?: continue
            return m.groupValues[1].toIntOrNull()
        }
        return null
    }
}
