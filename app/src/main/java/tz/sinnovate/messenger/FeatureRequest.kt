/*
 * File: FeatureRequest.kt
 * Purpose: Sends "Suggest a feature" requests (A074) to the SINNOGRAM feature-requests receiver (a Google Apps Script
 *          web app that writes each request into the "11 Feature requests" tab of "SINNOGRAM – Full History & Roadmap").
 * What it does: - The receiver link and its secret code come from the build (BuildConfig.FEATURE_URL / FEATURE_TOKEN,
 *                 filled by GitHub Actions from the repo secrets SINNOGRAM_FEATURE_URL / SINNOGRAM_FEATURE_TOKEN); they
 *                 are never typed in the app or written in the source. Empty = "not set up in this build".
 *               - Keeps the unsent draft (text, screenshot, request id) in its own small preferences file, so a closed
 *                 screen or a failed send loses nothing. The request id stays the same until a send succeeds, so a retry
 *                 never makes a second row (the receiver ignores an id it already has).
 *               - send(): POST JSON {token, id, text, method, version, phone, image, mime}; method = who wrote it (the
 *                 profile name, sheet column "Written by"), phone = the signed-in phone number (only when "include my
 *                 name and phone" is on). test(): GET → {ok:true}. Apps Script answers a POST with a 302 to
 *                 script.googleusercontent.com, which is followed by hand with a GET.
 *               - Keeps the last 20 sent requests (time, first words, row number) on this phone for the screen's list.
 * Created: 2026-12-12 (A074)
 */
package tz.sinnovate.messenger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

object FeatureRequest {

    const val MAX_TEXT = 5000            // the receiver cuts anything longer
    const val MAX_IMAGE_BYTES = 6 * 1024 * 1024
    const val SCREENSHOT_SIDE = 1600     // long side of the screenshot sent (px)
    private const val FILE = "feature_request"
    private const val KEEP_SENT = 20

    // [P001] Is the receiver set up in this build?
    fun url(): String = BuildConfig.FEATURE_URL.trim()
    private fun token(): String = BuildConfig.FEATURE_TOKEN.trim()
    fun configured(): Boolean = url().startsWith("https://") && token().isNotEmpty()

