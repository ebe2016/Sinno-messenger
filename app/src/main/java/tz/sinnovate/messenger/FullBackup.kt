/*
 * File: FullBackup.kt
 * Purpose: One "SINNOGRAM full backup" file with everything needed after a reinstall (A031).
 * What it does: Builds a JSON file with a header (app SINNOGRAM, kind full-backup, format 1,
 *               version, saved time, counts) and: settings (no secrets), chat histories
 *               (sinno_messenger_chats), stats (sinno_stats) and the data files in the app folder
 *               (chats.json = Waiting/answered, log.jsonl, auto_reply_log.json, reply_queue.json,
 *               officer.json, group files, group_add_after_reply.json, profile.jpg …).
 *               Never contains AI keys, the PIN / lock state or the sign-in session.
 *               Reads a file back with validation, gives a preview of counts, and applies it as
 *               Merge (keep what is here, add what is missing) or Replace (use the file's data).
 *               Old settings-only backups still restore through Exports.restoreBackup.
 *               Optional automatic export (Off / Daily / Weekly, default Weekly) to
 *               Download/SINNO, keeping the last 3.
 */
package tz.sinnovate.messenger

import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

object FullBackup {

    const val APP = "SINNOGRAM"
    const val KIND = "full-backup"
    const val KIND_SETTINGS = "settings-backup"
    const val FORMAT = 1
    const val TITLE = "SINNOGRAM full backup"
    const val MANUAL_PREFIX = "SINNOGRAM_full_backup_"
    const val AUTO_PREFIX = "SINNOGRAM_auto_backup_"
    const val KEEP_AUTO = 3
    const val MAX_FILE_BYTES = 8_000_000L
    const val MAX_BACKUP_BYTES = 60_000_000L
    const val DAY_MS = 86_400_000L

    // Extra SharedPreferences files that go in the backup (the main settings file is "settings").
    val PREF_FILES = listOf("sinno_messenger_chats", "sinno_stats")
    // Never put these in a backup (secrets / per-install data)
    val SECRET_PREF_FILES = listOf(Prefs.SECURE_FILE, AuthStore.FILE, "sinno_auth_plain")
    // Folders in the app's files dir that are left out (imported chat photos are large)
    // A070: customer_private (in-chat registrations with NIDA / passport numbers) never goes into a backup file
    val SKIP_DIRS = setOf("imports", "customer_private")

    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var autoRunning = false

    private fun stamp(ms: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date(ms))

    // ---------- SharedPreferences <-> JSON (keeps the value type) ----------

