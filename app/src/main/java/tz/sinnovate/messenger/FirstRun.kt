/*
 * File: FirstRun.kt
 * Purpose: Tell a fresh install, a restored install and an upgrade apart on the first launch (A031).
 * What it does: Runs first in App.onCreate, before anything writes settings. A marker file in
 *               noBackupFilesDir (never backed up) says "this install has run before". If it is
 *               missing: settings that contain backup_marker mean Android Auto Backup restored
 *               them -> show "Restored from backup" once; empty settings mean a first run ->
 *               offer "Restore from a backup file?"; anything else is an upgrade from an older
 *               version -> nothing to show. backup_marker itself is written on every launch, so
 *               it travels inside the Auto Backup.
 */
package tz.sinnovate.messenger

import android.content.Context
import java.io.File

object FirstRun {

    enum class State { NORMAL, RESTORED, FRESH }

    const val MARKER = "sinnogram_installed.marker"
    const val PENDING = "sinnogram_first_run_pending"
    const val RESTORED_TITLE = "Restored from backup"
    const val CARD_TITLE = "Restore from a backup file?"

    @Volatile var detected: State = State.NORMAL
        private set

    // Pure decision (mirrored in tools/test_backup_restore.py)
    fun decide(markerExists: Boolean, hasBackupMarker: Boolean, settingsEmpty: Boolean, chatsEmpty: Boolean): State = when {
        markerExists -> State.NORMAL
        hasBackupMarker -> State.RESTORED
        settingsEmpty && chatsEmpty -> State.FRESH
        else -> State.NORMAL
    }

    fun detect(ctx: Context) {
        val app = ctx.applicationContext
        try {
            val dir = app.noBackupFilesDir
            val marker = File(dir, MARKER)
            val main = app.getSharedPreferences(Prefs.MAIN_FILE, Context.MODE_PRIVATE)
            val chats = app.getSharedPreferences("sinno_messenger_chats", Context.MODE_PRIVATE)
            val state = decide(
                marker.exists(),
                main.contains("backup_marker"),
                main.all.isEmpty(),
                chats.all.isEmpty() && !File(app.filesDir, "chats.json").exists()
            )
            detected = state
            if (!marker.exists()) {
                marker.writeText(System.currentTimeMillis().toString())
                if (state != State.NORMAL) File(dir, PENDING).writeText(state.name)
            }
            main.edit().putLong("backup_marker", System.currentTimeMillis()).apply()
        } catch (_: Exception) { }
    }

    // What the first screen still has to show (RESTORED / FRESH), or NORMAL.
    fun pending(ctx: Context): State {
        val f = File(ctx.applicationContext.noBackupFilesDir, PENDING)
        if (!f.exists()) return State.NORMAL
        return try { State.valueOf(f.readText().trim()) } catch (_: Exception) { State.NORMAL }
    }

    fun done(ctx: Context) {
        File(ctx.applicationContext.noBackupFilesDir, PENDING).delete()
    }
}
