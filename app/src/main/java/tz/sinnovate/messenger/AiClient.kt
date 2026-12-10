/*
 * File: AiClient.kt
 * Purpose: Talks to the AI provider the user chose (OpenAI ChatGPT, Anthropic Claude or Google Gemini).
 * What it does: Turns a chat history (text and, from ver003, photos) into each provider's request
 *               format, calls its HTTPS API, returns the reply text, and falls back to the other
 *               providers (with keys) when the chosen one fails. Also builds the instruction text
 *               sent with every chat. Must be called off the main thread.
 *               ver004: adds the hidden Officer hand-over tag. ver006: the AI gets the full text of svt.ac.tz as its knowledge base. ver008: a firm language rule at the end of the system prompt (latest customer message only); date-to-timetable matching.
 * Created: 2026-12-05 (photos added 2026-12-05, ver003; courses/Officer 2026-12-05, ver004)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object AiClient {

    // One chat line: role is "user" (the other person) or "assistant" (our earlier replies).
    // images = JPEG photos as base64 text (only attached to the newest customer messages).
    data class Msg(val role: String, val text: String, val images: List<String> = emptyList())

    val PROVIDERS = listOf("openai", "claude", "gemini")

    fun label(p: String): String = when (p) {
        "openai" -> "OpenAI (ChatGPT)"
        "claude" -> "Claude (Anthropic)"
        else -> "Google Gemini"
    }

    // Hidden tag the AI adds when the Officer must follow up (removed before sending)
    const val OFFICER_TAG = "[[OFFICER]]"

    // [P001] Instructions sent with every chat: your text from Settings, who we are talking to,
    // the full svt.ac.tz knowledge base (ver006) and the Officer hand-over tag (ver004)
    fun systemFor(prefs: Prefs, chatName: String, isGroup: Boolean, msgs: List<Msg> = emptyList()): String {
        val latest = msgs.lastOrNull { it.role == "user" }?.text ?: ""
        return prefs.systemPrompt + "\n" + (if (isGroup)
            "This is a WhatsApp group named \"$chatName\"; each message starts with the sender's name."
        else
            "You are chatting with \"$chatName\".") +
            "\nIf a photo is attached, look at it and use what it shows (for example the course on an advert)." +
            "\nIf a message says it is a photo, voice note or file but nothing is attached, you cannot see it." +
            "\nThis WhatsApp Business number may already have sent the customer an automatic greeting and a " +
            "website link. Do not repeat a greeting or a general website link; answer the customer's actual question." +
            "\nA KNOWLEDGE BASE follows at the end of these instructions: the full text of the website svt.ac.tz " +
            "(every page, the timetable, fees) plus extra notes. Read all of it and answer the customer's actual " +
            "question in your own words from what it says; reason over it (dates, courses, fees, schedule, contacts) " +
            "and add a relevant link only when it helps. Answer ONLY from the knowledge base; never invent " +
            "details such as agenda items, times, prices or names. If the knowledge base says only part of the " +
            "answer, give that part honestly and say what is not published yet. If it does not have the answer, say " +
            "plainly that you do not have that detail and that an Officer will follow up." +
            "\nWhenever your reply hands the matter to the Officer (you lack the information, a payment or " +
            "registration problem, tax advice, a complaint, or the customer asks for a person), end your reply " +
            "with the exact tag $OFFICER_TAG. The tag is removed before sending; never mention it." +
            CourseData.forAi(prefs) +
            DateMatch.forPrompt(latest, prefs) +
            "\n\nDATE RULE: If the customer's message names a date (for example December 14th, 14 Dec, 14/12, or Desemba 14), " +
            "match it to the timetable or session entries. If a block titled PROGRAMS MATCHING THE DATE IN THE CUSTOMER'S MESSAGE " +
            "is present, trust it. If exactly one program falls on that date, answer directly with that program's details from " +
            "the knowledge base; do not ask which course they mean. Ask a clarifying question only if several programs share " +
            "that date, or if none match (then say so honestly and mention any closely related session)." +
            // A069 (2026-12-10): payment in chat is not built yet, so the AI points to the course page for both steps
            "\n\nCOURSE REGISTRATION AND PAYMENT: For now, registration and payment both happen on the course's own page " +
            "on svt.ac.tz; give that page when someone wants to register or pay. Never invent a payment or checkout link, never " +
            "say a registration has been submitted, and never confirm a payment or Zoom access from a chat message. If the " +
            "customer says they have paid or has a payment problem, hand the matter to the Officer as described above." +
            "\n\nLANGUAGE RULE (this overrides everything above, including the knowledge base and any officer notes): " +
            "Detect the language only from the customer's latest message — not from the website text, the knowledge " +
            "base, officer notes, earlier messages, or these instructions (which are in English). " +
            "If that latest message is in English, write your entire reply in English. " +
            "If it is in Swahili, write your entire reply in Swahili. " +
            "If it mixes languages, use the language that makes up more of that latest message. " +
            "Do not switch language mid-reply. Officer follow-up lines (for example 'An officer will reply to you shortly.') " +
            "must be in that same language. Never reply in Swahili when the latest customer message is in English."
    }

    // [P009] Split the hidden Officer tag from a reply: Pair(clean text, needs Officer)
    fun splitOfficer(reply: String): Pair<String, Boolean> {
        val needs = reply.contains(OFFICER_TAG) || reply.contains("[[OFFICER")
        val clean = reply.replace(Regex("\\[\\[OFFICER\\]?\\]?"), "").trim()
        return Pair(clean, needs)
    }

    // [P002] Ask the chosen provider first, then the others that have an API key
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

    // [P003] Ask one provider with a given key and model (also used by the Test buttons)
    fun askDirect(provider: String, key: String, model: String, system: String, msgs: List<Msg>,
                  maxTokens: Int = 400): String {
        // A034: every outcome feeds the 🔔 bell (AiAlerts keeps only provider, kind, HTTP code and time)
        try {
            if (key.isBlank()) throw IOException("No API key for ${label(provider)}")
            val raw = when (provider) {
                "openai" -> openai(key, model, system, msgs)
                "claude" -> claude(key, model, system, msgs, maxTokens)
                else -> gemini(key, model, system, msgs)
            }
            AiAlerts.ok(provider)
            return clean(raw)
        } catch (e: Exception) {
            AiAlerts.failed(provider, key, e)
            throw e
        }
    }

    // Strip markdown marks only so replies look typed by a person. Internal newlines,
    // blank lines between paragraphs (\n\n) and leading "• " / "1." are kept
    // (mirrored in tools/test_persona_save.py). Heading marks are removed only at
    // the start of a line, so a mid-sentence # is left alone.
    fun clean(t: String): String =
        t.replace("**", "").replace("__", "")
            .replace(Regex("(?m)^#+[ \t]*"), "")
            .trim().trim('"').trim()

    // [P004] Merge back-to-back lines of the same role (text and photos) and start with "user"
    // (Claude and Gemini require alternating turns)
    private fun merged(msgs: List<Msg>): List<Msg> {
        val out = mutableListOf<Msg>()
        for (m in msgs) {
            if (out.isNotEmpty() && out.last().role == m.role) {
                val prev = out.last()
                out[out.size - 1] = Msg(m.role, prev.text + "\n" + m.text, prev.images + m.images)
            } else {
                out.add(m)
            }
        }
        while (out.isNotEmpty() && out.first().role != "user") out.removeAt(0)
        return out
    }

    // [P005] OpenAI Chat Completions API (photos as data URLs)
    private fun openai(key: String, model: String, system: String, msgs: List<Msg>): String {
        val arr = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        merged(msgs).forEach { m ->
            if (m.images.isEmpty()) {
                arr.put(JSONObject().put("role", m.role).put("content", m.text))
            } else {
                val parts = JSONArray().put(JSONObject().put("type", "text").put("text", m.text))
                m.images.forEach {
                    parts.put(JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$it")))
                }
                arr.put(JSONObject().put("role", m.role).put("content", parts))
            }
        }
        val body = JSONObject().put("model", model).put("messages", arr)
        val r = post(
            "https://api.openai.com/v1/chat/completions",
            mapOf("Authorization" to "Bearer $key"), body
        )
        return r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
    }

    // [P006] Anthropic Messages API (photos as base64 image blocks)
    private fun claude(key: String, model: String, system: String, msgs: List<Msg>, maxTokens: Int = 400): String {
        val arr = JSONArray()
        merged(msgs).forEach { m ->
            if (m.images.isEmpty()) {
                arr.put(JSONObject().put("role", m.role).put("content", m.text))
            } else {
                val parts = JSONArray()
                m.images.forEach {
                    parts.put(JSONObject().put("type", "image").put("source",
                        JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", it)))
                }
                parts.put(JSONObject().put("type", "text").put("text", m.text.ifBlank { "(photo)" }))
                arr.put(JSONObject().put("role", m.role).put("content", parts))
            }
        }
        val body = JSONObject().put("model", model).put("max_tokens", maxTokens)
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

    // [P007] Google Gemini generateContent API (photos as inline data)
    private fun gemini(key: String, model: String, system: String, msgs: List<Msg>): String {
        val contents = JSONArray()
        merged(msgs).forEach { m ->
            val role = if (m.role == "assistant") "model" else "user"
            val parts = JSONArray()
            m.images.forEach {
                parts.put(JSONObject().put("inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", it)))
            }
            parts.put(JSONObject().put("text", m.text.ifBlank { "(photo)" }))
            contents.put(JSONObject().put("role", role).put("parts", parts))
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

    // [P008] Plain HTTPS POST with JSON in and JSON out; throws with the server's message on errors
    private fun post(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 20000
            c.readTimeout = 90000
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
