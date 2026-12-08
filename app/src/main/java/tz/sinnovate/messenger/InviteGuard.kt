/*
 * File: InviteGuard.kt
 * Purpose: A055 – never send a WhatsApp group invitation to someone who is already in the group.
 * What it does: Decides, from what the contact info shows under "Groups in common", whether a customer is
 *               JOINED, NOT_JOINED or UNKNOWN for each ticked group, and turns that into a plan: invite
 *               only the groups the customer is certainly NOT in (and has not been invited to), report
 *               "already in <group> – no invite" when they are in all of them, and skip with
 *               "couldn't confirm membership" when it can't be read. Every invite path goes through
 *               GroupCheck.sendInviteMessage, which refuses to send unless membership was confirmed.
 *               Pure logic; mirrored in tools/test_invite_a055.py.
 * Created: 2026-12-08 (A055)
 */
package tz.sinnovate.messenger

object InviteGuard {
    enum class M { JOINED, NOT_JOINED, UNKNOWN }

    const val SKIP_WHY = "couldn't confirm membership"

    // legacyAny: with ONE ticked group any SINNOVATE group in common counts as joined (as before A053)
    // A056: NOT_JOINED only when the whole section was read: "No groups in common", or the rows after it
    // (Create group with / Add to groups / Clear chat / Block / Report) were reached. A "Groups in common" heading
    // alone is not enough: the rows can still be below the fold, so that is UNKNOWN (never an invite).
    fun membership(scan: GroupFlow.Scan, group: String, legacyAny: Boolean, others: List<String> = emptyList()): M {
        if (legacyAny && scan.joined) return M.JOINED
        if (GroupFlow.inCommon(scan, group, others)) return M.JOINED
        if (scan.sawSeeAll && !scan.expanded) return M.UNKNOWN          // the list is longer than what is shown
        return if (scan.noGroups || scan.sawAdd || scan.sawEnd) M.NOT_JOINED else M.UNKNOWN
    }

    data class Plan(
        val invite: List<GroupList.Group>,   // certainly not in these, not invited yet
        val joined: List<GroupList.Group>,   // already in these: never invited
        val unknown: List<GroupList.Group>   // could not tell: never invited
    )

    fun plan(groups: List<GroupList.Group>, status: (String) -> M, alreadyInvited: (String) -> Boolean): Plan {
        val joined = groups.filter { status(it.name) == M.JOINED }
        val unknown = groups.filter { status(it.name) == M.UNKNOWN }
        val invite = groups.filter { status(it.name) == M.NOT_JOINED && !alreadyInvited(it.name) }
        return Plan(invite, joined, unknown)
    }

    // "already in A, B – no invite"
    fun joinedLine(joined: List<GroupList.Group>): String =
        "already in " + joined.joinToString(", ") { it.name } + " – no invite"

    // The Row for a plan with nothing to send
    fun nothingToSend(p: Plan): Pair<String, String> =
        if (p.joined.isNotEmpty() && p.unknown.isEmpty()) "already in group" to joinedLine(p.joined)
        else if (p.unknown.isNotEmpty()) "skipped" to SKIP_WHY
        else "invite sent" to "invite already sent in an earlier run"
}
