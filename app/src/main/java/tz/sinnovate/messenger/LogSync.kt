/*
 * File: LogSync.kt
 * Purpose: Back up the activity log to Supabase and bring it back after a reinstall (A045).
 * What it does: Uploads unsynced LogDb rows in batches of 200 to the table sinno_logs over the
 *               Supabase REST API, as the signed-in SINNOGRAM user (RLS: each user sees only their
 *               own rows, so the identity survives reinstalls and new phones). Retries with back-off
 *               when offline. On a phone whose log was never restored it downloads the last 30 days
 *               (at most 2000 rows). Without sign-in nothing is uploaded and the log stays on the
 *               phone; the status says so. If the table does not exist yet the status says
 *               "Log backup: table missing – run setup SQL" (supabase/sinno_logs.sql). The anon key
 *               and tokens are never logged.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors

object LogSync {
    const val TABLE = "sinno_logs"
    const val SQL_FILE = "supabase/sinno_logs.sql"
    const val BATCH = 200
    const val RESTORE_DAYS = 30
    const val RESTORE_MAX = 2000
    const val MSG_TABLE_MISSING = "Log backup: table missing – run setup SQL"
    const val MSG_SIGN_IN = "Log backup: sign in (Profile) to back up – the log is kept on this phone meanwhile"
    const val MSG_OFF = "Log backup is off – the log is kept on this phone only"

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var scheduled = false
    @Volatile private var failures = 0

    // ---- pure helpers (mirrored in tools/test_log_backup.py) ----
    fun backoffMs(failures: Int): Long = (30_000L shl failures.coerceIn(0, 6)).coerceAtMost(30 * 60_000L)

    fun statusFor(httpCode: Int, body: String): String = when {
        httpCode == 404 && (body.contains("PGRST205") || body.contains("Could not find the table")) -> MSG_TABLE_MISSING
        httpCode == 401 || httpCode == 403 -> "Log backup: sign in again (Profile)"
        httpCode == 0 -> "Log backup: offline – will retry"
        else -> "Log backup: failed (HTTP $httpCode) – will retry"
    }

    fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    fun parseIso(s: String): Long = try {
        val t = s.replace(Regex("(\\.\\d{3})\\d*"), "$1").replace(Regex("\\+00:00$"), "Z")
        val f = if (t.contains('.')) "yyyy-MM-dd'T'HH:mm:ss.SSSX" else "yyyy-MM-dd'T'HH:mm:ssX"
        SimpleDateFormat(f, Locale.US).parse(t)?.time ?: System.currentTimeMillis()
    } catch (_: Exception) { System.currentTimeMillis() }

    // A stable id for this phone install (informational column only, never the identity)
    fun deviceId(prefs: Prefs): String = prefs.logDeviceId.ifBlank { UUID.randomUUID().toString().also { prefs.logDeviceId = it } }

    // ---- triggers ----

    // Called after a new log row: upload within ~20 s (one pending timer at a time)
    fun kick(ctx: Context, delayMs: Long = 20_000L) {
        val app = ctx.applicationContext
        if (scheduled) return
        scheduled = true
        main.postDelayed({ scheduled = false; syncNow(app) }, delayMs)
    }

    fun syncNow(ctx: Context, onDone: ((String) -> Unit)? = null) {
        val app = ctx.applicationContext
        io.execute {
            val line = try { runSync(app) } catch (e: Exception) { "Log backup: failed – ${AutoReplyLog.scrub(e.message)}" }
            Prefs(app).logSyncStatus = line
            onDone?.let { cb -> main.post { cb(line) } }
        }
    }

    private fun runSync(app: Context): String {
        val prefs = Prefs(app)
        val db = LogDb.get(app)
        if (!prefs.logBackupOn) return MSG_OFF
        val base = SupabaseAuth.BASE
        if (base.isBlank() || BuildConfig.SUPABASE_ANON_KEY.isBlank()) return "Log backup: not set up in this build"
        val session = AuthStore.session(app) ?: return MSG_SIGN_IN
        val token = try { AuthStore.freshAccess(app) } catch (_: Exception) { null } ?: return "Log backup: sign in again (Profile)"
        var restored = 0
        if (!prefs.logRestored) {
            val r = restore(app, base, token, prefs)
            if (r < 0) return lastStatus
            restored = r
        }
        var sent = 0
        while (true) {
            val rows = db.unsynced(BATCH)
            if (rows.isEmpty()) break
            val arr = JSONArray()
            val account = prefs.logAccount.trim()
            val device = deviceId(prefs)
            rows.forEach { r ->
                arr.put(JSONObject().put("owner_id", session.userId).put("client_id", r.clientId)
                    .put("created_at", iso(r.time)).put("kind", r.kind).put("chat", r.chat)
                    .put("message", r.message).put("account", if (account.isBlank()) JSONObject.NULL else account)
                    .put("device_id", device)
                    .put("details", r.details?.let { d -> try { JSONObject(d) } catch (_: Exception) { JSONObject().put("text", d) } } ?: JSONObject.NULL))
            }
            val (code, body) = http("POST", "$base/rest/v1/$TABLE?on_conflict=owner_id,client_id", token, arr.toString(),
                "resolution=ignore-duplicates,return=minimal")
            if (code !in 200..299) { scheduleRetry(app); return statusFor(code, body) }
            db.markSynced(rows.map { it.localId })
            sent += rows.size
            if (rows.size < BATCH) break
        }
        failures = 0
        db.trim()
        val now = SleepSchedule.dateTime(System.currentTimeMillis(), prefs)
        return "Log backup: up to date · $now" + (if (sent > 0) " · $sent sent" else "") + (if (restored > 0) " · $restored restored" else "")
    }

    @Volatile private var lastStatus = ""

    // Returns rows restored, or -1 on failure (lastStatus set)
    private fun restore(app: Context, base: String, token: String, prefs: Prefs): Int {
        val since = iso(System.currentTimeMillis() - RESTORE_DAYS * 86_400_000L)
        val url = "$base/rest/v1/$TABLE?select=client_id,created_at,kind,chat,message,details" +
            "&created_at=gte.${URLEncoder.encode(since, "UTF-8")}&order=created_at.desc&limit=$RESTORE_MAX"
        val (code, body) = http("GET", url, token, null, null)
        if (code !in 200..299) { lastStatus = statusFor(code, body); scheduleRetry(app); return -1 }
        val arr = try { JSONArray(body) } catch (_: Exception) { JSONArray() }
        val db = LogDb.get(app)
        var n = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (db.addRestored(o.optString("client_id"), parseIso(o.optString("created_at")), o.optString("kind"),
                    o.optString("chat"), o.optString("message"), o.opt("details")?.takeIf { it != JSONObject.NULL }?.toString())) n++
        }
        prefs.logRestored = true
        return n
    }

    private fun scheduleRetry(app: Context) {
        failures++
        main.postDelayed({ syncNow(app) }, backoffMs(failures))
    }

    // Plain HTTPS call; returns (status, body). Status 0 = no connection. Nothing secret is logged.
    private fun http(method: String, url: String, token: String, body: String?, prefer: String?): Pair<Int, String> {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                c.setRequestProperty("Authorization", "Bearer $token")
                c.setRequestProperty("Accept", "application/json")
                if (prefer != null) c.setRequestProperty("Prefer", prefer)
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                Pair(code, text)
            } finally { c.disconnect() }
        } catch (_: Exception) { Pair(0, "") }
    }
}
