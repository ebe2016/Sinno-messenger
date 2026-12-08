/*
 * File: StatusExplain.kt
 * Purpose: A054 – explain the Group check and Auto-reply status lines in plain words and say what to do.
 * What it does: Splits a stored "Group check: <customer> – <what>" line into the customer and the
 *               result, sorts group-check and auto-reply results into kinds (failed to select the
 *               group, no invite link, accessibility off, notification gone, AI failed, …) with a
 *               plain-words reason and next step, and decides when a stored result is stale (older
 *               app version, or more than 6 hours old) and how to mark it ("(old, from A050)").
 *               Pure logic; mirrored in tools/test_status_actions_a054.py.
 * Created: 2026-12-08 (A054)
 */
package tz.sinnovate.messenger

object StatusExplain {
    const val STALE_MS = 6L * 60 * 60_000L
    const val HINT = "  › Details"

    // ---- splitting the stored line ----
    data class Split(val customer: String, val what: String)

    fun splitGroupLine(line: String): Split {
        val body = line.removePrefix("Group check:").trim()
        val i = body.indexOf(" – ")
        return if (i < 0) Split("", body) else Split(body.substring(0, i).trim(), body.substring(i + 3).trim())
    }

    // ---- group check kinds ----
    data class Explain(val kind: String, val reason: String, val todo: String, val problem: Boolean, val waiting: Boolean)

    private fun has(t: String, vararg words: String) = words.any { t.contains(it) }

    fun group(what: String, groups: String): Explain {
        val t = what.lowercase()
        val g = groups.ifBlank { "the group" }
        return when {
            has(t, "stopped by user") -> Explain("stopped",
                "You tapped ⏹ Stop inviting. The step that was running was cancelled and the queue was cleared. Nothing was left half-typed in a chat.",
                "Nothing to do. Customers are checked again after their next reply.", false, false)
            has(t, "couldn't confirm membership", "couldn\u2019t confirm membership") -> Explain("unsure",
                "SINNO could not read the customer's \"Groups in common\" (the contact info did not open, the list could not be read, or it timed out), so it could not tell whether they are already in $g. To avoid inviting someone who is already in the group, no invite was sent.",
                "Tap 🔁 Retry check to read it again. If you know they are not in the group, tap ✉ Send invite now (it asks you to confirm).", true, false)
            has(t, "saved contact") && has(t, "no invite") -> Explain("saved",
                "This number is saved as a contact on your phone, and \"Invite only numbers not saved as contacts\" is ticked, so no invite was sent.",
                "Nothing to do. To invite saved contacts too, untick that box in the Group check gear. ✉ Send invite now asks for a second tap before it sends anyway.", false, false)
            has(t, "saved contact") -> Explain("unsure_saved",
                "SINNO could not tell whether this number is a saved contact (no contacts access and an unclear chat title), so no invite was sent.",
                "Allow contacts access in the Group check gear, then tap 🔁 Retry check.", true, false)
            has(t, "already in") && has(t, "no invite") -> Explain("joined",
                "The customer is already in $g, so no invite was sent.",
                "Nothing to do. ✉ Send invite now will ask for a second tap before it sends anyway.", false, false)
            has(t, "select group") && has(t, "grayed", "greyed", "disabled") -> Explain("grayed",
                "SINNO opened WhatsApp's \"Add to groups\" list but $g was grayed out, so it could not be picked. WhatsApp greys a group out when you can't add people to it (for example only admins can add).",
                "Tap ✉ Send invite now to send the invitation with the link instead, or change the group in the Group check gear.", true, false)
            has(t, "select group") -> Explain("select_timeout",
                "SINNO opened WhatsApp's \"Add to groups\" list but could not find or pick $g in time. This happens when the group is further down the list, was renamed, or WhatsApp was slow. Since A051 a failed add is followed by the invitation, so a newer check does not stop here.",
                "Tap 🔁 Retry check to try again with the current setting (B. Send invitation only never opens that list), or ✉ Send invite now to send the invitation.", true, false)
            has(t, "no invite link") -> Explain("no_link",
                "No group invite link is saved, so SINNO could not send an invitation.",
                "Open the Group check gear, add the invite link to the group, then tap 🔁 Retry check.", true, false)
            has(t, "accessibility") -> Explain("accessibility",
                "SINNO accessibility is off, so SINNO cannot read or tap WhatsApp screens.",
                "Turn on SINNO accessibility, then tap 🔁 Retry check.", true, false)
            has(t, "screen is off", "screen off") -> Explain("screen_off",
                "The phone screen was off, so SINNO could not use WhatsApp.",
                "Turn the screen on and tap 🔁 Retry check.", true, false)
            has(t, "sleep", "quiet hours") -> Explain("deferred",
                "The check waited because SINNO was sleeping or in quiet hours.",
                "It runs by itself when that ends. Tap 🔁 Retry check to run it now.", false, true)
            has(t, "switch is off") -> Explain("off",
                "The Group check switch was off, so no check was made.",
                "Turn on \"Group check on\" in the Group check gear.", false, false)
            has(t, "group chat") -> Explain("group_chat",
                "This is a group chat. The group check is only for 1-to-1 chats.",
                "Nothing to do.", false, false)
            has(t, "couldn't add", "could not add", "privacy", "invite-only", "permission", "admin") -> Explain("add_blocked",
                "WhatsApp did not let SINNO add the customer to $g (privacy settings, invite only, or admin permission).",
                "Tap ✉ Send invite now to send the invitation with the link.", true, false)
            has(t, "failed") -> Explain("failed",
                "The check did not finish: $what",
                "Tap 🔁 Retry check to try again, or ✉ Send invite now to send the invitation.", true, false)
            has(t, "invited", "invite sent") -> Explain("invited",
                "The invitation to $g was sent to this customer.",
                "Nothing to do unless you want to send it again with ✉ Send invite now.", false, false)
            has(t, "added", "joined") -> Explain("joined",
                "The customer is in $g.",
                "Nothing to do.", false, false)
            has(t, "queued", "checking") -> Explain("running",
                "The check is queued or running.",
                "Wait a moment; the line updates when it finishes.", false, true)
            has(t, "skipped") -> Explain("skipped",
                "The check was skipped: $what",
                "See the reason above; tap 🔁 Retry check to try again.", false, false)
            else -> Explain("other", what, "Tap 🔁 Retry check to try again.", false, false)
        }
    }

