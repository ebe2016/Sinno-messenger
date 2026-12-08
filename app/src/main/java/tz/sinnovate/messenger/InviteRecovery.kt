/*
 * File: InviteRecovery.kt
 * Purpose: Pure rules for "adding the customer to the group failed -> make sure the invite goes out" (A051).
 * What it does: For each way the add can fail (WhatsApp's "Couldn't add … invite them privately" dialog,
 *               a grayed-out / unselectable group in the picker, a permission or admin denial, a
 *               "select group … timed out") it decides the steps: close the dialog / picker, go back to
 *               the customer's chat (opened by phone number), send the invite text with the group link.
 *               Also the outcome when no invite link is saved ("no invite link", never "failed").
 *               GroupCheck calls these; tools/test_invite_only_a051.py mirrors them and runs the
 *               four cases end to end on a simulated WhatsApp.
 */
package tz.sinnovate.messenger

object InviteRecovery {
    enum class Failure { COULDNT_ADD_DIALOG, GRAYED_GROUP, PERMISSION_DENIED, SELECT_TIMEOUT, OTHER_ADD_FAILURE }

    enum class Step { DISMISS_DIALOG, CLOSE_PICKER_AND_BACK, OPEN_CUSTOMER_CHAT_BY_NUMBER, SEND_INVITE_TEXT_WITH_LINK }

    // Ordered steps after the add failed. The dialog is closed first, then every screen between
    // (picker, contact info) is left with Back, then the customer's chat is opened by number.
    fun steps(f: Failure): List<Step> {
        val head = if (f == Failure.COULDNT_ADD_DIALOG) listOf(Step.DISMISS_DIALOG) else emptyList()
        return head + listOf(Step.CLOSE_PICKER_AND_BACK, Step.OPEN_CUSTOMER_CHAT_BY_NUMBER, Step.SEND_INVITE_TEXT_WITH_LINK)
    }

    // Outcome names used in the status line
    const val SENT = "invite sent"
    const val NO_LINK = "no invite link"
    const val ALREADY = "invite already sent"
    const val FAILED = "failed"

    // What the recovery ends with, given the facts. linkSaved = a group invite link is stored.
    fun outcome(alreadyInvited: Boolean, linkSaved: Boolean, chatReached: Boolean, sent: Boolean): String = when {
        alreadyInvited -> ALREADY
        !linkSaved -> NO_LINK
        !chatReached -> FAILED
        sent -> SENT
        else -> FAILED
    }

    // Classify the screen text / step that failed (used for the log wording)
    fun classify(step: String, screenText: String, rowDisabled: Boolean): Failure {
        val t = screenText.lowercase().replace('\u2019', '\'')
        val s = step.lowercase()
        return when {
            InviteDialog.matches(t) -> Failure.COULDNT_ADD_DIALOG
            rowDisabled -> Failure.GRAYED_GROUP
            listOf("only admins", "not an admin", "permission", "not allowed", "admin approval").any { t.contains(it) } ->
                Failure.PERMISSION_DENIED
            s.contains("select group") && s.contains("timed out") -> Failure.SELECT_TIMEOUT
            s.contains("select group") -> Failure.SELECT_TIMEOUT
            else -> Failure.OTHER_ADD_FAILURE
        }
    }
}
