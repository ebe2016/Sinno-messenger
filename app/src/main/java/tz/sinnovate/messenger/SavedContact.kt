/*
 * File: SavedContact.kt
 * Purpose: A055 – tell whether a customer's number is saved in the phone's contacts, so invitations can go
 *          only to numbers that are NOT saved (setting "Invite only numbers not saved as contacts", on by default).
 * What it does: Pure rule `fromTitle` (the WhatsApp chat/notification title is a +number for an unsaved number
 *               and a name for a saved contact) plus `check`, which uses ContactsContract PhoneLookup when
 *               READ_CONTACTS is granted (the real answer; it also sorts out business names), and the title rule
 *               otherwise. When the result is unclear the answer is UNKNOWN and the invite is skipped.
 *               The pure parts are mirrored in tools/test_invite_a055.py.
 * Created: 2026-12-08 (A055)
 */
package tz.sinnovate.messenger

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract

object SavedContact {
    enum class S { SAVED, UNSAVED, UNKNOWN }

    const val OUTCOME = "saved contact"
    const val LINE = "saved contact – no invite"
    const val UNSURE = "couldn't confirm whether it is a saved contact"
    const val LABEL = "Invite only numbers not saved as contacts"
    const val REQ = 9

    // a title that is only a phone number (+255 712 345 678, 0712-345-678, (255) 712 345 678)
    fun looksLikeNumber(t: String): Boolean {
        val s = t.trim()
        if (s.isEmpty()) return false
        if (!s.all { it.isDigit() || it in "+ -().\u00A0\u202A\u202C" }) return false
        return s.count { it.isDigit() } >= 7
    }

    fun fromTitle(title: String?): S {
        val t = title?.trim().orEmpty()
        if (t.isEmpty()) return S.UNKNOWN
        return if (looksLikeNumber(t)) S.UNSAVED else S.SAVED
    }

    // permission answer wins when there is one; otherwise the title decides
    fun decide(lookup: Boolean?, title: String?): S = when (lookup) {
        true -> S.SAVED
        false -> S.UNSAVED
        null -> fromTitle(title)
    }

    // whether the rule lets an invite go out to this customer
    fun allowsInvite(rule: Boolean, s: S): Boolean = !rule || s == S.UNSAVED

    fun granted(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    // true = saved, false = not saved, null = could not ask
    private fun lookup(ctx: Context, number: String?): Boolean? {
        if (number.isNullOrBlank() || !granted(ctx)) return null
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.count > 0 }
        } catch (_: Exception) { null }
    }

    fun check(ctx: Context, title: String?, number: String?): S {
        val n = number ?: title?.takeIf { looksLikeNumber(it) }
        return decide(lookup(ctx, n), title)
    }

    // explain why, then ask Android for READ_CONTACTS
    fun explainAndRequest(act: Activity) {
        if (granted(act)) return
        AlertDialog.Builder(act)
            .setTitle("Contacts access")
            .setMessage("SINNO uses your contacts only to check whether a customer's number is saved on this phone, so group invitations are sent only to numbers that are NOT saved. Nothing is read aloud, stored or uploaded.")
            .setPositiveButton("Continue") { _, _ ->
                try { act.requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ) } catch (_: Exception) { }
            }
            .setNegativeButton("Not now", null)
            .show()
    }
}
