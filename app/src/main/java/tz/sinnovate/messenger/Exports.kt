/*
 * File: Exports.kt
 * Purpose: Saves files the user asked for (Waiting/answered list as CSV, settings backup) to the
 *          phone's Downloads folder, and builds their contents.
 * What it does: On Android 10+ writes to Download/SINNO through MediaStore (no permission needed);
 *               on older Android writes to this app's own folder. Nothing is uploaded.
 *               The settings backup never contains AI keys, the PIN or the lock state.
 * Created: 2026-12-06 (A018)
 */
package tz.sinnovate.messenger

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Exports {

    private fun stamp(): String = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())

    private fun when_(ms: Long): String =
        if (ms <= 0L) "" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    // Quotes a cell; cells that start like a formula get a leading ' so spreadsheets don't run them
    private fun cell(s: String): String {
        var v = s.replace("\r", " ").replace("\n", " ").trim()
        if (v.isNotEmpty() && v[0] in "=+-@") v = "'$v"
        return "\"" + v.replace("\"", "\"\"") + "\""
    }

    // List, Name, Number, Status, Waiting since, Last customer message, Reason or AI reply, Joined group
    fun waitingCsv(ctx: Context): String {
        val store = ChatStore(ctx)
        val prefs = Prefs(ctx)
        val sb = StringBuilder()
        sb.append("List,Name,Number,Status,Since,Last customer message,Reason / AI reply,In SINNOVATE group\r\n")
        store.officerList().forEach { o ->
            val st = if (store.isUnanswered(o.key)) "Unanswered" else "Answered"
            sb.append(listOf("Officer", o.name, o.number ?: "", st, when_(o.time), o.question, o.aiReply,
                if (store.isJoined(prefs.groupCheckName, o.number, o.name)) "Yes" else "No")
                .joinToString(",") { cell(it) }).append("\r\n")
        }
        store.waiting().forEach { ch ->
            val st = if (store.isUnanswered(ch.key)) "Unanswered" else "Answered"
            val last = ch.pending.lastOrNull()?.text ?: ""
            val since = ch.pending.minOfOrNull { it.time } ?: ch.lastInAt
            sb.append(listOf("Waiting", ch.name, ch.number ?: "", st, when_(since), last, ch.reason,
                if (store.isJoined(prefs.groupCheckName, ch.number, ch.name)) "Yes" else "No")
                .joinToString(",") { cell(it) }).append("\r\n")
        }
        return sb.toString()
    }

    fun backupJson(prefs: Prefs): String {
        val j = JSONObject()
        j.put("app", "SINNOGRAM")
        j.put("kind", "settings-backup")
        j.put("version", AppVersion.label(AppVersion.installedCode(prefs.context)))
        j.put("saved", when_(System.currentTimeMillis()))
        j.put("settings", prefs.exportAll())
        return j.toString(2)
    }

    // Returns where the file went, in words the user can follow
    fun saveToDownloads(ctx: Context, name: String, mime: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/SINNO")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                ?: throw java.io.IOException("Could not create the file in Downloads")
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw java.io.IOException("Could not write the file")
            return "Downloads/SINNO/$name"
        }
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        File(dir, name).writeBytes(bytes)
        return File(dir, name).absolutePath
    }

    fun exportCsv(ctx: Context): String =
        saveToDownloads(ctx, "SINNO_waiting_${stamp()}.csv", "text/csv", waitingCsv(ctx).toByteArray(Charsets.UTF_8))

    fun exportBackup(ctx: Context): String =
        saveToDownloads(ctx, "SINNO_settings_${stamp()}.json", "application/json",
            backupJson(Prefs(ctx)).toByteArray(Charsets.UTF_8))

    // Applies a backup file's text; returns how many settings were restored
    fun restoreBackup(ctx: Context, text: String): Int {
        val j = JSONObject(text)
        val app = j.optString("app")
        if ((app != "SINNOGRAM" && app != "SINNO MESSENGER") || j.optString("kind") != "settings-backup")
            throw java.io.IOException("This is not a SINNOGRAM settings backup")
        return Prefs(ctx).importAll(j.getJSONObject("settings"))
    }
}
