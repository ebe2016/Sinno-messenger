/*
 * File: ActionsSheet.kt
 * Purpose: A065 (redesign phase 1, step 3) – the compact Actions panel of the small floating card and the half-screen panel.
 * What it does: Pure rules (mirrored in tools/test_actions_a065.py): which actions the compact panel shows and in what
 *               order. It replaces the three tab chips there. In a WhatsApp chat the reply and course-link actions come
 *               first; a running invite always puts ⏹ Stop inviting on top. Every action runs the handler that already
 *               exists (SINNO reply / Reply now, Send course link, Stop inviting, the Waiting / Officer lists, Open SINNOGRAM),
 *               so nothing behaves differently – only the layout is new. "More actions" shows the full Quick actions view
 *               (pause, sleep, group check, status) inside the panel, and Inbox shows Waiting / Officer inside the panel.
 * Created: 2026-12-09 (A065)
 */
package tz.sinnovate.messenger

object ActionsSheet {
    const val STOP = "stop"
    const val REPLY = "reply"
    const val COURSE = "course"
    const val INBOX = "inbox"
    const val MORE = "more"
    const val OPEN_APP = "open_app"

    // Views of the compact panel (not stored: the panel always opens on its Actions)
    const val VIEW_ACTIONS = "actions"
    const val VIEW_INBOX = "inbox"
    const val VIEW_MORE = "more"

    fun items(chatOpen: Boolean, invitesRunning: Boolean, replyShown: Boolean, courseShown: Boolean): List<String> {
        val out = mutableListOf<String>()
        if (invitesRunning) out.add(STOP)
        val chatActions = listOfNotNull(if (replyShown) REPLY else null, if (courseShown) COURSE else null)
        if (chatOpen) { out.addAll(chatActions); out.add(INBOX) }
        else { out.add(INBOX); out.addAll(chatActions) }
        out.add(MORE)
        out.add(OPEN_APP)
        return out
    }

    // Manual send mode writes a draft you send yourself; Automatic sends it
    fun replyLabel(automatic: Boolean): String = if (automatic) "🤖  SINNO reply (sends)" else "🤖  Draft reply"

    fun label(id: String, waiting: Int, officer: Int, automatic: Boolean): String = when (id) {
        STOP -> "⏹  Stop inviting"
        REPLY -> replyLabel(automatic)
        COURSE -> "🔗  Send course link"
        INBOX -> "📥  Inbox · Waiting $waiting · Officer $officer"
        MORE -> "⋯  More actions"
        else -> "↗  Open SINNOGRAM"
    }

    fun chatLine(chat: String?, remembered: String?): String = when {
        chat != null -> "Current chat: $chat"
        remembered != null -> "No chat in front · last chat: $remembered"
        else -> "Open a chat in WhatsApp"
    }

    // The list shown inside the compact Inbox view (Handled lives in the app's Inbox)
    fun inboxTab(stored: String?): String = if (stored == NavShell.TAB_OFFICER) NavShell.TAB_OFFICER else NavShell.TAB_WAITING
}