    // [P002] The draft (own preferences file – not part of the settings backup)
    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun draftText(ctx: Context): String = sp(ctx).getString("text", "") ?: ""
    fun setDraftText(ctx: Context, v: String) = sp(ctx).edit().putString("text", v).apply()
    fun draftImage(ctx: Context): String = sp(ctx).getString("image", "") ?: ""
    fun setDraftImage(ctx: Context, b64: String) = sp(ctx).edit().putString("image", b64).apply()
    fun includeContact(ctx: Context): Boolean = sp(ctx).getBoolean("include_contact", true)
    fun setIncludeContact(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("include_contact", v).apply()
    fun draftId(ctx: Context): String {
        val id = sp(ctx).getString("id", "") ?: ""
        if (id.isNotEmpty()) return id
        val n = "A" + UUID.randomUUID().toString().replace("-", "").take(20)
        sp(ctx).edit().putString("id", n).apply()
        return n
    }
    private fun clearDraft(ctx: Context) = sp(ctx).edit().remove("text").remove("image").remove("id").apply()

    // [P003] Who wrote it and their phone (sheet columns "Written by" and "Phone")
    fun writtenBy(ctx: Context): String {
        val p = Prefs(ctx)
        val s = try { AuthStore.session(ctx) } catch (_: Exception) { null }
        return p.profName.trim().ifBlank { s?.email?.trim() ?: "" }.take(30)
    }
    fun phone(ctx: Context): String {
        val s = try { AuthStore.session(ctx) } catch (_: Exception) { null }
        return (s?.phone ?: "").trim().take(60)
    }

    // [P004] The JSON body
    fun body(ctx: Context, text: String, imageB64: String): JSONObject {
        val withContact = includeContact(ctx)
        return JSONObject()
            .put("token", token())
            .put("id", draftId(ctx))
            .put("text", text.take(MAX_TEXT))
            .put("method", if (withContact) writtenBy(ctx).ifBlank { "Not given" } else "Not given")
            .put("version", AppVersion.installedLabel(ctx))
            .put("phone", if (withContact) phone(ctx) else "")
            .apply { if (imageB64.isNotEmpty()) { put("image", imageB64); put("mime", "image/jpeg") } }
    }

    data class Result(val ok: Boolean, val message: String, val row: Int = 0)

    // [P005] Plain-language meaning of the receiver's answer
    fun explain(answer: String): Result {
        val j = try { JSONObject(answer) } catch (_: Exception) {
            return Result(false, if (answer.contains("<html", true)) "The receiver answered with a web page, not with data. " +
                "Its access must be \"Anyone\" (Deploy → Manage deployments)." else "The receiver gave an answer SINNOGRAM does not understand.")
        }
        if (j.optBoolean("ok")) {
            return if (j.optBoolean("duplicate")) Result(true, "Already received – this request was sent before.", 0)
            else Result(true, "Sent. Thank you!", j.optInt("row", 0))
        }
        return Result(false, when (val e = j.optString("error")) {
            "denied" -> "The receiver refused the secret code. The app was built with a different code than the receiver has."
            "too many requests this hour" -> "Too many requests this hour. Try again later."
            "busy, try again" -> "The receiver is busy. Try again in a moment."
            "bad request" -> "The receiver could not read the request."
            "" -> "The receiver said no without a reason."
            else -> "The receiver said: $e"
        })
    }

    // [P006] One HTTP call; a POST that answers 301/302/303/307/308 is followed once with a GET (Apps Script)
    private fun call(target: String, json: String?): String {
        var u = target
        var post = json != null
        repeat(4) {
            val c = (URL(u).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20000
                readTimeout = 60000
                requestMethod = if (post) "POST" else "GET"
                if (post) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            try {
                if (post) c.outputStream.use { it.write(json!!.toByteArray(Charsets.UTF_8)) }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw IllegalStateException("redirect without a link")
                    u = URL(URL(u), loc).toString()
                    post = false
                    return@repeat
                }
                val stream = if (code in 200..299) c.inputStream else c.errorStream
                val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                return text
            } finally { c.disconnect() }
        }
        throw IllegalStateException("too many redirects")
    }

    private fun netError(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "No internet connection."
        is java.net.SocketTimeoutException -> "The receiver did not answer in time. Try again."
        else -> "Could not reach the receiver (${e.message ?: e.javaClass.simpleName})."
    }

    // [P007] Send the draft (call on a background thread). On success the draft is cleared and kept in "sent".
    fun send(ctx: Context): Result {
        if (!configured()) return Result(false, "Suggest a feature is not set up in this build of SINNOGRAM.")
        val text = draftText(ctx).trim()
        if (text.isEmpty()) return Result(false, "Write your idea first.")
        val img = draftImage(ctx)
        if (img.length * 3L / 4 > MAX_IMAGE_BYTES) return Result(false, "The screenshot is too big. Remove it or pick a smaller one.")
        val r = try { explain(call(url(), body(ctx, text, img).toString())) } catch (e: Exception) { Result(false, netError(e)) }
        if (r.ok) {
            addSent(ctx, text, r.row)
            clearDraft(ctx)
        }
        return r
    }

    // [P008] Test connection (background thread)
    fun test(): Result {
        if (!configured()) return Result(false, "Suggest a feature is not set up in this build of SINNOGRAM.")
        return try {
            val j = JSONObject(call(url(), null))
            if (j.optBoolean("ok")) Result(true, "Connected to the feature-requests receiver.")
            else Result(false, "The receiver answered, but not with ok.")
        } catch (e: org.json.JSONException) {
            Result(false, "The receiver answered with a web page, not with data. Its access must be \"Anyone\".")
        } catch (e: Exception) { Result(false, netError(e)) }
    }

    // [P009] The last requests sent from this phone (newest first)
    data class Sent(val at: Long, val text: String, val row: Int)
    fun sent(ctx: Context): List<Sent> = try {
        val a = JSONArray(sp(ctx).getString("sent", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Sent(it.optLong("at"), it.optString("text"), it.optInt("row")) }
    } catch (_: Exception) { emptyList() }
    private fun addSent(ctx: Context, text: String, row: Int) {
        val list = listOf(Sent(System.currentTimeMillis(), text.take(120), row)) + sent(ctx)
        val a = JSONArray()
        list.take(KEEP_SENT).forEach { a.put(JSONObject().put("at", it.at).put("text", it.text).put("row", it.row)) }
        sp(ctx).edit().putString("sent", a.toString()).apply()
    }
}
