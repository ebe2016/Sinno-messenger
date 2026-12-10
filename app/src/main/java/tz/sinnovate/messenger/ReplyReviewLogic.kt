/*
 * File: ReplyReviewLogic.kt
 * Purpose: The pure rules of "Reply review (Claude)" (A060), with no Android code, so they can be mirrored
 *          one-to-one by tools/test_reviewer_a060.py.
 * What it does: Tanzania-time hours and report windows (EAT = UTC+3, no daylight saving), when a reply may
 *               be reviewed (its hour has ended), when the daily report is due, the on/off default (on only
 *               when a Claude key exists; the stored switch is never written automatically), masking of
 *               chat names/numbers for Claude and for reports, a simple English / Swahili language guess,
 *               the reviewer instructions and the batch message for Claude, strict parsing of Claude's JSON
 *               verdicts, which verdicts go to the 🔔 bell (material ones), the daily aggregation (counts,
 *               material mistakes, recurring patterns, 1-5 suggested instruction lines), the report text
 *               for sharing, and appending a suggestion to the instructions (used only when the user taps
 *               "Add to instructions").
 * Created: 2026-12-09 (A060)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

object ReplyReviewLogic {

    const val DEFAULT_MODEL = "claude-haiku-5-5"            // Claude's cheapest current model; same family the app uses
    val MODELS = listOf(
        "claude-haiku-5-5" to "Claude Haiku 5.5 (cheapest, recommended)",
        "claude-sonnet-5-5" to "Claude Sonnet 5.5 (stronger, costs more)"
    )
    const val DEFAULT_REPORT_MIN = 21 * 60                  // 21:00 Tanzania time
    const val EAT_MS = 3L * 60 * 60 * 1000
    const val HOUR_MS = 60L * 60 * 1000
    const val DAY_MS = 24 * HOUR_MS
    const val MAX_PER_CALL = 20                             // replies per Claude call (one call per hour unless busier)
    const val KEEP_ITEMS_DAYS = 35
    const val KEEP_REPORTS_DAYS = 40                        // past reports stay viewable for at least 30 days
    const val GIVE_UP_AFTER_MS = 12 * HOUR_MS               // a report waits for unreviewed replies at most this long
    const val NO_KEY = "Connect Claude in AI setup"
    const val MAX_SUGGESTIONS = 5

    val VERDICTS = listOf("ok", "minor", "material")
    val CATEGORIES = listOf(
        "date", "fee", "link", "name", "agenda", "language", "tax_advice", "officer_handover",
        "invite_group", "contradicts_knowledge", "tone_safety", "question_coverage", "other"
    )

    // ---- data ----

    data class Item(
        val id: String, val time: Long, val chat: String, val number: String?, val pkg: String?,
        val customer: String, val context: String, val reply: String,
        val provider: String, val model: String, val lang: String, val source: String,
        val verdict: String = "", val category: String = "", val why: String = "",
        val corrected: String = "", val suggestion: String = "", val reviewedAt: Long = 0L
    )

    data class Verdict(val id: String, val verdict: String, val category: String, val why: String,
                       val corrected: String, val suggestion: String)

    data class Suggestion(val text: String, val state: String = "new")      // new / added / dismissed

    data class Report(
        val day: String, val start: Long, val end: Long, val made: Long,
        val total: Int, val reviewed: Int, val ok: Int, val minor: Int, val material: Int, val notReviewed: Int,
        val mistakes: List<Item>, val patterns: List<Pair<String, Int>>, val suggestions: List<Suggestion>,
        val seen: Boolean = false
    )

    // ---- switch / status ----

    // [P001] Stored switch: -1 never touched (on when a Claude key exists), 1 on, 0 off
    fun enabled(switch: Int, hasClaudeKey: Boolean): Boolean = when (switch) {
        1 -> true
        0 -> false
        else -> hasClaudeKey
    }

    fun jobStatus(on: Boolean, hasClaudeKey: Boolean, lastLine: String): String = when {
        !hasClaudeKey -> NO_KEY
        !on -> "Off"
        lastLine.isNotBlank() -> lastLine
        else -> "On · the first review runs within the hour"
    }

    // Setup check lists Claude as an OPTIONAL step only when the user turned review on and there is no key
    fun setupNeedsClaude(switch: Int, hasClaudeKey: Boolean): Boolean = switch == 1 && !hasClaudeKey

    // ---- Tanzania time ----

    fun hourStart(t: Long): Long = Math.floorDiv(t + EAT_MS, HOUR_MS) * HOUR_MS - EAT_MS
    fun dayStart(t: Long): Long = Math.floorDiv(t + EAT_MS, DAY_MS) * DAY_MS - EAT_MS
    fun dayKey(t: Long): String = LocalDate.ofEpochDay(Math.floorDiv(t + EAT_MS, DAY_MS)).toString()
    fun clock(t: Long): String {
        val m = Math.floorMod(t + EAT_MS, DAY_MS) / 60000L
        return "%02d:%02d".format(m / 60, m % 60)
    }

    // [P002] A reply is reviewed once its Tanzania hour has ended (all replies of that hour in one batch)
    fun dueForReview(itemTime: Long, now: Long): Boolean = hourStart(itemTime) < hourStart(now)

    // [P003] The report for day D covers [D-1 at report time, D at report time)
    fun reportEnd(day: String, reportMin: Int): Long = LocalDate.parse(day).toEpochDay() * DAY_MS - EAT_MS + reportMin * 60000L
    fun reportStart(day: String, reportMin: Int): Long = reportEnd(day, reportMin) - DAY_MS
    fun latestDueDay(now: Long, reportMin: Int): String = dayKey(now - reportMin * 60000L)
    fun nextReportAt(now: Long, reportMin: Int): Long {
        val today = dayStart(now) + reportMin * 60000L
        return if (today > now) today else today + DAY_MS
    }

    fun parseClock(s: String): Int? {
        val m = Regex("""^\s*(\d{1,2})\s*[:.h]?\s*(\d{2})?\s*$""").find(s) ?: return null
        val h = m.groupValues[1].toInt()
        val mi = m.groupValues[2].ifEmpty { "0" }.toInt()
        return if (h in 0..23 && mi in 0..59) h * 60 + mi else null
    }
    fun formatClock(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

    // ---- masking and language ----

    // [P004] "+255 743 603 583" -> "+2557•••583"; "Annalee Mushi" -> "Annalee M."
    fun mask(name: String): String {
        val digits = name.filter { it.isDigit() }
        if (digits.length >= 7 && name.count { it.isLetter() } == 0) return "+" + digits.take(4) + "•••" + digits.takeLast(3)
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return "-"
        return if (words.size == 1) words[0] else words[0] + " " + words[1].take(1) + "."
    }

    private val SW = setOf("habari", "naomba", "nataka", "kozi", "lini", "bei", "ngapi", "asante", "sana", "mimi", "wewe",
        "na", "ya", "wa", "kwa", "ni", "je", "gani", "tafadhali", "shikamoo", "mambo", "karibu", "darasa", "mafunzo",
        "nini", "sijui", "ndiyo", "hapana", "kujiunga", "jinsi", "nauliza", "sawa", "inaanza", "itaanza", "lipa", "malipo")
    private val EN = setOf("the", "is", "are", "when", "what", "how", "please", "thanks", "thank", "you", "i", "my", "course",
        "next", "session", "fee", "price", "start", "starts", "join", "can", "want", "would", "like", "for", "and", "to",
        "of", "hello", "hi", "good", "morning", "register", "class", "much", "pay", "payment", "where")

    // [P005] Language of the customer's latest message: English / Swahili / mixed / unknown
    fun language(text: String): String {
        val w = Regex("[a-zA-Z']+").findAll(text.lowercase()).map { it.value }.toList()
        val sw = w.count { it in SW }
        val en = w.count { it in EN }
        return when {
            sw == 0 && en == 0 -> "unknown"
            sw >= 2 * en.coerceAtLeast(1) || (en == 0 && sw > 0) -> "Swahili"
            en >= 2 * sw.coerceAtLeast(1) || (sw == 0 && en > 0) -> "English"
            else -> "mixed"
        }
    }

    // ---- Claude prompt ----

    // [P006] Instructions for the reviewer. replierInstructions = exactly what the replying AI was given
    // (persona, fixed rules, website text, live course records, NEXT UPCOMING SESSION PER COURSE block).
    fun reviewerSystem(replierInstructions: String): String =
        "You are a strict quality reviewer for SINNOGRAM, the WhatsApp auto-reply assistant of Sinnovate Institute " +
        "(Tanzania). Another AI (usually ChatGPT) wrote the replies below and they were ALREADY SENT. You never write " +
        "to customers; you only judge the replies for the owner.\n" +
        "Judge every reply against the replier's own instructions and knowledge, given in full between the markers below " +
        "(persona, fixed rules, website text, live course records and the live block NEXT UPCOMING SESSION PER COURSE, " +
        "which is the ONLY valid source of session dates).\n" +
        "Use the customer's original message to identify each explicit question or request. Check the reply " +
        "against each part, including the intended course or session. If it answers a different question, " +
        "misunderstands the request, or leaves an explicit part unanswered, name the gap in the explanation " +
        "and classify it as question_coverage unless a more specific error applies. For example, giving only " +
        "the correct fee when the customer asked for the fee and timetable leaves the timetable unanswered. " +
        "Credit an appropriate clarification or Officer handover for unavailable details. Never invent those details " +
        "in a corrected reply.\\n" +
        "verdict:\n" +
        "- \"material\" = a mistake that can mislead or harm the customer or the business: a wrong or invented date, fee, link, " +
        "name or agenda; a date that is not the soonest upcoming session of the course asked about; replying in a different " +
        "language from the customer's LATEST message; tax advice or tax figures; a missed hand-over to the Officer " +
        "(payment / registration problems, complaints, tax advice, asking for a person, or a missing answer); an invite / " +
        "group mistake (for example inviting someone already in a SINNOVATE group: one group per person); contradicting " +
        "the knowledge base; rude or unsafe content; or omitting an explicit answer that affects the customer’s next step.\n" +
        "- \"minor\" = correct but could be clearly better (too long, missing a useful link, vague, a repeated greeting).\n" +
        "- \"ok\" = correct and appropriate.\n" +
        "category: one of " + CATEGORIES.joinToString(", ") + ".\n" +
        "Answer with STRICT JSON only, no markdown and no text around it, exactly in this shape:\n" +
        "{\"reviews\":[{\"id\":\"<id>\",\"verdict\":\"ok|minor|material\",\"category\":\"<category>\"," +
        "\"explanation\":\"<one or two sentences: what is wrong and why, citing the knowledge>\"," +
        "\"corrected_reply\":\"<the reply that should have been sent, same language as the customer; empty when ok>\"," +
        "\"suggested_instruction\":\"<one short instruction line to add to ChatGPT's instructions so it does not repeat " +
        "this mistake; empty when ok>\"}]}\n" +
        "Give exactly one review per id. Do not invent facts; if the knowledge does not settle it, say so in the explanation.\n" +
        "\n===== THE REPLIER'S INSTRUCTIONS AND KNOWLEDGE (verbatim) =====\n" +
        replierInstructions.trim() +
        "\n===== END OF THE REPLIER'S INSTRUCTIONS AND KNOWLEDGE =====\n"

    // [P007] The replies of one hour, as JSON for Claude (chat names masked)
    fun batchMessage(items: List<Item>, groupLog: Map<String, String> = emptyMap()): String {
        val arr = JSONArray()
        for (x in items) {
            val o = JSONObject()
                .put("id", x.id)
                .put("time_tanzania", dayKey(x.time) + " " + clock(x.time))
                .put("chat", mask(x.chat))
                .put("customer_latest_messages", x.customer)
                .put("customer_language", x.lang)
                .put("earlier_context", x.context)
                .put("reply_sent", x.reply)
                .put("written_by", x.provider + " / " + x.model)
                .put("how_sent", x.source)
            val g = groupLog[x.id]
            if (!g.isNullOrBlank()) o.put("group_invite_log", g)
            arr.put(o)
        }
        return "Review these ${items.size} replies (sent during one hour). Return the JSON described in your instructions.\n" +
            arr.toString(1)
    }

    // ---- Claude's answer ----

    // [P008] Strict parse: {"reviews":[...]} or a bare [...]; code fences tolerated. Throws when there is no valid JSON.
    fun parseVerdicts(raw: String): List<Verdict> {
        val t = raw.replace("```json", "").replace("```", "").trim()
        val a = t.indexOf('{')
        val b = t.indexOf('[')
        val arr: JSONArray = if (b >= 0 && (a < 0 || b < a)) {
            JSONArray(t.substring(b, t.lastIndexOf(']') + 1))
        } else {
            if (a < 0) throw IllegalArgumentException("no JSON in Claude's answer")
            JSONObject(t.substring(a, t.lastIndexOf('}') + 1)).getJSONArray("reviews")
        }
        val out = ArrayList<Verdict>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val v = o.optString("verdict").trim().lowercase()
            if (id.isEmpty() || v !in VERDICTS) continue
            val cat = o.optString("category").trim().lowercase().replace(' ', '_').replace('-', '_')
            out.add(Verdict(id, v, if (cat in CATEGORIES) cat else "other",
                o.optString("explanation").trim(), o.optString("corrected_reply").trim(),
                o.optString("suggested_instruction").trim().take(300)))
        }
        return out
    }

    fun apply(item: Item, v: Verdict, now: Long): Item =
        item.copy(verdict = v.verdict, category = v.category, why = v.why, corrected = v.corrected,
            suggestion = v.suggestion, reviewedAt = now)

    // [P009] What goes to the 🔔 bell: material findings only (minor and ok never ring the bell)
    fun ringsBell(v: Verdict): Boolean = v.verdict == "material"

    // ---- daily report ----

    fun categoryLabel(c: String): String = when (c) {
        "date" -> "wrong or invented date"
        "fee" -> "wrong fee"
        "link" -> "wrong link"
        "name" -> "wrong name"
        "agenda" -> "invented agenda / details"
        "language" -> "wrong language"
        "tax_advice" -> "tax advice or figures"
        "officer_handover" -> "missed hand-over to the Officer"
        "invite_group" -> "invite / group mistake"
        "contradicts_knowledge" -> "contradicts the knowledge base"
        "tone_safety" -> "rude or unsafe"
        else -> "other"
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    // [P010] Compile one day's hourly results
    fun aggregate(day: String, items: List<Item>, reportMin: Int, now: Long): Report {
        val start = reportStart(day, reportMin)
        val end = reportEnd(day, reportMin)
        val w = items.filter { it.time in start until end }.sortedBy { it.time }
        val rev = w.filter { it.verdict.isNotEmpty() }
        val material = rev.filter { it.verdict == "material" }
        val minor = rev.filter { it.verdict == "minor" }
        val counts = (material + minor).groupingBy { it.category }.eachCount()
        val patterns = counts.filter { it.value >= 2 }.toList()
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
        // suggestions: material first, then minor; most frequent category first; no duplicates; at most 5
        val ranked = material.sortedBy { -(counts[it.category] ?: 0) } + minor.sortedBy { -(counts[it.category] ?: 0) }
        val seen = HashSet<String>()
        val sugg = ArrayList<Suggestion>()
        for (x in ranked) {
            val s = x.suggestion.trim()
            if (s.isEmpty() || !seen.add(norm(s))) continue
            sugg.add(Suggestion(s))
            if (sugg.size == MAX_SUGGESTIONS) break
        }
        return Report(day, start, end, now, w.size, rev.size, rev.count { it.verdict == "ok" }, minor.size, material.size,
            w.size - rev.size, material, patterns, sugg)
    }

    // A report is made once every reply in its window is reviewed, or 12 hours after the report time at the latest
    fun reportReady(day: String, items: List<Item>, reportMin: Int, now: Long): Boolean {
        val end = reportEnd(day, reportMin)
        if (now < end) return false
        val waiting = items.any { it.time in (end - DAY_MS) until end && it.verdict.isEmpty() }
        return !waiting || now >= end + GIVE_UP_AFTER_MS
    }

    // [P011] The report as plain text (for Share)
    fun reportText(r: Report): String {
        val sb = StringBuilder()
        sb.append("SINNOGRAM reply review – ").append(r.day).append(" (Claude)\n")
        sb.append("Replies ").append(dayKey(r.start)).append(' ').append(clock(r.start)).append(" – ")
            .append(dayKey(r.end)).append(' ').append(clock(r.end)).append(" Tanzania time\n")
        sb.append("Reviewed: ${r.reviewed} of ${r.total} · OK: ${r.ok} · Minor: ${r.minor} · Material: ${r.material}")
        if (r.notReviewed > 0) sb.append(" · Not reviewed: ${r.notReviewed}")
        sb.append('\n')
        if (r.mistakes.isNotEmpty()) {
            sb.append("\nMaterial mistakes:\n")
            r.mistakes.forEachIndexed { i, m ->
                sb.append("${i + 1}. ").append(clock(m.time)).append(' ').append(mask(m.chat)).append(" – ")
                    .append(categoryLabel(m.category)).append(": ").append(m.why).append('\n')
                if (m.corrected.isNotBlank()) sb.append("   Better reply: ").append(m.corrected).append('\n')
            }
        }
        if (r.patterns.isNotEmpty()) {
            sb.append("\nRecurring patterns:\n")
            r.patterns.forEach { sb.append("- ").append(categoryLabel(it.first)).append(" × ").append(it.second).append('\n') }
        }
        if (r.suggestions.isNotEmpty()) {
            sb.append("\nSuggested instruction lines for ChatGPT:\n")
            r.suggestions.forEachIndexed { i, s -> sb.append("${i + 1}. ").append(s.text).append('\n') }
        }
        if (r.total == 0) sb.append("\nNo AI replies were sent in this period.\n")
        return sb.toString()
    }

    // [P012] Append a suggested line to the instructions. Called ONLY from the "Add to instructions" tap.
    fun withSuggestion(prompt: String, line: String): String {
        val l = line.trim()
        if (l.isEmpty() || norm(prompt).contains(norm(l))) return prompt
        return prompt.trimEnd() + "\n" + l
    }
}
