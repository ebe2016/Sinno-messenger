/*
 * File: InviteModeUi.kt
 * Purpose: The two mutually exclusive toggles for "If the customer is not in the group" (A051):
 *          "Try to add first, send link if it fails" and "Send group invitation only (don't try to add)".
 *          They replace the A040 dropdown on the Quick actions card, the Group check gear and Settings.
 * What it does: Builds the two Switch rows. Turning one on turns the other off (in the UI and in prefs);
 *               turning the active one off is refused (one mode is always chosen). Choosing a toggle
 *               marks the mode as picked by the user, so later upgrades do not change it.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.widget.LinearLayout
import android.widget.Switch

object InviteModeUi {
    const val TRY_ADD = "Try to add first, send link if it fails"
    const val INVITE_ONLY = "Send group invitation only (don't try to add)"

    fun add(ctx: Context, box: LinearLayout, prefs: Prefs, onChanged: () -> Unit) {
        val mode = prefs.inviteIfNotJoined
        lateinit var addSw: Switch
        lateinit var onlySw: Switch
        fun choose(newMode: String) {
            prefs.inviteIfNotJoined = newMode
            addSw.isChecked = newMode == GroupInvitePolicy.ADD
            onlySw.isChecked = newMode == GroupInvitePolicy.LINK
            onChanged()
        }
        addSw = UiKit.switch(ctx, TRY_ADD, mode == GroupInvitePolicy.ADD) { on ->
            if (on) choose(GroupInvitePolicy.ADD) else addSw.isChecked = prefs.inviteIfNotJoined == GroupInvitePolicy.ADD
        }
        onlySw = UiKit.switch(ctx, INVITE_ONLY, mode == GroupInvitePolicy.LINK) { on ->
            if (on) choose(GroupInvitePolicy.LINK) else onlySw.isChecked = prefs.inviteIfNotJoined == GroupInvitePolicy.LINK
        }
        InfoMode.mark(addSw, "invite_if_not_joined")
        InfoMode.mark(onlySw, "invite_if_not_joined")
        box.addView(addSw)
        box.addView(onlySw)
        if (mode == GroupInvitePolicy.MARK) {
            box.addView(UiKit.label(ctx, "Currently: Only mark Not joined (no invite). Turn on one of the two above to send invites.",
                0.85f, false, UiKit.MUTED))
        }
    }
}
