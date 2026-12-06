/*
 * File: AiAlerts.kt
 * Purpose: Remembers AI failures for the 🔔 bell (A034).
 * What it does: AiClient reports every call: a failure is sorted into "API key rejected / missing"
 *               (HTTP 401 / 403, or 400 saying the key is invalid), "quota or rate limit" (429),
 *               "AI service error" (5xx), "could not reach" (timeouts, no internet) or "request
 *               failed"; it is kept per AI provider with the first / last time and how many times.
 *               A later successful call to that provider clears it. On top of that, list() adds key
 *               problems found without calling the AI: no key for the main AI, a saved key that
 *               looks wrong (SetupScan.keyProblem) and a key the provider rejected in Check setup's
 *               background test (SetupScan.keyRejected), for the main AI and every fallback AI that
 *               has a key. Never stores key values or the provider's reply text (it can echo part
 *               of the key): only the provider, the kind, the HTTP code and the times.
 *               "Simulate rejected key" (AI setup) adds a test entry so you can see the bell fire.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import org.json.JSONObject
import java.util.WeakHashMap

object AiAlerts {

    enum class Kind { KEY, QUOTA, SERVER, NETWORK, OTHER }

    data class Alert(
        val provider: String,
        val kind: Kind,
        val code: Int,
        val title: String,
        val first: Long,
        val last: Long,
        val count: Int,
        val test: Boolean = false,
        val stored: Boolean = true
    )

    private const val SP = "sinno_ai_alerts"
    private var app: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val listeners = WeakHashMap<View, () -> Unit>()

    fun init(ctx: Context) { app = ctx.applicationContext }

    // ---- pure (mirrored in tools/test_ai_alerts.py) ----

    fun classify(message: String?): Pair<Kind, Int> {
        val m = message ?: ""
        if (m.startsWith("No API key")) return Kind.KEY to 0
        val code = Regex("HTTP (\\d{3})").find(m)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val low = m.lowercase()
        return when {
            code == 401 || code == 403 -> Kind.KEY to code
            code == 400 && (low.contains("api key") || low.contains("api_key") || low.contains("invalid_api_key") ||
                low.contains("authentication") || low.contains("not accept")) -> Kind.KEY to code
            code == 429 -> Kind.QUOTA to code
            code in 500..599 -> Kind.SERVER to code
            code == 0 && (low == "network" || low.contains("timeout") || low.contains("timed out") ||
                low.contains("unable to resolve") || low.contains("failed to connect") ||
                low.contains("could not reach")) -> Kind.NETWORK to 0
            else -> Kind.OTHER to code
        }
    }

    fun title(kind: Kind, code: Int): String = when (kind) {
        Kind.KEY -> if (code == 0) "No API key saved" else "API key rejected (HTTP $code)"
        Kind.QUOTA -> "Quota used up or rate limited (HTTP 429)"
        Kind.SERVER -> "AI service error (HTTP $code)"
        Kind.NETWORK -> "Could not reach the AI service (timeout or no internet)"
        Kind.OTHER -> if (code == 0) "AI request failed (unexpected answer)" else "AI request failed (HTTP $code)"
    }

    private fun fp(key: String?) = (key ?: "").trim().hashCode()

    // ---- recording (called by AiClient on its worker thread) ----

    fun failed(provider: String, key: String?, e: Throwable) {
        val net = e is java.net.SocketTimeoutException || e is java.net.UnknownHostException ||
            e is java.net.ConnectException || e is java.net.SocketException || e is javax.net.ssl.SSLException ||
            e is java.io.InterruptedIOException
        failedMessage(provider, key, if (net) "network" else e.message)
    }

    fun failedMessage(provider: String, key: String?, message: String?) {
        val ctx = app ?: return
        val (kind, code) = classify(message)
        save(ctx, provider, kind, code, fp(key), test = false)
    }

    fun ok(provider: String) {
        val ctx = app ?: return
        val sp = sp(ctx)
        if (!sp.contains(provider)) return
        sp.edit().remove(provider).apply()
        changed()
    }

    // Debug / test path: a fake "key rejected" for the main AI
    fun simulate(ctx: Context) {
        val p = Prefs(ctx).provider
        save(ctx.applicationContext, p, Kind.KEY, 401, fp(Prefs(ctx).apiKey(p)), test = true)
    }

    fun dismiss(ctx: Context, provider: String) {
        sp(ctx).edit().remove(provider).apply()
        changed()
    }

    @Synchronized
    private fun save(ctx: Context, provider: String, kind: Kind, code: Int, keyFp: Int, test: Boolean) {
        val sp = sp(ctx)
        val now = System.currentTimeMillis()
        val old = sp.getString(provider, null)?.let { try { JSONObject(it) } catch (_: Exception) { null } }
        val sameKind = old?.optString("kind") == kind.name
        val o = JSONObject()
            .put("kind", kind.name).put("code", code)
            .put("first", if (sameKind) old!!.optLong("first", now) else now)
            .put("last", now)
            .put("count", if (sameKind) old!!.optInt("count", 0) + 1 else 1)
            .put("fp", keyFp)
            .put("test", test)
        sp.edit().putString(provider, o.toString()).apply()
        changed()
    }

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    // ---- what the bell shows ----

    fun list(ctx: Context): List<Alert> {
        val prefs = Prefs(ctx)
        val sp = sp(ctx)
        val out = ArrayList<Alert>()
        for (p in AiClient.PROVIDERS) {
            val key = prefs.apiKey(p)
            val stored = sp.getString(p, null)?.let { try { JSONObject(it) } catch (_: Exception) { null } }
            if (stored != null) {
                val kind = try { Kind.valueOf(stored.optString("kind")) } catch (_: Exception) { Kind.OTHER }
                val code = stored.optInt("code", 0)
                // A key alert is about the key that failed: a new key replaces it
                val stale = kind == Kind.KEY && !stored.optBoolean("test") && stored.optInt("fp") != fp(key)
                if (!stale) {
                    out.add(Alert(p, kind, code, title(kind, code), stored.optLong("first"), stored.optLong("last"),
                        stored.optInt("count", 1), stored.optBoolean("test")))
                    continue
                }
            }
            val used = p == prefs.provider || (prefs.fallback && key.isNotBlank())
            if (!used) continue
            val problem = SetupScan.keyProblem(key)
            val t = when {
                key.isBlank() -> "No API key saved"
                problem != null -> "Saved API key looks wrong ($problem)"
                SetupScan.keyRejected(ctx, p, key) -> "API key rejected by the provider (found by Check setup)"
                else -> null
            } ?: continue
            out.add(Alert(p, Kind.KEY, 0, t, 0L, 0L, 0, stored = false))
        }
        return out
    }

    fun count(ctx: Context): Int = try { list(ctx).size } catch (_: Exception) { 0 }

    // ---- live bells ----

    // Registered while the view is on screen only (so old screens are not kept in memory)
    fun watch(v: View, paint: () -> Unit) {
        synchronized(listeners) { listeners[v] = paint }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) {
                synchronized(listeners) { listeners[x] = paint }
                try { paint() } catch (_: Exception) { }
            }
            override fun onViewDetachedFromWindow(x: View) {
                synchronized(listeners) { listeners.remove(x) }
            }
        })
        paint()
    }

    fun changed() {
        val fns = synchronized(listeners) { listeners.values.toList() }
        main.post { fns.forEach { try { it() } catch (_: Exception) { } } }
    }
}
