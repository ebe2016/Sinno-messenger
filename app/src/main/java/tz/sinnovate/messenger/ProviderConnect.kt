/*
 * File: ProviderConnect.kt
 * Purpose: One-tap "Connect API" for the AI providers (A024).
 * What it does: Opens the provider's own API-key page in the browser, then when the user comes
 *               back reads the clipboard; a string that matches that provider's key pattern is
 *               tested with a cheap "list models" call and, only if the provider accepts it,
 *               saved. The clipboard is cleared afterwards when it still holds that key.
 *               OpenAI, Anthropic and Google do not offer OAuth/PKCE key issuance, so all three
 *               use this copy-and-return flow (OpenRouter has OAuth but is not an AiClient provider).
 *               The key is never logged and never put in a message or toast.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object ProviderConnect {

    const val PENDING_MAX_MS = 15 * 60_000L

    @Volatile var pending: String? = null
    @Volatile var pendingAt = 0L

    // provider -> "checking" or "error: <message>" (no secrets); success is stored on Prefs
    val status = ConcurrentHashMap<String, String>()

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    // Where each provider hands out keys (checked 2026-12-06; Anthropic's page redirects to its console)
    fun keyUrl(p: String): String = when (p) {
        "openai" -> "https://platform.openai.com/api-keys"
        "claude" -> "https://console.anthropic.com/settings/keys"
        else -> "https://aistudio.google.com/app/apikey"
    }

    // Shapes of real keys. Anthropic keys also start with "sk-", so OpenAI's pattern excludes "sk-ant-".
    fun pattern(p: String): Regex = when (p) {
        "openai" -> Regex("sk-(?!ant-)[A-Za-z0-9_\\-]{20,}")
        "claude" -> Regex("sk-ant-[A-Za-z0-9_\\-]{20,}")
        else -> Regex("AIza[0-9A-Za-z_\\-]{30,}")
    }

    // The key inside some copied text, or null. Long text is never treated as a key.
    fun extractKey(p: String, text: String?): String? {
        val t = text?.trim() ?: return null
        if (t.isEmpty() || t.length > 400) return null
        return pattern(p).find(t)?.value
    }

    // "sk-…wxyz": enough to recognise a key, never the key
    fun mask(key: String): String =
        if (key.length <= 8) "••••" else key.take(3) + "…" + key.takeLast(4)

    // Open the provider's key page and remember that we are waiting for the user to come back
    fun begin(ctx: Context, p: String): Boolean {
        pending = p
        pendingAt = System.currentTimeMillis()
        status.remove(p)
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(keyUrl(p)))
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            true
        } catch (_: Exception) {
            pending = null
            false
        }
    }

    // Cheap, free "list models" request. Returns null when the key works, else a short message.
    fun test(p: String, key: String): String? {
        val label = AiClient.label(p)
        return try {
            val (url, headers) = when (p) {
                "openai" -> "https://api.openai.com/v1/models" to mapOf("Authorization" to "Bearer $key")
                "claude" -> "https://api.anthropic.com/v1/models?limit=1" to
                    mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")
                else -> "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1" to
                    mapOf("x-goog-api-key" to key)
            }
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 12_000
            c.readTimeout = 15_000
            c.requestMethod = "GET"
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            c.disconnect()
            when (code) {
                200 -> null
                400, 401, 403 -> "$label did not accept this key (HTTP $code). Check you copied the whole key."
                429 -> "$label says the key is rate-limited or out of quota (HTTP 429)."
                in 500..599 -> "$label is not available right now (HTTP $code). Try again in a minute."
                else -> "$label answered HTTP $code."
            }
        } catch (e: Exception) {
            "Could not reach $label (check the internet connection)."
        }
    }

    // Test then save. Runs off the main thread; onDone runs on the main thread: (connected, message)
    fun connect(ctx: Context, p: String, key: String, onDone: (Boolean, String) -> Unit) {
        val app = ctx.applicationContext
        status[p] = "checking"
        io.execute {
            val err = test(p, key.trim())
            val prefs = Prefs(app)
            if (err == null) {
                prefs.setApiKey(p, key.trim())
                prefs.setKeyVerified(p, true)
                status.remove(p)
            } else {
                status[p] = "error: $err"
            }
            main.post { onDone(err == null, err ?: "${AiClient.label(p)} connected ✓") }
        }
    }

    fun disconnect(ctx: Context, p: String) {
        val prefs = Prefs(ctx)
        prefs.setApiKey(p, "")
        prefs.setKeyVerified(p, false)
        status.remove(p)
    }

    // Come-back check: only while a "Connect API" is waiting. Needs the window to have focus (Android 10+).
    fun checkClipboard(act: Activity, onDone: (Boolean, String) -> Unit) {
        val p = pending ?: return
        if (System.currentTimeMillis() - pendingAt > PENDING_MAX_MS) { pending = null; return }
        val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val text = try {
            val clip = cm.primaryClip
            if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(act)?.toString() else null
        } catch (_: Exception) { null }
        val key = extractKey(p, text) ?: return
        pending = null
        connect(act, p, key) { ok, msg ->
            if (ok) clearClipboardIf(act, key)
            onDone(ok, msg)
        }
    }

    private fun clearClipboardIf(ctx: Context, key: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val now = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
            if (now?.contains(key) != true) return
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
            else cm.setPrimaryClip(ClipData.newPlainText("", ""))
        } catch (_: Exception) { }
    }
}
