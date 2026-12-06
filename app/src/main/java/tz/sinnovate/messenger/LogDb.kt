/*
 * File: LogDb.kt
 * Purpose: The activity log in a local SQLite database, queued for the Supabase backup (A045).
 * What it does: Every log line (incoming/outgoing messages, skips, errors, auto-reply attempts,
 *               group-check and scan results, auto-greetings, Waiting / answered changes) is
 *               written here first with a random client id and synced = 0. LogSync uploads the
 *               unsynced rows in batches and marks them synced. Rows restored from Supabase after a
 *               reinstall come back with synced = 1. The schema only ever grows (onUpgrade adds,
 *               never drops), so updates keep the log. The log view reads from here.
 */
package tz.sinnovate.messenger

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.util.UUID

class LogDb private constructor(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, NAME, null, VERSION) {

    data class Row(val localId: Long, val clientId: String, val time: Long, val kind: String,
                   val chat: String, val message: String, val details: String?)

    companion object {
        const val NAME = "sinno_log.db"
        const val VERSION = 1
        const val KEEP_ROWS = 20_000
        @Volatile private var inst: LogDb? = null
        fun get(ctx: Context): LogDb = inst ?: synchronized(this) { inst ?: LogDb(ctx).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS log (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            client_id TEXT NOT NULL UNIQUE,
            time INTEGER NOT NULL,
            kind TEXT NOT NULL,
            chat TEXT,
            message TEXT,
            details TEXT,
            synced INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS log_time ON log(time)")
        db.execSQL("CREATE INDEX IF NOT EXISTS log_synced ON log(synced)")
    }

    // Never destructive: future versions only add columns / tables here
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { onCreate(db) }

    fun add(kind: String, chat: String, message: String, details: JSONObject? = null, time: Long = System.currentTimeMillis()) {
        try {
            writableDatabase.insertWithOnConflict("log", null, ContentValues().apply {
                put("client_id", UUID.randomUUID().toString())
                put("time", time); put("kind", kind.take(24)); put("chat", chat.take(120))
                put("message", AutoReplyLog.scrub(message).ifBlank { message.take(500) }.take(2000))
                put("details", details?.toString()); put("synced", 0)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        } catch (_: Exception) { }
    }

    // Rows that came back from Supabase (already backed up)
    fun addRestored(clientId: String, time: Long, kind: String, chat: String, message: String, details: String?): Boolean =
        try {
            writableDatabase.insertWithOnConflict("log", null, ContentValues().apply {
                put("client_id", clientId); put("time", time); put("kind", kind); put("chat", chat)
                put("message", message); put("details", details); put("synced", 1)
            }, SQLiteDatabase.CONFLICT_IGNORE) != -1L
        } catch (_: Exception) { false }

    fun unsynced(limit: Int): List<Row> = query("synced = 0", "time ASC", limit)

    fun markSynced(ids: List<Long>) {
        if (ids.isEmpty()) return
        try { writableDatabase.execSQL("UPDATE log SET synced = 1 WHERE id IN (${ids.joinToString(",")})") } catch (_: Exception) { }
    }

    fun pendingCount(): Int = try {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM log WHERE synced = 0", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    } catch (_: Exception) { 0 }

    fun count(): Int = try {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM log", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    } catch (_: Exception) { 0 }

    // Newest first, newer than `after` (the time "Clear" was tapped)
    fun recent(limit: Int, after: Long): List<Row> = query("time > $after", "time DESC", limit)

    // Old synced rows beyond KEEP_ROWS are trimmed (unsynced rows are never dropped)
    fun trim() {
        try {
            writableDatabase.execSQL("DELETE FROM log WHERE synced = 1 AND id NOT IN (SELECT id FROM log ORDER BY time DESC LIMIT $KEEP_ROWS)")
        } catch (_: Exception) { }
    }

    private fun query(where: String, order: String, limit: Int): List<Row> = try {
        readableDatabase.query("log", arrayOf("id", "client_id", "time", "kind", "chat", "message", "details"),
            where, null, null, null, order, limit.toString()).use { c ->
            val out = ArrayList<Row>()
            while (c.moveToNext()) out.add(Row(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3),
                c.getString(4) ?: "", c.getString(5) ?: "", c.getString(6)))
            out
        }
    } catch (_: Exception) { emptyList() }
}
