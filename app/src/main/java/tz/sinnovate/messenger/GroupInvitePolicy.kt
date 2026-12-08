/*
 * File: GroupInvitePolicy.kt
 * Purpose: One clear "check the default group after each reply, invite if not joined" policy (A040).
 * What it does: Maps the new switch and "If the customer is not in the group" dropdown onto the
 *               older prefs (postReplyGroupCheck, addToGroupAfterAutoReply, groupCheckOnly,
 *               groupInviteOnFail) so the old controls show the same choice and nothing
 *               double-invites. Pure helpers are mirrored in tools/test_group_invite_after.py.
 */
package tz.sinnovate.messenger

object GroupInvitePolicy {

    const val LINK = "link"   // send the invite message; do not try to add
    const val ADD = "add"     // try to add, then send the link if that fails
    const val MARK = "mark"   // only mark Not joined

    const val SWITCH_LABEL = "Check SINNOVATE INSTITUTE GROUP 2 after each reply – invite if not joined"
    const val MODE_LABEL = "If the customer is not in the group"

    val MODE_OPTIONS = listOf(
        LINK to "Send group invitation only",
        ADD to "Try to add, then send link if it fails",
        MARK to "Only mark Not joined"
    )

    fun normMode(v: String?): String = when (v?.lowercase()) {
        ADD -> ADD
        MARK -> MARK
        else -> LINK
    }

    data class Legacy(
        val addAfterAutoReply: Boolean,
        val postReplyGroupCheck: String,
        val groupCheckOnly: Boolean,
        val groupInviteOnFail: Boolean
    )

    // What the new switch and dropdown mean for the older prefs
    fun toLegacy(on: Boolean, mode: String): Legacy {
        if (!on) return Legacy(false, "off", groupCheckOnly = mode == MARK || mode == LINK, groupInviteOnFail = mode != MARK)
        return when (normMode(mode)) {
            ADD -> Legacy(true, "auto", groupCheckOnly = false, groupInviteOnFail = true)
            MARK -> Legacy(true, "auto", groupCheckOnly = true, groupInviteOnFail = false)
            else -> Legacy(true, "auto", groupCheckOnly = true, groupInviteOnFail = true)
        }
    }

    // Recover the switch and dropdown from older prefs (used once to migrate)
    fun fromLegacy(addAfterAutoReply: Boolean, postReplyGroupCheck: String,
                   groupCheckOnly: Boolean, groupInviteOnFail: Boolean): Pair<Boolean, String> {
        val on = addAfterAutoReply || postReplyGroupCheck == "auto"
        val mode = when {
            !groupCheckOnly && groupInviteOnFail -> ADD
            groupCheckOnly && !groupInviteOnFail -> MARK
            else -> LINK
        }
        return on to mode
    }

    // Pure (mirrored in tools/test_invite_only_a051.py)
    fun switchUntouchedToInviteOnly(userSet: Boolean, stored: String?): Boolean =
        !userSet && stored?.lowercase() == ADD

    fun needsInviteLink(on: Boolean, mode: String): Boolean = on && normMode(mode) != MARK

    fun modeLabel(mode: String): String = MODE_OPTIONS.firstOrNull { it.first == normMode(mode) }?.second
        ?: MODE_OPTIONS.first().second
}
