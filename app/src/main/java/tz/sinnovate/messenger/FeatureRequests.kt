/*
 * File: FeatureRequests.kt
 * Purpose: "Suggest a feature" (A074): keeps your feature requests on the phone and sends them to the
 *          "11 Feature requests" tab of the SINNOGRAM roadmap Google Sheet.
 * What it does: - The request record (id, time, text, how it was written: typed / voice / handwriting, an optional
 *                 screenshot file, and whether it reached the sheet) kept in files/feature_requests.json, with the
 *                 screenshots in files/feature_shots/ (newest 50 requests are kept).
 *               - send(): posts one request as JSON to the Apps Script receiver (tools/feature_requests_receiver.gs),
 *                 with the screenshot as a JPEG (longest side 1600 px). The receiver adds the row and saves the
 *                 screenshot in Drive; the same id is never added twice, so Retry is safe.
 *               - The pure rules (shake detection, screenshot-file test, "how written" label) are mirrored by
 *                 tools/test_feature_requests_a074.py.
 * Created: 2026-12-11 (A074)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object FeatureRequests {
    // The receiver (Google Apps Script web app owned by iomarijani@gmail.com) and its code.
    // The code only lets SINNOGRAM add rows; the receiver also limits it to 40 requests an hour.
    const val RECEIVER_URL = "RECEIVER_URL_PLACEHOLDER"
    private const val RECEIVER_CODE = "RECEIVER_CODE_PLACEHOLDER"
    const val SHEET_URL = "https://docs.google.com/spreadsheets/d/17C0Pydk5yg15_fzlCAOSSTklVCdB70lWd7cUpPykXj0/edit"
    const val KEEP = 50

    const val M_TYPED = "typed"
    const val M_VOICE = "voice"
    const val M_HAND = "handwriting"

    const val S_SAVED = "saved"     // on the phone only
    const val S_SENT = "sent"       // a row is in the sheet
    const val S_FAILED = "failed"   // tried, did not reach the sheet (Retry)

    data class Req(
        val id: String,
        val at: Long,
        val text: String,
        val methods: Set<String>,
        val shot: String = "",       // file name in files/feature_shots ("" = none)
        val state: String = S_SAVED,
        val error: String = ""
    )

    // ---------------- pure rules ----------------

    // "typed + voice" … in a fixed order
    fun methodLabel(m: Set<String>): String =
        listOf(M_TYPED, M_VOICE, M_HAND).filter { it in m }.joinToString(" + ").ifBlank { M_TYPED }

    // A phone screenshot: its folder or file name says so (Pictures/Screenshots, DCIM/Screenshots, Screenshot_…)
    fun isScreenshotPath(relativePath: String?, name: String?): Boolean {
        val p = (relativePath ?: "").lowercase()
        val n = (name ?: "").lowercase()
        return "screenshot" in p || n.startsWith("screenshot") || "screen_shot" in n || "screencap" in n
    }

    // Shake sensitivity: how hard each jolt must be, in g (1 g = gravity)
    fun shakeThreshold(level: Int): Float = when (level) {
        0 -> 2.6f     // firm
        2 -> 1.7f     // light
        else -> 2.1f  // normal
    }

    fun shakeLabel(level: Int): String = when (level) {
        0 -> "Firm shake"
        2 -> "Light shake"
        else -> "Normal shake"
    }

    /**
     * A shake = at least 3 jolts within 1.2 s, then a 5 s pause before the next one counts.
     * peaks: times (ms) of the jolts so far, newest last. Returns the jolts to keep and whether it is a shake.
     */
    fun shakeStep(peaks: List<Long>, now: Long, lastShake: Long): Pair<List<Long>, Boolean> {
        val kept = (peaks + now).filter { now - it <= 1_200L }.takeLast(6)
        val isShake = kept.size >= 3 && now - lastShake >= 5_000L
        return Pair(if (isShake) emptyList() else kept, isShake)
    }

    // A jolt: the phone's acceleration, without gravity, is above the threshold; jolts closer than 120 ms are one
    fun isJolt(gForce: Float, threshold: Float, now: Long, lastPeak: Long): Boolean =
        gForce >= threshold && now - lastPeak >= 120L

    fun newId(now: Long = System.currentTimeMillis()): String =
        "FR" + SimpleDateFormat("yyMMddHHmmss", Locale.US).format(Date(now)) + UUID.randomUUID().toString().take(4)

    fun clean(text: String): String = text.trim().take(5_000)

    // ---------------- storage ----------------

    private fun file(ctx: Context) = File(ctx.filesDir, "feature_requests.json")
    fun shotsDir(ctx: Context) = File(ctx.filesDir, "feature_shots").apply { mkdirs() }
    fun shotFile(ctx: Context, r: Req): File? = r.shot.takeIf { it.isNotBlank() }?.let { File(shotsDir(ctx), it) }?.takeIf { it.exists() }

    @Synchronized
    fun all(ctx: Context): List<Req> = try {
        val f = file(ctx)
        if (!f.exists()) emptyList() else {
            val a = JSONArray(f.readText())
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val m = o.optJSONArray("methods")
                Req(o.optString("id"), o.optLong("at"), o.optString("text"),
                    if (m == null) setOf(M_TYPED) else (0 until m.length()).map { m.optString(it) }.toSet(),
                    o.optString("shot"), o.optString("state", S_SAVED), o.optString("error"))
            }.filter { it.id.isNotBlank() }
        }
    } catch (_: Exception) { emptyList() }

    @Synchronized
    private fun writeAll(ctx: Context, list: List<Req>) {
        val keep = list.sortedByDescending { it.at }.take(KEEP)
        val gone = list.filter { it !in keep }
        gone.forEach { r -> shotFile(ctx, r)?.delete() }
        val a = JSONArray()
        keep.forEach { r ->
            a.put(JSONObject().put("id", r.id).put("at", r.at).put("text", r.text)
                .put("methods", JSONArray(r.methods.toList())).put("shot", r.shot)
                .put("state", r.state).put("error", r.error))
        }
        val f = file(ctx)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(f)) { f.writeText(a.toString()); tmp.delete() }
    }

    @Synchronized
    fun save(ctx: Context, r: Req) {
        val list = all(ctx).filterNot { it.id == r.id } + r
        writeAll(ctx, list)
    }

    @Synchronized
    fun delete(ctx: Context, id: String) {
        val list = all(ctx)
        list.firstOrNull { it.id == id }?.let { shotFile(ctx, it)?.delete() }
        writeAll(ctx, list.filterNot { it.id == id })
    }

    // Keep a picture as the request's screenshot: JPEG, longest side 1600 px. Returns the file name or null.
    fun keepShot(ctx: Context, id: String, bytes: ByteArray): String? = try {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("not a picture")
        val scale = minOf(1f, 1600f / maxOf(bmp.width, bmp.height))
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1),
            (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 82, bos)
        val name = "$id.jpg"
        File(shotsDir(ctx), name).writeBytes(bos.toByteArray())
        name
    } catch (_: Exception) { null }

    // ---------------- sending ----------------

    fun receiverReady(): Boolean = RECEIVER_URL.startsWith("https://") && !RECEIVER_CODE.contains("PLACEHOLDER")

    // Call from a background thread. Returns null when the row is in the sheet, or a plain reason.
    fun send(ctx: Context, r: Req): String? {
        if (!receiverReady()) return "The Google Sheet link is not set up in this version"
        return try {
            val body = JSONObject()
                .put("token", RECEIVER_CODE)
                .put("id", r.id)
                .put("text", r.text)
                .put("method", methodLabel(r.methods))
                .put("version", AppVersion.installedLabel(ctx))
                .put("phone", (Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE).take(60))
            shotFile(ctx, r)?.let { f ->
                body.put("image", android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP))
                body.put("mime", "image/jpeg")
            }
            val c = URL(RECEIVER_URL).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 45_000
            c.doOutput = true
            c.instanceFollowRedirects = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            c.disconnect()
            val o = try { JSONObject(text) } catch (_: Exception) { null }
            when {
                o?.optBoolean("ok") == true -> null
                o != null -> "The sheet refused it: " + o.optString("error", "unknown reason")
                else -> "No answer from the Google Sheet (HTTP $code)"
            }
        } catch (e: Exception) {
            "Could not reach the Google Sheet: " + (e.message ?: e.javaClass.simpleName).take(120)
        }
    }

    // Send and store the result; returns the updated record
    fun sendAndStore(ctx: Context, r: Req): Req {
        val err = send(ctx, r)
        val done = if (err == null) r.copy(state = S_SENT, error = "") else r.copy(state = S_FAILED, error = err)
        save(ctx, done)
        return done
    }

    fun shareText(r: Req): String =
        "SINNOGRAM feature request (${r.id})\n" +
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(r.at)) + " · " + methodLabel(r.methods) + "\n\n" + r.text
}
