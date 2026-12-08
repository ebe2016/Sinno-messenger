/*
 * File: InviteModeUi.kt
 * Purpose: The two mutually exclusive toggles for "If the customer is not in the group" (A051):
 *          "Try to add first, send link if it fails" and "Send group invitation only (don't try to add)".
 *          They replace the A040 dropdown on the Quick actions card, the Group check gear and Settings.
 * What it does: Builds the two tick boxes (A053: CheckBox, labelled A and B). Turning one on turns the other off (in the UI and in prefs);
 *               turning the active one off is refused (one mode is always chosen). Choosing a toggle
 *               marks the mode as picked by the user, so later upgrades do not change it.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.util.TypedValue
import android.widget.CheckBox
import android.widget.LinearLayout

object InviteModeUi {
    const val TRY_ADD = "Try to add first, send link if it fails"
    const val INVITE_ONLY = "Send group invitation only (don't try to add)"
    // A053: the two tick boxes' labels (the A051 wording is the explanation under each)
    const val LABEL_A = "A. Check and invite automatically"
    const val LABEL_B = "B. Send invitation only"

    fun add(ctx: Context, box: LinearLayout, prefs: Prefs, onChanged: () -> Unit) {
        val mode = prefs.inviteIfNotJoined
        lateinit var addSw: CheckBox
        lateinit var onlySw: CheckBox
        fun choose(newMode: String) {
            prefs.inviteIfNotJoined = newMode
            addSw.isChecked = newMode == GroupInvitePolicy.ADD
            onlySw.isChecked = newMode == GroupInvitePolicy.LINK
            onChanged()
        }
        fun tick(label: String, on: Boolean, onChange: (Boolean) -> Unit): CheckBox = CheckBox(ctx).apply {
            text = label
            isChecked = on
            setTextColor(UiKit.INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(ctx))
            setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 6))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        addSw = tick(LABEL_A, mode == GroupInvitePolicy.ADD) { on ->
            if (on) choose(GroupInvitePolicy.ADD) else addSw.isChecked = prefs.inviteIfNotJoined == GroupInvitePolicy.ADD
        }
        onlySw = tick(LABEL_B, mode == GroupInvitePolicy.LINK) { on ->
            if (on) choose(GroupInvitePolicy.LINK) else onlySw.isChecked = prefs.inviteIfNotJoined == GroupInvitePolicy.LINK
        }
        addSw.contentDescription = "$LABEL_A ($TRY_ADD)"
        onlySw.contentDescription = "$LABEL_B ($INVITE_ONLY)"
        InfoMode.mark(addSw, "invite_if_not_joined")
        InfoMode.mark(onlySw, "invite_if_not_joined")
        box.addView(addSw)
        box.addView(UiKit.label(ctx, TRY_ADD, 0.8f, false, UiKit.MUTED).apply { setPadding(UiKit.dp(ctx, 36), 0, 0, 0) })
        box.addView(onlySw)
        box.addView(UiKit.label(ctx, INVITE_ONLY, 0.8f, false, UiKit.MUTED).apply { setPadding(UiKit.dp(ctx, 36), 0, 0, 0) })
        if (mode == GroupInvitePolicy.MARK) {
            box.addView(UiKit.label(ctx, "Currently: Only mark Not joined (no invite). Tick one of the two above to send invites.",
                0.85f, false, UiKit.MUTED))
        }
    }
}
