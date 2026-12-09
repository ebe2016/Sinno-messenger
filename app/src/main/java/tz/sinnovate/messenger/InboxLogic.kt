/*
 * File: InboxLogic.kt
 * Purpose: A064 (redesign phase 1, step 2) – the Inbox: Waiting, Officer and Handled, from the records the app already keeps.
 * What it does: Pure rules (mirrored in tools/test_inbox_a064.py). Waiting = ChatStore.waiting() (unchanged). Officer =
 *               ChatStore.officerList() (unchanged). Handled (new view, no new list): chats in chats.json whose reply was
 *               recorded (repliedAt – by SINNO, by you, or "Mark handled") or whose Officer hand-over was resolved
 *               (officerDoneAt, written from A064 on) in the last 7 days, that are not waiting again. Newest first, at most 50.
 * Created: 2026-12-09 (A064)
 */
package tz.sinnovate.messenger

object InboxLogic {
    const val HANDLED_DAYS = 7
    const val HANDLED_MAX = 50
    private const val DAY = 86_400_000L

    data class Handled(val key: String, val name: String, val pkg: String, val number: String?, val at: Long, val how: String)

    // The newest of the two "done" moments decides the time and the wording
    fun handled(chats: List<ChatStore.Chat>, unanswered: (String) -> Boolean, now: Long,
                hideGroups: Boolean, days: Int = HANDLED_DAYS): List<Handled> {
        val from = now - days * DAY
        return chats.asSequence()
            .filter { !(hideGroups && it.group) }
            .mapNotNull { c ->
                val at = maxOf(c.repliedAt, c.officerDoneAt)
                if (at <= 0L || at < from || at > now + DAY) return@mapNotNull null
                if (unanswered(c.key)) return@mapNotNull null          // waiting again: it is on Waiting, not Handled
                val how = if (c.officerDoneAt >= c.repliedAt && c.officerDoneAt > 0L) "Officer resolved"
                    else if (c.reason.isNotBlank()) c.reason else "Replied / marked handled"
                Handled(c.key, c.name, c.pkg, c.number, at, how)
            }
            .sortedByDescending { it.at }
            .take(HANDLED_MAX)
            .toList()
    }

    fun ago(now: Long, t: Long): String {
        if (t <= 0L) return ""
        val m = (now - t) / 60_000L
        return when {
            m < 1 -> "just now"
            m < 60 -> "$m min ago"
            m < 24 * 60 -> "${m / 60} h ago"
            m < 48 * 60 -> "yesterday"
            else -> "${m / (24 * 60)} days ago"
        }
    }

    fun officerSub(question: String, aiReply: String): String {
        val q = question.trim().replace('\n', ' ')
        val a = aiReply.trim().replace('\n', ' ')
        return listOfNotNull(q.takeIf { it.isNotEmpty() }?.let { "Asked: " + it.take(140) },
            a.takeIf { it.isNotEmpty() }?.let { "AI said: " + it.take(140) }).joinToString(" · ")
    }

    fun segmentLabel(tab: String, n: Int): String = when (tab) {
        NavShell.TAB_WAITING -> "Waiting ($n)"
        NavShell.TAB_OFFICER -> "Officer ($n)"
        else -> "Handled ($n)"
    }
}
