/*
 * File: WaOpen.kt
 * Purpose: Opens a customer's chat in WhatsApp from SINNO MESSENGER.
 * What it does: Works out a phone number from a chat name when the name is a number
 *               (e.g. "+255 712 345 678" or "0712 345 678" -> 255712345678), opens that chat in
 *               WhatsApp or WhatsApp Business with an optional reply already typed, and, when no
 *               number is known (saved contacts), copies the reply and just opens WhatsApp.
 *               ver004: also usable from the floating icon; numbers in lists are tappable.
 * Created: 2026-12-05 (ver003, ver004 changes 2026-12-05)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

object WaOpen {

    // [P001] "+255 712 345 678" -> "255712345678"; "0712345678" -> "255712345678"; names -> null
    fun numberFromName(name: String): String? {
        val t = name.trim().replace("‪", "").replace("‬", "")
        if (!Regex("^[+\\d][\\d\\s()\\-]{6,}$").matches(t)) return null
        var d = t.filter { it.isDigit() }
        if (d.length == 10 && d.startsWith("0")) d = "255" + d.substring(1)
        return if (d.length in 9..15) d else null
    }

    // [P003] Open a chat from just its name (log lines): number when the name is one
    fun openByName(ctx: Context, name: String) = open(ctx, numberFromName(name), null, null)

    private fun installed(ctx: Context, pkg: String): Boolean =
        try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }

    // WhatsApp Business first if the chat came from it (or for imports when it is installed)
    private fun pickPkg(ctx: Context, pkg: String?): String? = when {
        pkg != null && pkg.isNotEmpty() && installed(ctx, pkg) -> pkg
        installed(ctx, WaListenerService.WAB) -> WaListenerService.WAB
        installed(ctx, WaListenerService.WA) -> WaListenerService.WA
        else -> null
    }

    // [P002] Open the chat; with a number the text is pre-typed, otherwise it is copied first.
    // Works from a screen or from the floating icon (ver004).
    fun open(act: Context, number: String?, pkg: String?, text: String?) {
        val target = pickPkg(act, pkg)
        if (number != null) {
            val url = "https://api.whatsapp.com/send?phone=$number" +
                (if (!text.isNullOrBlank()) "&text=" + Uri.encode(text) else "")
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            if (act !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (target != null) i.setPackage(target)
            try {
                act.startActivity(i); return
            } catch (e: Exception) {
                i.setPackage(null)
                try { act.startActivity(i); return } catch (_: Exception) { }
            }
        }
        // No number (saved contact): copy the reply, then open WhatsApp's chat list
        if (!text.isNullOrBlank()) {
            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("reply", text))
            Toast.makeText(act, "Reply copied – open the chat and paste it", Toast.LENGTH_LONG).show()
        }
        val launch = target?.let { act.packageManager.getLaunchIntentForPackage(it) }
        if (launch != null) act.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else Toast.makeText(act, "WhatsApp is not installed", Toast.LENGTH_LONG).show()
    }
}
