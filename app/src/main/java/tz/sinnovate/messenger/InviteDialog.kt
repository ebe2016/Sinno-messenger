/*
 * File: InviteDialog.kt
 * Purpose: Recognise WhatsApp's "Couldn't add +255… to 1 group. You can invite them privately to join."
 *          dialog (WhatsApp and WhatsApp Business, English and Swahili) and make sure the customer gets
 *          the group invite (A050).
 * What it does: The accessibility service calls onWindow() whenever a WhatsApp window changes. When
 *               the screen text matches the dialog (loosely: "invite them privately", "couldn't add" +
 *               "invite", or the Swahili wording), and the Group check switch is on, it hands over to
 *               GroupCheck.startInviteAfterDialog: dismiss the dialog, open the contact's chat and send
 *               the configured invite text with the group link, once (recorded in the invited list).
 *               It does nothing while a Group check is already running (that run handles its own
 *               dialog). The pure rules (matches, numberIn) are mirrored in tools/test_invite_a050.py.
 * Created: 2026-12-08 (A050)
 */
package tz.sinnovate.messenger

import android.content.Context

object InviteDialog {
    // Loose matching on purpose: WhatsApp changes the wording between versions and languages.
    private val phrases = listOf(
        "invite them privately", "invite privately", "invite him privately", "invite her privately",
        "mwalike faraghani", "mwalike kwa faragha", "alika faraghani", "alika kwa faragha"
    )
    private val couldntAdd = listOf("couldn't add", "couldn\u2019t add", "could not add", "can't add", "can\u2019t add",
        "haikuweza kumwongeza", "haikuweza kuongeza", "imeshindwa kuongeza", "imeshindikana kuongeza")
    private val inviteWords = listOf("invite", "alika", "mwalike", "mwaliko")

    fun matches(screenText: String): Boolean {
        val t = screenText.lowercase().replace('\u2019', '\'')
        if (phrases.any { t.contains(it.replace('\u2019', '\'')) }) return true
        return couldntAdd.any { t.contains(it.replace('\u2019', '\'')) } && inviteWords.any { t.contains(it) }
    }

    private val numberRe = Regex("\\+\\s*\\d[\\d\\s\\-]{7,16}\\d")

    // "Couldn't add +255 717 448 412 to 1 group" -> 255717448412 (null when no number is shown)
    fun numberIn(screenText: String): String? =
        numberRe.find(screenText)?.value?.filter { it.isDigit() }?.takeIf { it.length in 9..15 }

    @Volatile private var lastNumber = ""
    @Volatile private var lastAt = 0L
    private const val DEBOUNCE_MS = 90_000L

    // Called from the accessibility service (main thread) for WhatsApp / WhatsApp Business windows
    fun onWindow(ctx: Context, a11y: WaAccessibilityService, pkg: String) {
        val words = a11y.screenWords()
        if (!matches(words)) return
        if (GroupCheck.busy) return
        val prefs = Prefs(ctx)
        val store = ChatStore(ctx)
        val number = numberIn(words)
        val now = System.currentTimeMillis()
        val id = number ?: "?"
        if (id == lastNumber && now - lastAt < DEBOUNCE_MS) return
        lastNumber = id; lastAt = now
        val person = number?.let { n -> store.allPeople().firstOrNull { it.number?.filter { c -> c.isDigit() } == n } }
        val name = person?.name ?: number?.let { "+$it" } ?: "this contact"
        if (!prefs.checkInviteAfterReply) {
            store.log(name, "INFO", "WhatsApp could not add them to the group; no invite sent because the Group check switch is off")
            GroupAddAfterReply.status(ctx, name, "WhatsApp could not add them – no invite sent (the Group check switch is off)")
            return
        }
        GroupAddAfterReply.status(ctx, name, "WhatsApp could not add them to the group – sending the invite…")
        store.log(name, "INFO", "WhatsApp's \"Couldn't add … invite them privately\" dialog appeared; sending the invite")
        val run = GroupCheck(ctx, prefs, store, onProgress = { }, onDone = { })
        run.startInviteAfterDialog(name, number, pkg) { row ->
            val line = when (row.outcome) {
                "invite sent" -> "invite sent" + (if (row.detail.isNotBlank()) " (${row.detail})" else "")
                "no invite link" -> "no invite sent – no invite link set (open Group check and paste it)"
                else -> "invite NOT sent – ${row.detail.ifBlank { row.outcome }}"
            }
            store.log(name, "INFO", "Group invite after the add failed: $line")
            AutoReplyLog.record(ctx, name, "GROUP", "Invite after WhatsApp could not add: $line")
            GroupAddAfterReply.status(ctx, name, line)
        }
    }
}