    fun prefsToJson(sp: SharedPreferences, skip: (String) -> Boolean): JSONObject {
        val out = JSONObject()
        for ((k, v) in sp.all) {
            if (v == null || skip(k)) continue
            val o = JSONObject()
            when (v) {
                is Boolean -> o.put("t", "b").put("v", v)
                is Int -> o.put("t", "i").put("v", v)
                is Long -> o.put("t", "l").put("v", v)
                is Float -> o.put("t", "f").put("v", v.toDouble())
                is String -> o.put("t", "s").put("v", v)
                is Set<*> -> o.put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            out.put(k, o)
        }
        return out
    }

    // replace = clear the file's (non-skipped) keys first; merge = only add keys that are missing here.
    fun applyPrefs(sp: SharedPreferences, j: JSONObject?, replace: Boolean, skip: (String) -> Boolean): Int {
        if (j == null) return 0
        val e = sp.edit()
        if (replace) sp.all.keys.filter { !skip(it) }.forEach { e.remove(it) }
        var n = 0
        val keys = j.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (skip(k)) continue
            if (!replace && sp.contains(k)) continue
            val o = j.optJSONObject(k) ?: continue
            when (o.optString("t")) {
                "b" -> e.putBoolean(k, o.optBoolean("v"))
                "i" -> e.putInt(k, o.optInt("v"))
                "l" -> e.putLong(k, o.optLong("v"))
                "f" -> e.putFloat(k, o.optDouble("v").toFloat())
                "s" -> e.putString(k, o.optString("v"))
                "ss" -> {
                    val a = o.optJSONArray("v") ?: JSONArray()
                    e.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toSet())
                }
                else -> continue
            }
            n++
        }
        e.commit()
        return n
    }

    // ---------- build ----------

    fun build(ctx: Context): JSONObject {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val j = JSONObject()
        j.put("app", APP)
        j.put("kind", KIND)
        j.put("format", FORMAT)
        j.put("title", TITLE)
        j.put("version", AppVersion.installedLabel(app))
        j.put("versionCode", AppVersion.installedCode(app))
        j.put("savedMs", System.currentTimeMillis())
        j.put("saved", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
        val main = app.getSharedPreferences(Prefs.MAIN_FILE, Context.MODE_PRIVATE)
        j.put("settings", prefsToJson(main) { prefs.backupSkipKey(it) })
        val pf = JSONObject()
        for (name in PREF_FILES) {
            pf.put(name, prefsToJson(app.getSharedPreferences(name, Context.MODE_PRIVATE)) { false })
        }
        j.put("prefs", pf)
        val files = JSONObject()
        collectFiles(app.filesDir, "", files)
        j.put("files", files)
        j.put("counts", countsJson(j))
        return j
    }

    private fun collectFiles(dir: File, base: String, out: JSONObject) {
        val list = dir.listFiles() ?: return
        for (f in list.sortedBy { it.name }) {
            val rel = if (base.isEmpty()) f.name else "$base/${f.name}"
            if (f.isDirectory) {
                if (base.isEmpty() && f.name in SKIP_DIRS) continue
                collectFiles(f, rel, out)
                continue
            }
            if (f.length() > MAX_FILE_BYTES) continue
            val bytes = try { f.readBytes() } catch (_: Exception) { continue }
            val o = JSONObject()
            if (isText(f.name)) o.put("enc", "text").put("data", String(bytes, Charsets.UTF_8))
            else o.put("enc", "b64").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
            out.put(rel, o)
        }
    }

    fun isText(name: String): Boolean {
        val n = name.lowercase(Locale.US)
        return n.endsWith(".json") || n.endsWith(".jsonl") || n.endsWith(".txt") || n.endsWith(".csv")
    }

    // A path from a backup file may only point inside the app's files folder.
    fun safePath(rel: String): Boolean =
        rel.isNotBlank() && !rel.startsWith("/") && !rel.contains("..") && !rel.contains('\\') &&
            rel.substringBefore('/') !in SKIP_DIRS

    // ---------- counts / preview ----------

    private fun countText(text: String): Int {
        val t = text.trim()
        if (t.isEmpty()) return 0
        return try {
            when {
                t.startsWith("[") -> JSONArray(t).length()
                t.startsWith("{") && !t.contains("}\n{") -> JSONObject(t).length()
                else -> t.lines().count { it.isNotBlank() }
            }
        } catch (_: Exception) { t.lines().count { it.isNotBlank() } }
    }

    private fun fileText(files: JSONObject?, name: String): String? {
        val o = files?.optJSONObject(name) ?: return null
        return if (o.optString("enc") == "text") o.optString("data") else null
    }

    fun countsJson(j: JSONObject): JSONObject {
        val files = j.optJSONObject("files")
        val pf = j.optJSONObject("prefs")
        return JSONObject()
            .put("settings", j.optJSONObject("settings")?.length() ?: 0)
            .put("chatHistories", pf?.optJSONObject("sinno_messenger_chats")?.length() ?: 0)
            .put("waiting", fileText(files, "chats.json")?.let { countText(it) } ?: 0)
            .put("logLines", fileText(files, "log.jsonl")?.let { countText(it) } ?: 0)
            .put("autoReplyLog", fileText(files, "auto_reply_log.json")?.let { countText(it) } ?: 0)
            .put("queue", fileText(files, "reply_queue.json")?.let { countText(it) } ?: 0)
            .put("stats", pf?.optJSONObject("sinno_stats")?.length() ?: 0)
            .put("files", files?.length() ?: 0)
    }

    fun preview(j: JSONObject): String {
        if (j.optString("kind") == KIND_SETTINGS) {
            return "Settings-only backup (${j.optString("version")}, saved ${j.optString("saved")}):\n" +
                "• Settings: ${j.optJSONObject("settings")?.length() ?: 0}"
        }
        val c = countsJson(j)
        return "$TITLE from ${j.optString("version")}, saved ${j.optString("saved")}:\n" +
            "• Settings: ${c.optInt("settings")}\n" +
            "• Chat histories: ${c.optInt("chatHistories")}\n" +
            "• Waiting / answered chats: ${c.optInt("waiting")}\n" +
            "• Log lines: ${c.optInt("logLines")}\n" +
            "• Auto-reply log: ${c.optInt("autoReplyLog")}\n" +
            "• Reply queue: ${c.optInt("queue")}\n" +
            "• Stats entries: ${c.optInt("stats")}\n" +
            "• Files: ${c.optInt("files")}\n" +
            "AI keys, the PIN and your sign-in are not in backups."
    }

    // ---------- parse / validate ----------

    fun parse(text: String): JSONObject {
        val j = try { JSONObject(text) } catch (_: Exception) {
            throw IOException("This file is not a SINNOGRAM backup (not readable JSON)")
        }
        val app = j.optString("app")
        if (app != APP && app != "SINNO MESSENGER") throw IOException("This file is not a SINNOGRAM backup")
        when (j.optString("kind")) {
            KIND -> {
                if (j.optInt("format", 0) < 1) throw IOException("Backup format is missing")
                if (j.optInt("format") > FORMAT) throw IOException("This backup is from a newer SINNOGRAM. Update the app first.")
                if (j.optJSONObject("settings") == null) throw IOException("The backup has no settings section")
                if (j.has("prefs") && j.optJSONObject("prefs") == null) throw IOException("The backup is damaged (prefs)")
                if (j.has("files") && j.optJSONObject("files") == null) throw IOException("The backup is damaged (files)")
                val pf = j.optJSONObject("prefs")
                if (pf != null) SECRET_PREF_FILES.forEach { pf.remove(it) } // never import secrets
            }
            KIND_SETTINGS -> {
                if (j.optJSONObject("settings") == null) throw IOException("The backup has no settings section")
            }
            else -> throw IOException("Unknown backup kind")
        }
        return j
    }

    // ---------- apply ----------

    // Returns a short summary. Old settings-only files keep their old behaviour.
    fun apply(ctx: Context, j: JSONObject, replace: Boolean): String {
        val app = ctx.applicationContext
        if (j.optString("kind") == KIND_SETTINGS) {
            val n = Exports.restoreBackup(app, j.toString())
            return "Restored $n settings."
        }
        val prefs = Prefs(app)
        val main = app.getSharedPreferences(Prefs.MAIN_FILE, Context.MODE_PRIVATE)
        val nSet = applyPrefs(main, j.optJSONObject("settings"), replace) { prefs.backupSkipKey(it) }
        val pf = j.optJSONObject("prefs") ?: JSONObject()
        for (name in PREF_FILES) {
            applyPrefs(app.getSharedPreferences(name, Context.MODE_PRIVATE), pf.optJSONObject(name), replace) { false }
        }
        val files = j.optJSONObject("files") ?: JSONObject()
        val root = app.filesDir
        if (replace) deleteBackedUpFiles(root, root)
        var nFiles = 0
        val keys = files.keys()
        while (keys.hasNext()) {
            val rel = keys.next()
            if (!safePath(rel)) continue
            val o = files.optJSONObject(rel) ?: continue
            val f = File(root, rel)
            if (!f.canonicalPath.startsWith(root.canonicalPath + File.separator)) continue
            f.parentFile?.mkdirs()
            val incomingText = if (o.optString("enc") == "text") o.optString("data") else null
            try {
                if (incomingText != null) {
                    val local = if (!replace && f.exists()) f.readText() else null
                    f.writeText(if (local == null) incomingText else mergeText(local, incomingText))
                } else {
                    if (!replace && f.exists()) continue
                    f.writeBytes(Base64.decode(o.optString("data"), Base64.NO_WRAP))
                }
                nFiles++
            } catch (_: Exception) { }
        }
        return (if (replace) "Replaced with the backup: " else "Merged: ") + "$nSet settings, $nFiles files."
    }

    private fun deleteBackedUpFiles(root: File, dir: File) {
        val list = dir.listFiles() ?: return
        for (f in list) {
            if (dir == root && f.isDirectory && f.name in SKIP_DIRS) continue
            if (f.isDirectory) deleteBackedUpFiles(root, f) else if (f.length() <= MAX_FILE_BYTES) f.delete()
        }
    }

    // Merge = keep everything here and add what the backup has that is missing.
    fun mergeText(local: String, incoming: String): String {
        val l = local.trim()
        val i = incoming.trim()
        if (l.isEmpty()) return incoming
        if (i.isEmpty()) return local
        try {
            if (l.startsWith("[") && i.startsWith("[")) {
                val a = JSONArray(l)
                val seen = HashSet<String>()
                for (x in 0 until a.length()) seen.add(a.get(x).toString())
                val b = JSONArray(i)
                for (x in 0 until b.length()) { val v = b.get(x); if (seen.add(v.toString())) a.put(v) }
                return a.toString()
            }
            if (l.startsWith("{") && i.startsWith("{") && !l.contains("}\n{") && !i.contains("}\n{")) {
                val a = JSONObject(l)
                val b = JSONObject(i)
                val ks = b.keys()
                while (ks.hasNext()) { val k = ks.next(); if (!a.has(k)) a.put(k, b.get(k)) }
                return a.toString()
            }
        } catch (_: Exception) { }
        // JSON lines (log.jsonl) and plain text: union of lines, local order first
        val lines = LinkedHashSet<String>()
        l.lines().filter { it.isNotBlank() }.forEach { lines.add(it) }
        i.lines().filter { it.isNotBlank() }.forEach { lines.add(it) }
        return lines.joinToString("\n") + "\n"
    }

    // ---------- save / share ----------

    fun bytes(ctx: Context): ByteArray = build(ctx).toString().toByteArray(Charsets.UTF_8)

    fun saveToDownloads(ctx: Context, auto: Boolean = false): String {
        val name = (if (auto) AUTO_PREFIX else MANUAL_PREFIX) + stamp() + ".json"
        return Exports.saveToDownloads(ctx, name, "application/json", bytes(ctx))
    }

    // A copy in the app cache for the Share button (FileProvider, authority <package>.files)
    fun shareFile(ctx: Context): File {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, MANUAL_PREFIX + stamp() + ".json")
        f.writeBytes(bytes(ctx))
        return f
    }

    // ---------- automatic export ----------

    fun intervalMs(mode: String): Long = when (mode) {
        "daily" -> DAY_MS
        "weekly" -> 7 * DAY_MS
        else -> 0L
    }

    // The clock starts at the first launch (lastMs = 0 -> not yet), so a fresh install does not
    // write an empty backup next to the file the user may want to restore.
    fun autoDue(mode: String, lastMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        val iv = intervalMs(mode)
        return iv > 0L && lastMs > 0L && nowMs - lastMs >= iv
    }

    fun autoIfDue(ctx: Context) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        if (prefs.autoBackupLast <= 0L) { prefs.autoBackupLast = System.currentTimeMillis(); return }
        if (autoRunning || !autoDue(prefs.autoBackup, prefs.autoBackupLast)) return
        autoRunning = true
        io.execute {
            try {
                saveToDownloads(app, auto = true)
                prefs.autoBackupLast = System.currentTimeMillis()
                prune(app, KEEP_AUTO)
            } catch (_: Exception) {
                // storage full or not available: try again next launch
            } finally {
                autoRunning = false
            }
        }
    }

    // Keep only the newest `keep` automatic backups this app wrote to Download/SINNO.
    fun prune(ctx: Context, keep: Int = KEEP_AUTO) {
        if (Build.VERSION.SDK_INT >= 29) {
            val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val ids = ArrayList<Long>()
            try {
                ctx.contentResolver.query(uri,
                    arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
                    MediaStore.Downloads.DISPLAY_NAME + " LIKE ?", arrayOf("$AUTO_PREFIX%"),
                    MediaStore.Downloads.DISPLAY_NAME + " DESC")?.use { c ->
                    while (c.moveToNext()) ids.add(c.getLong(0))
                }
            } catch (_: Exception) { return }
            ids.drop(keep).forEach { id ->
                try { ctx.contentResolver.delete(ContentUris.withAppendedId(uri, id), null, null) } catch (_: Exception) { }
            }
        } else {
            val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
            dir.listFiles { f -> f.name.startsWith(AUTO_PREFIX) }
                ?.sortedByDescending { it.name }?.drop(keep)?.forEach { it.delete() }
        }
    }
}
