/*
 * File: HelpTexts.kt
 * Purpose: Short plain-English explanations for Info mode (the shared 'i' control).
 * What it does: One key per control or settings section. Texts describe the real behaviour
 *               and are shown in a small popup while Info mode is on (taps do not run the action).
 * Created: 2026-12-06 (ver015)
 */
package tz.sinnovate.messenger

object HelpTexts {

    private val all = mapOf(
        "info" to "Info mode: the i in the green title bar turns this on. Then tap any control to read a short explanation of what it does. Nothing is changed until you leave Info mode.",
        "text_size" to "Makes the text in this screen larger or smaller. You will find it in the title-bar gear, together with Save size.",
        "save_size" to "When ticked, the text size you set is remembered the next time you open SINNO.",
        "text_size_gear" to "Reset the text size to 16, or save the current size so it is kept after a restart.",
        "header_gear" to "Opens the panel's settings: text size and Save size, updates, the floating icon, lock screen, and which quick actions are shown.",
        "header_half" to "Docks the panel to the bottom half of the screen. Tap again to float it as a card you can move.",
        "header_full" to "Expands the panel to fill the screen. Tap again to return to the floating card.",
        "header_min" to "Closes the panel and leaves only the small SINNO icon, which you can drag and tap to reopen.",
        "header_drag" to "Drag the panel to move it, or in half-screen mode drag this handle to change its height.",
        "tab_quick" to "Quick actions for the WhatsApp chat that is open: reply, pause, sleep, group check, and auto-reply.",
        "tab_officer" to "Chats the AI handed to a person. They stay here until you clear them. The number is how many are still listed.",
        "tab_waiting" to "Customers still on the list. A red ✖ means no reply after their last message; a green ✓ means someone already replied. The number counts only unanswered (red) chats.",
        "tab_gear" to "Options for these lists: confirm before clearing, and how long answered (green) chats stay before they disappear.",
        "reply" to "Writes a reply to the WhatsApp chat that is open, using the website knowledge. In Automatic send mode it also taps Send; in Manual it only fills the box.",
        "send_mode" to "Choose whether SINNO only writes the reply (Manual) or also taps WhatsApp's Send for you (Automatic).",
        "post_reply_group" to "After a reply is actually sent, SINNO can look in the person's contact info under Groups in common for any group whose name contains SINNOVATE. It never adds them to a group unless you tap Add.",
        "post_reply_off" to "Do not check WhatsApp groups after a reply. The Check WhatsApp group button on Quick actions still works when you tap it.",
        "post_reply_manual" to "After the reply is sent, a Check group button appears. Tap it to open the contact info and look for a SINNOVATE group. Nothing is added unless you then tap Add.",
        "post_reply_auto" to "After the reply is sent, SINNO waits a couple of seconds and then checks Groups in common by itself. If the person is not in a SINNOVATE group, it only shows a note and an Add button — it never adds them automatically.",
        "post_reply_check" to "Opens this chat's contact info, scrolls to Groups in common, and looks for any group containing SINNOVATE. Then it comes back to the chat. If they are not in one, you can choose to add them to the default group.",
        "post_reply_add" to "Adds this person to the default SINNOVATE WhatsApp group (the same Add to groups flow as Check WhatsApp group, with the invite-link fallback if adding is blocked). Only runs when you tap this button.",
        "course" to "Writes a short reply with the most relevant course link from the knowledge base, for the chat that is open.",
        "pause" to "Pauses auto-replies for the open chat, for the length set in the gear (default one hour).",
        "pause_gear" to "Choose how long Pause AI lasts: 15 minutes up to several hours, until tomorrow, or a custom time.",
        "sleep_now" to "Starts a one-off sleep immediately, until a time you pick. Auto-replies and group checks stay off until then. This does not change the regular 00:30–05:00 schedule.",
        "wake_now" to "Clears the one-off Sleep now. The regular overnight schedule still applies if you are inside those hours.",
        "time_format" to "Choose whether clock times are shown in 12-hour form (6:29 AM) or 24-hour form (06:29). Until you pick, SINNO follows the phone's own setting. In 24-hour form a small (24-hour) hint appears next to Start.",
        "sleep_gear" to "Turn the regular overnight sleep schedule on or off, and set its start and end times on this phone's clock.",
        "officer_send" to "Adds the open chat to the Officer list, so a person can follow it up.",
        "group_check" to "Goes through your 1-to-1 chats and adds people to the default WhatsApp group, or marks them as already joined. Blocked during sleep hours.",
        "group_gear" to "Set the default group, delays, check-only, the invite link if adding fails, and reset the joined or invited lists.",
        "auto_reply" to "Master switch for automatic replies to incoming WhatsApp messages. Off means SINNO will not answer on its own.",
        "auto_reply_gear" to "Opens Settings for which chats and groups the app watches and replies to.",
        "clear" to "Removes this chat from the Waiting or Officer list. It does not delete the WhatsApp conversation. If Confirm before clearing is on, you must tap twice.",
        "status_unanswered" to "Red ✖: the customer's latest message does not yet have a reply after it, from SINNO or from a manual WhatsApp reply.",
        "status_answered" to "Green ✓: a reply was already sent after the customer's last message. The chat stays here until you clear it, or until it expires if you chose 24 hours.",
        "updates" to "Checks the public releases list for a newer SINNO MESSENGER app and offers to install it.",
        "floating" to "The floating icon can sit on all apps or only on WhatsApp. Android will not draw it over the lock screen.",
        "lock_screen" to "Adds a lock-screen notification and a small SINNO panel for pause, sleep and auto-reply. Anyone holding the phone could use those controls. Customer messages are never shown there.",
        "confirm_clear" to "When on, Clear (and the swipe delete icon) asks for a second tap. When off, one tap removes the row straight away.",
        "keep_answered" to "Green (already answered) chats can stay on the Waiting list for 24 hours, or until you clear them yourself.",
        "settings_ai" to "Choose the AI provider, model and API key, and test that the key works.",
        "settings_chats" to "Which WhatsApp apps to watch, whether to reply in groups, and optional ignore or reply-only lists.",
        "settings_timing" to "Human-like delays, typing speed, pause after you reply, and the hourly reply limit.",
        "settings_quiet" to "Older quiet-hours setting: no automatic replies between the start and end hour.",
        "settings_sleep" to "Overnight silence and Sleep now until… Times use this phone's clock, in 12-hour (with AM/PM) or 24-hour form — choose with the gear beside Start and End. Incoming messages are left as Waiting, with no burst of replies when sleep ends.",
        "settings_knowledge" to "The website and timetable text the AI uses to answer, and how often it is refreshed.",
        "settings_photos" to "Whether the AI may look at photos from live or imported chats.",
        "settings_backup" to "When the Cloud API bot is answering this number, turn this on so this app stays silent and only logs.",
        "resize" to "Drag this corner to make the floating panel larger or smaller."
    )

    operator fun get(key: String): String? = all[key]

    fun has(key: String) = all.containsKey(key)
}
