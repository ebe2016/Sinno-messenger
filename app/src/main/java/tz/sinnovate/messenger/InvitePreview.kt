/*
 * File: InvitePreview.kt
 * Purpose: A055 – show exactly what an invitation will say before it goes out.
 * What it does: `build` makes the invite message (greeting with the first name, or the COMPLETE number when the chat
 *               title is a phone number; one group = just its link, several = one "• Name: link" line each). The very
 *               same function builds the text that GroupCheck types and sends, so the preview always matches.
 *               `view` is the live preview box under the invite text editor in the Group check gear (it updates as the
 *               text is typed; the groups come from the current ticks). The preview sheet for ✉ Send invite now and
 *               "Ask me before each automatic invite" is in FloatingBubble (GroupCheck.previewAsker).
 *               Mirrored in tools/test_invite_a055.py.
 * Created: 2026-12-08 (A055)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.TextView

object InvitePreview {
    const val SAMPLE = "+255 753 676 696"
    const val HEADING = "Preview (what will be sent)"

    fun build(template: String, title: String, groups: List<GroupList.Group>): String =
        GroupList.inviteText(template, GroupList.firstName(title), GroupList.withLink(groups))

    fun sample(template: String, ticked: List<GroupList.Group>): String {
        val body = build(template, SAMPLE, ticked)
        return if (GroupList.withLink(ticked).isEmpty()) "$body\n(no ticked group has an invite link yet)" else body
    }

    // A062: `link` (when the screen has a link box) makes the preview follow what is typed there too, and the
    // text of the preview is recomputed from the live boxes on EVERY key (before, it only followed the message box
    // and always used the link saved earlier).
    fun view(ctx: Context, tpl: EditText, ticked: () -> List<GroupList.Group>, link: EditText? = null,
             all: () -> List<GroupList.Group> = { emptyList() }): TextView {
        val v = TextView(ctx)
        v.setTextColor(UiKit.INK)
        v.textSize = UiKit.textSize(ctx) - 1f
        v.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 8), UiKit.dp(ctx, 10), UiKit.dp(ctx, 8))
        v.setBackgroundColor(0xFFEFF7F1.toInt())
        v.setTextIsSelectable(true)
        fun groups(): List<GroupList.Group> =
            if (link == null) ticked() else GroupList.withLiveLink(all(), ticked(), link.text.toString())
        fun paint() { v.text = sample(tpl.text.toString(), groups()) }
        paint()
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { paint() }
            override fun afterTextChanged(s: Editable?) { paint() }
        }
        tpl.addTextChangedListener(watcher)
        link?.addTextChangedListener(watcher)
        InfoMode.mark(v, "invite_preview")
        return v
    }
}
