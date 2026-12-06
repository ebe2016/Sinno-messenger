/*
 * File: AppVersion.kt
 * Purpose: The version label shown in the app (A017 … A999, then B001 … Z999) and how it maps to
 *          Android's versionCode.
 * What it does: Turns a release tag or version name into a number that only ever grows:
 *               letter index * 999 + the three digits (A017 = 17, A999 = 999, B001 = 1000, Z999 = 25974).
 *               Older releases named ver017 are still understood (ver017 = 17), so A018 is newer than
 *               ver017 for both new and old copies of the app.
 * Created: 2026-12-06 (A018)
 */
package tz.sinnovate.messenger

import android.content.Context

object AppVersion {

    private val letterForm = Regex("^([A-Za-z])(\\d{3})$")
    private val legacyForm = Regex("^ver(\\d+)$", RegexOption.IGNORE_CASE)

    // "A018" -> 18, "B001" -> 1000, "ver017" -> 17; anything else: the first number in the text (0 if none)
    fun code(tag: String): Int {
        val t = tag.trim()
        letterForm.matchEntire(t)?.let { m ->
            val idx = m.groupValues[1].uppercase()[0] - 'A'
            val n = m.groupValues[2].toInt()
            return idx * 999 + n
        }
        legacyForm.matchEntire(t)?.let { return it.groupValues[1].toIntOrNull() ?: 0 }
        return Regex("(\\d+)").find(t)?.value?.toIntOrNull() ?: 0
    }

    // 18 -> "A018", 1000 -> "B001", 25974 -> "Z999"
    fun label(code: Int): String {
        if (code <= 0) return "A000"
        val idx = ((code - 1) / 999).coerceAtMost(25)
        val n = code - idx * 999
        return ('A' + idx).toString() + n.toString().padStart(3, '0')
    }

    @Suppress("DEPRECATION")
    fun installedCode(ctx: Context): Int = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
    } catch (_: Exception) { 0 }

    // What the screens show: A017, A018, …
    fun installedLabel(ctx: Context): String = label(installedCode(ctx))
}
