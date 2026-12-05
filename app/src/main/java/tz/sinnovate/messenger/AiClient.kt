/*
 * File: AiClient.kt
 * Purpose: Talks to the AI provider the user chose (OpenAI ChatGPT, Anthropic Claude or Google Gemini).
 * What it does: Turns a chat history into each provider's request format, calls its HTTPS API,
 *               returns the reply text, and falls back to the other providers (with keys)
 *               when the chosen one fails. Must be called off the main thread.
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object AiClient {

    // One chat line: role is "user" (the other person) or "assistant" (our earlier replies)
    data class Msg(val role: String, val text: String)

    val PROVIDERS = listOf("openai", "claude", "gemini")

    fun label(p: String): String = when (p) {
        "openai" -> "OpenAI (ChatGPT)"
        "claude" -> "Claude (Anthropic)"
        else -> "Google Gemini"
    }

    // Ask the chosen provider first, then the others that have an API key
    fun askWithFallback(prefs: Prefs, system: String, msgs: List<Msg>): Pair<String, String> {
        val order = mutableListOf(prefs.provider)
        if (prefs.fallback) {
            PROVIDERS.filter { it != prefs.provider && prefs.apiKey(it).isNotBlank() }.forEach { order.add(it) }
        }
        var last: Exception? = null
        for (p in order) {
            try {
                val t = ask(prefs, p, system, msgs)
                if (t.isNotBlank()) return Pair(p, t)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("No reply from any AI")
    }

    // Ask one provider
    fun ask(prefs: Prefs, provider: String, system: String, msgs: List<Msg>): String =
        askDirect(provider, prefs.apiKey(provider), prefs.model(provider), system, msgs)

    // Ask one provider with a given key and model (also used by the Test buttons)
    fun askDirect(provider: String, key: String, model: String, system: String, msgs: List<Msg>): String {
        if (key.isBlank()) throw IOException("No API key for ${label(provider)}")
        val raw = when (provider) {
            "openai" -> openai(key, model, system, msgs)
            "claude" -> claude(key, model, system, msgs)
            else -> gemini(key, model, system, msgs)
        }
        return clean(raw)
    }

    // Remove markdown marks so replies look typed by a person
    private fun clean(t: String): String =
        t.replace("**", "").replace("__", "").replace("#", "").trim().trim('"').trim()

    // Merge back-to-back lines of the same role and make the list start with "user"
    // (Claude and Gemini require alternating turns)
    private fun merged(msgs: List<Msg>): List<Msg> {
        val out = mutableListOf<Msg>()
        for (m in msgs) {
            if (out.isNotEmpty() && out.last().role == m.role) {
                out[out.size - 1] = Msg(m.role, out.last().text + "\n" + m.text)
            } else {
                out.add(m)
            }
        }
        while (out.isNotEmpty() && out.first().role != "user") out.removeAt(0)
        return out
    }

    // OpenAI Chat Completions API
    private fun openai(key: String, model: String, system: String, msgs: List<Msg>): String {
        val arr = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        merged(msgs).forEach { arr.put(JSONObject().put("role", it.role).put("content", it.text)) }
        val body = JSONObject().put("model", model).put("messages", arr)
        val r = post(
            "https://api.openai.com/v1/chat/completions",
            mapOf("Authorization" to "Bearer $key"), body
        )
        return r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
    }

    // Anthropic Messages API
    private fun claude(key: String, model: String, system: String, msgs: List<Msg>): String {
        val arr = JSONArray()
        merged(msgs).forEach { arr.put(JSONObject().put("role", it.role).put("content", it.text)) }
        val body = JSONObject().put("model", model).put("max_tokens", 400)
            .put("system", system).put("messages", arr)
        val r = post(
            "https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body
        )
        val content = r.getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val c = content.getJSONObject(i)
            if (c.optString("type") == "text") sb.append(c.optString("text"))
        }
        return sb.toString()
    }

    // Google Gemini generateContent API
    private fun gemini(key: String, model: String, system: String, msgs: List<Msg>): String {
        val contents = JSONArray()
        merged(msgs).forEach {
            val role = if (it.role == "assistant") "model" else "user"
            contents.put(
                JSONObject().put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", it.text)))
            )
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
        val r = post(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key), body
        )
        val parts = r.getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString()
    }

    // Plain HTTPS POST with JSON in and JSON out; throws with the server's message on errors
    private fun post(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 20000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val txt = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("HTTP $code: ${txt.take(300)}")
            return JSONObject(txt)
        } finally {
            c.disconnect()
        }
    }
}
