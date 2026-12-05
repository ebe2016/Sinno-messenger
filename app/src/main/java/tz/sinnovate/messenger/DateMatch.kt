/*
 * File: DateMatch.kt
 * Purpose: Matches a date named in a customer's message to timetable / session entries.
 * What it does: Reads dates from the message (English or Swahili month names, 14 Dec, 14/12,
 *               ISO, and so on). If no year is given, it uses the next upcoming date from today
 *               in Tanzania time. It then looks up sessions in the knowledge text and returns a
 *               short block to add to the AI prompt: "Programs matching the date in the customer's
 *               message: …". Rules are mirrored by tools/test_date_match.py.
 * Created: 2026-12-05 (ver008)
 */
package tz.sinnovate.messenger

import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object DateMatch {

    private val ZONE = ZoneId.of("Africa/Dar_es_Salaam")
    private val MONTHS: Map<String, Int> = HashMap<String, Int>().apply {
        val en = listOf("january","february","march","april","may","june",
            "july","august","september","october","november","december")
        val sw = listOf("januari","februari","machi","aprili","mei","juni",
            "julai","agosti","septemba","oktoba","novemba","desemba")
        en.forEachIndexed { i, n -> put(n, i + 1); put(n.take(3), i + 1) }
        sw.forEachIndexed { i, n -> put(n, i + 1) }
        put("disemba", 12)
    }
    private val MONTH_ALT: String = MONTHS.keys.sortedByDescending { it.length }.joinToString("|")
    private val FMT = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.US)

    data class Hit(val date: LocalDate, val title: String, val details: String)

    fun today(): LocalDate = LocalDate.now(ZONE)

    // [P001] Dates named in the customer's message (unique, in the order they appear)
    fun parseDates(text: String, today: LocalDate = today()): List<LocalDate> {
        val found = ArrayList<LocalDate>()
        fun add(d: LocalDate?) { if (d != null && d !in found) found.add(d) }
        val t = text

        Regex("""(?i)\b(20\d{2})-(\d{1,2})-(\d{1,2})\b""").findAll(t).forEach { m ->
            add(safe(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()))
        }
        Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?($MONTH_ALT)\.?(?:\s*,?\s*(20\d{2}|\d{2}))?\b""")
            .findAll(t).forEach { m ->
                add(resolve(month(m.groupValues[2]), m.groupValues[1].toInt(), yearOrNull(m.groupValues[3]), today))
            }
        Regex("""(?i)\b($MONTH_ALT)\.?\s+(\d{1,2})(?!\d)(?:st|nd|rd|th)?(?:\s*,?\s*(20\d{2}|\d{2}))?\b""")
            .findAll(t).forEach { m ->
                add(resolve(month(m.groupValues[1]), m.groupValues[2].toInt(), yearOrNull(m.groupValues[3]), today))
            }
        Regex("""(?i)\btarehe\s+(\d{1,2})\s+($MONTH_ALT)\.?(?:\s*,?\s*(20\d{2}|\d{2}))?\b""")
            .findAll(t).forEach { m ->
                add(resolve(month(m.groupValues[2]), m.groupValues[1].toInt(), yearOrNull(m.groupValues[3]), today))
            }
        Regex("""\b(\d{1,2})[/\-.](\d{1,2})(?:[/\-.](\d{2,4}))?\b""").findAll(t).forEach { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val y = yearOrNull(m.groupValues[3])
            val (month, day) = when {
                a > 12 && b in 1..12 -> b to a          // 14/12 -> 14 Dec
                b > 12 && a in 1..12 -> a to b          // 12/14 -> 14 Dec
                else -> b to a                          // Tanzania: day/month, e.g. 05/12
            }
            add(resolve(month, day, y, today))
        }
        return found
    }

    // [P002] Session / timetable entries found in the knowledge text
    fun parseSessions(knowledge: String): List<Hit> {
        val hits = ArrayList<Hit>()
        val seen = HashSet<String>()
        fun add(d: LocalDate?, title: String, details: String) {
            val t = title.trim().trimEnd('.')
            if (d == null || t.isEmpty()) return
            val k = d.toString() + "|" + t.lowercase()
            if (k in seen) return
            seen.add(k)
            hits.add(Hit(d, t, details.trim()))
        }

        for (block in knowledge.split(Regex("\n---\\s*\n"))) {
            val date = Regex("(?im)^session[ _]?date\\s*:\\s*(\\d{4}-\\d{2}-\\d{2})\\s*$").find(block)
                ?: continue
            val title = Regex("(?im)^title\\s*:\\s*(.+)\\s*$").find(block)?.groupValues?.get(1) ?: continue
            val d = runCatching { LocalDate.parse(date.groupValues[1]) }.getOrNull()
            add(d, title, block)
        }

        val lineDate = Regex("""(?im)^\s*(\d{1,2})\s+($MONTH_ALT)\.?\s+(20\d{2})\s*$""")
        val lines = knowledge.split('\n')
        for (i in lines.indices) {
            val m = lineDate.find(lines[i]) ?: continue
            val d = resolve(month(m.groupValues[2]), m.groupValues[1].toInt(), yearOrNull(m.groupValues[3]), today())
            val rest = lines.drop(i + 1).map { it.trim() }.filter { it.isNotEmpty() }
            val title = rest.firstOrNull() ?: continue
            if (skipTitle(title)) continue
            val fee = rest.drop(1).firstOrNull { it.startsWith("Fee", true) }
            add(d, title, listOfNotNull(title, fee).joinToString("\n"))
        }
        return hits
    }

    fun matches(message: String, knowledge: String, today: LocalDate = today()): Map<LocalDate, List<Hit>> {
        val sessions = parseSessions(knowledge)
        val out = LinkedHashMap<LocalDate, List<Hit>>()
        for (d in parseDates(message, today)) out[d] = sessions.filter { it.date == d }
        return out
    }

    // [P003] Block injected into the system prompt (empty when the message names no date)
    fun forPrompt(message: String, prefs: Prefs, today: LocalDate = today()): String {
        val found = matches(message, CourseData.allText(prefs), today)
        if (found.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("\n\nPROGRAMS MATCHING THE DATE IN THE CUSTOMER'S MESSAGE:\n")
        for ((d, hits) in found) {
            val label = d.format(FMT)
            when (hits.size) {
                0 -> sb.append("The customer mentioned $label. No program on the timetable starts on that date.\n")
                1 -> {
                    val h = hits[0]
                    sb.append("The customer mentioned $label. Exactly one program starts on that date:\n")
                    sb.append("- ").append(h.title).append(" (").append(label).append(")")
                    val fee = Regex("(?im)^(?:fee|fee cents)\\s*:\\s*(.+)\$").find(h.details)?.groupValues?.get(1)
                    if (fee != null) sb.append("; fee ").append(fee.trim())
                    sb.append("\n")
                }
                else -> {
                    sb.append("The customer mentioned $label. Several programs fall on that date:\n")
                    hits.forEach { sb.append("- ").append(it.title).append('\n') }
                }
            }
        }
        return sb.toString()
    }

    private fun month(name: String): Int = MONTHS[name.lowercase().trim('.')] ?: 0

    private fun yearOrNull(s: String): Int? {
        if (s.isBlank()) return null
        val n = s.toIntOrNull() ?: return null
        return if (n < 100) 2000 + n else n
    }

    // No year given: the next upcoming occurrence (today or later this year, otherwise next year)
    private fun resolve(month: Int, day: Int, year: Int?, today: LocalDate): LocalDate? {
        if (month !in 1..12) return null
        if (year != null) return safe(year, month, day)
        val thisYear = safe(today.year, month, day) ?: return null
        return if (!thisYear.isBefore(today)) thisYear else thisYear.plusYears(1)
    }

    private fun safe(y: Int, m: Int, d: Int): LocalDate? =
        try { LocalDate.of(y, m, d) } catch (_: DateTimeException) { null }

    private fun skipTitle(t: String): Boolean {
        val s = t.trim()
        return s.equals("Details", true) || s.equals("Register", true) ||
            s.startsWith("Fee", true) || s.startsWith("http", true) ||
            s.startsWith("Home") || s.length < 8
    }
}