    fun groupProblem(what: String): Boolean = group(what, "").problem

    // ---- auto-reply errors ----
    // fix: which settings screen helps: "notification", "accessibility", "a11y_or_notif" or ""
    data class AutoExplain(val kind: String, val reason: String, val todo: String, val fix: String)

    fun auto(detail: String): AutoExplain {
        val t = detail.lowercase()
        return when {
            has(t, "notification gone") && has(t, "reply from whatsapp") -> AutoExplain("notif_gone",
                "WhatsApp's notification for this chat had disappeared (it was cleared or read) when SINNO tried to reply through its Reply button. SINNO did not send a reply.",
                "Open the chat in WhatsApp and reply, or tap ↩ Reply now to let SINNO write the reply in the open chat.", "notification")
            has(t, "notification gone") -> AutoExplain("notif_gone_wait",
                "WhatsApp's notification for this chat had disappeared, so SINNO could not reply through it. The chat stays on Waiting and is answered when the customer writes again.",
                "Open the chat in WhatsApp to reply now, or wait for the next message.", "notification")
            has(t, "ai failed", "ai error", "api key", "quota") -> AutoExplain("ai",
                "The AI did not return a reply: $detail",
                "Check the AI key and connection in AI setup, then tap 🔁 Retry.", "")
            has(t, "send failed") -> AutoExplain("send_failed",
                "SINNO wrote the reply but sending it failed: $detail",
                "Open the chat and check whether the reply went out; tap ↩ Reply now to try again.", "")
            has(t, "accessibility") -> AutoExplain("accessibility",
                "SINNO accessibility is off, so SINNO cannot type in WhatsApp.",
                "Turn on SINNO accessibility, then tap 🔁 Retry.", "accessibility")
            else -> AutoExplain("other", "The auto-reply did not finish: $detail",
                "Open the chat to check it, then tap ↩ Reply now or 🔁 Retry.", "")
        }
    }

    // ---- stale results ----
    fun isStale(recordedAt: Long, recordedVersion: String, currentVersion: String, now: Long): Boolean {
        // blank = recorded before A054 started saving the version, so by an older version
        if (currentVersion.isNotBlank() && recordedVersion != currentVersion) return true
        return recordedAt > 0 && now - recordedAt > STALE_MS
    }

    // "(old, from A050)", "(old, from an earlier version)" or "(old)"
    fun staleTag(recordedVersion: String, currentVersion: String): String = when {
        recordedVersion.isNotBlank() && recordedVersion != currentVersion -> "(old, from $recordedVersion)"
        recordedVersion.isBlank() -> "(old, from an earlier version)"
        else -> "(old)"
    }

    // The last few group-check entries of the Activity log (newest first)
    fun isGroupLogLine(text: String): Boolean {
        val t = text.lowercase()
        return t.contains("group check") || t.contains("group add") || t.contains("invite")
    }
}
