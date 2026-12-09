/*
 * File: Timetable.kt
 * Purpose: The ONLY source of session (class start) dates for the AI.
 * What it does: Reads the live `sessions_public` and `courses` records of the website (saved as JSON by
 *               CourseData), drops every session whose date is before today (Tanzania time), matches each
 *               session to its course by course id / course NUMBER ("Course 1" / "COURSE 1", any case) /
 *               title keywords (the same course is worded differently on different sessions), and builds the
 *               block "NEXT UPCOMING SESSION PER COURSE" for the AI prompt: the soonest upcoming date per
 *               course plus all upcoming dates. Also removes every date from the website text snapshot
 *               (the timetable page and the "SITE DATABASE" sections) so old dates can never be used.
 *               If the live timetable could not be downloaded (and the last good copy is older than 24 hours)
 *               the block tells the AI not to invent a date. Rules are mirrored by tools/test_timetable_a059.py.
 * Created: 2026-12-09 (A059)
 */
package tz.sinnovate.messenger

import org.json.JSONArray
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Timetable {

    val ZONE: ZoneId = ZoneId.of("Africa/Dar_es_Salaam")
    const val MAX_AGE_MS = 24L * 60 * 60 * 1000        // a saved live copy older than this is not trusted
    private val FMT = DateTimeFormatter.ofPattern("d MMMM yyyy (EEEE)", Locale.US)

    data class Course(val id: String, val number: Int, val title: String)
    data class Session(val courseId: String?, val title: String, val date: LocalDate)
    data class Entry(val number: Int?, val title: String, val labels: List<String>, val upcoming: List<LocalDate>)

    fun today(): LocalDate = LocalDate.now(ZONE)

    // [P001] Live records (JSON text saved by CourseData) -> lists
    fun parseCourses(json: String): List<Course> {
        if (json.isBlank()) return emptyList()
        val a = JSONArray(json)
        val out = ArrayList<Course>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (o.isNull("course_number")) continue
            val n = o.optInt("course_number", -1)
            if (n < 0) continue
            out.add(Course(o.optString("id"), n, o.optString("title").trim()))
        }
        return out
    }

    fun parseSessions(json: String): List<Session> {
        if (json.isBlank()) return emptyList()
        val a = JSONArray(json)
        val out = ArrayList<Session>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val d = runCatching { LocalDate.parse(o.optString("session_date").take(10)) }.getOrNull() ?: continue
            val cid = if (o.isNull("course_id")) null else o.optString("course_id").ifBlank { null }
            out.add(Session(cid, o.optString("title").trim(), d))
        }
        return out
    }

    // [P002] Course number written in a title: "Course 1:", "COURSE 1 -", "Course #1" (any case)
    private val NUM = Regex("""(?i)\bcourse\s*#?\s*(\d{1,2})\b""")
    fun numberOf(title: String): Int? = NUM.find(title)?.groupValues?.get(1)?.toIntOrNull()

    private val STOP = setOf("and", "the", "for", "with", "using", "course", "masterclass", "from", "your", "into")
    private fun tokens(s: String): Set<String> =
        Regex("[a-z0-9]+").findAll(s.lowercase()).map { it.value }
            .filter { it.length >= 3 && it !in STOP && !it.all { c -> c.isDigit() } }.toSet()
    private fun overlap(a: String, b: String): Int = tokens(a).intersect(tokens(b)).size

    // The live course whose title shares the most words (at least 2, and clearly more than any other course)
    fun keywordCourse(text: String, courses: List<Course>): Course? {
        val scored = courses.map { it to overlap(text, it.title) }.sortedByDescending { it.second }
        val best = scored.firstOrNull() ?: return null
        if (best.second < 2) return null
        if (scored.size > 1 && scored[1].second == best.second) return null
        return best.first
    }

    // [P003] Which live course a session belongs to: course id, then course number (when the words agree), then keywords
    fun matchCourse(s: Session, courses: List<Course>): Course? {
        if (s.courseId != null) courses.firstOrNull { it.id == s.courseId }?.let { return it }
        val n = numberOf(s.title)
        if (n != null) {
            val c = courses.firstOrNull { it.number == n }
            if (c != null && overlap(s.title, c.title) >= 2) return c
        }
        return keywordCourse(s.title, courses)
    }

    // [P004] Sessions that have not passed (today counts as upcoming)
    fun upcoming(sessions: List<Session>, today: LocalDate): List<Session> = sessions.filter { !it.date.isBefore(today) }

    // [P005] One entry per course: soonest first. Every live course is listed, even with no upcoming date.
    fun entries(sessions: List<Session>, courses: List<Course>, today: LocalDate): List<Entry> {
        class Acc(val number: Int?, val title: String) {
            val labels = LinkedHashSet<String>()
            val dates = ArrayList<LocalDate>()
        }
        val map = LinkedHashMap<String, Acc>()
        courses.sortedBy { it.number }.forEach { map["c:" + it.id] = Acc(it.number, it.title) }
        for (s in sessions.sortedBy { it.date }) {
            val c = matchCourse(s, courses)
            val key = if (c != null) "c:" + c.id else "n:" + (numberOf(s.title)?.toString() ?: s.title.lowercase())
            val acc = map.getOrPut(key) { Acc(numberOf(s.title), s.title) }
            if (s.title.isNotBlank()) acc.labels.add(s.title)
            if (!s.date.isBefore(today) && s.date !in acc.dates) acc.dates.add(s.date)
        }
        val live = courses.map { "c:" + it.id }.toSet()
        val own = map.filterKeys { it !in live }.values.sortedBy { it.number ?: 999 }
        val all = courses.sortedBy { it.number }.mapNotNull { map["c:" + it.id] } + own
        return all.map { Entry(it.number, it.title, it.labels.toList(), it.dates.sorted()) }
    }

    // [P006] The block for the AI prompt
    fun block(sessions: List<Session>, courses: List<Course>, today: LocalDate, downloadedAt: String): String {
        val sb = StringBuilder()
        sb.append("\n===== NEXT UPCOMING SESSION PER COURSE (live from the website timetable, downloaded ")
            .append(downloadedAt).append("; today is ").append(today.format(FMT)).append(") =====\n")
        sb.append(RULES)
        val list = entries(sessions, courses, today)
        for (e in list) {
            sb.append('\n').append(if (e.number != null) "Course ${e.number}" else "Course").append(": ").append(e.title).append('\n')
            if (e.upcoming.isEmpty()) {
                sb.append("  NEXT SESSION: none - no upcoming date is published yet\n")
            } else {
                sb.append("  NEXT SESSION (the soonest): ").append(e.upcoming.first().format(FMT)).append('\n')
                sb.append("  All upcoming dates: ").append(e.upcoming.joinToString("; ") { it.format(FMT) }).append('\n')
            }
            val others = e.labels.filter { !it.equals(e.title, true) }
            if (others.isNotEmpty())
                sb.append("  The timetable also words this course as: ").append(others.joinToString(" | ") { "\"$it\"" }).append('\n')
        }
        if (list.isEmpty()) sb.append("\nNo courses or sessions are published on the timetable right now.\n")
        sb.append("===== END OF NEXT UPCOMING SESSION PER COURSE =====\n")
        return sb.toString()
    }

    private const val RULES =
        "SESSION DATE RULES (these override everything else, including the website text, officer notes and earlier chat):\n" +
        "- Before you answer about ANY session or start date, use ONLY this block. Never use a session date from anywhere else.\n" +
        "- Find the course by its NUMBER, its name or its keywords (for example IDRAS or tax returns = Course 1). The same course can be " +
        "worded differently on different timetable lines; they are the same course when the course number is the same.\n" +
        "- When the customer asks for the next / upcoming / coming session, give the SOONEST upcoming date of that course, " +
        "never a later one. You may add that later sessions follow.\n" +
        "- If the course has no upcoming date, say no upcoming date is published yet. Never invent, guess or calculate a date.\n"

    // [P007] Block used when the live timetable is not available (never downloaded, or the last good copy is over 24 hours old)
    fun unavailableBlock(): String =
        "\n===== NEXT UPCOMING SESSION PER COURSE =====\n" +
        "The live timetable could not be downloaded just now, so NO session date is available. Do NOT state, guess or " +
        "calculate any session date, and ignore any date you may have seen in the text above. If the customer asks " +
        "for a session or start date, say the dates will be confirmed shortly.\n" +
        "===== END OF NEXT UPCOMING SESSION PER COURSE =====\n"

    // [P008] Is the saved live copy good enough to use (downloaded less than 24 hours ago)?
    fun usable(sessionsJson: String, liveAt: Long, now: Long): Boolean =
        sessionsJson.isNotBlank() && liveAt > 0L && now - liveAt in 0L..MAX_AGE_MS

    fun forAi(sessionsJson: String, coursesJson: String, liveAt: Long, now: Long, today: LocalDate, downloadedAt: String): String =
        if (!usable(sessionsJson, liveAt, now)) unavailableBlock()
        else try { block(parseSessions(sessionsJson), parseCourses(coursesJson), today, downloadedAt) } catch (_: Exception) { unavailableBlock() }

    // [P009] Upcoming live sessions as "title / session date" records, for DateMatch (customer names a date)
    fun upcomingRecords(sessionsJson: String, liveAt: Long, now: Long, today: LocalDate): String {
        if (!usable(sessionsJson, liveAt, now)) return ""
        return try {
            upcoming(parseSessions(sessionsJson), today).joinToString("") { "title: ${it.title}\nsession date: ${it.date}\n---\n" }
        } catch (_: Exception) { "" }
    }

    // [P010] The website text snapshot without any date: the timetable page and the "SITE DATABASE" sections are removed
    private fun isRule(l: String) = l.length >= 20 && l.all { it == '=' }
    private val TIMETABLE_PAGE = Regex("""(?i)^PAGE:\s*\S*/timetable\b""")
    fun stripSnapshot(text: String): String {
        val lines = text.replace("\r", "").split("\n")
        val out = ArrayList<String>()
        var drop = false
        var i = 0
        while (i < lines.size) {
            if (isRule(lines[i]) && i + 2 < lines.size && !isRule(lines[i + 1]) && isRule(lines[i + 2])) {
                val h = lines[i + 1].trim()
                drop = h.startsWith("SITE DATABASE") || TIMETABLE_PAGE.containsMatchIn(h)
                if (drop) { i += 3; continue }
            }
            if (!drop) out.add(lines[i])
            i++
        }
        return out.joinToString("\n")
    }

    // [P011] A live copy saved by an older version also holds the timetable text: cut that part out
    fun stripLiveText(text: String): String {
        val a = text.indexOf("--- LIVE TIMETABLE")
        if (a < 0) return text
        val b = text.indexOf("--- LIVE COURSE RECORDS", a)
        return if (b < 0) text.substring(0, a) else text.substring(0, a) + text.substring(b)
    }
}
