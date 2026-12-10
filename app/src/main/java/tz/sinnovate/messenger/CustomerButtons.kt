/*
 * File: CustomerButtons.kt
 * Purpose: Rules for the customer quick-action buttons (A070): the 8 buttons, the default sets for new and
 *          existing customers, the numbered text menu, matching a customer's reply, batch pacing, link
 *          templates, the registration answers and masking of ID numbers.
 * What it does: Pure functions only (no Android calls), so tools/test_customer_buttons_a070.py can mirror them.
 *               These customer buttons are separate from the operator "Quick actions" (qa_* settings);
 *               their settings use the cb_* prefix.
 * Created: 2026-12-10 (A070)
 */
package tz.sinnovate.messenger

object CustomerButtons {

    // The 8 buttons, in the fixed order they appear in a menu
    const val MENU = "menu"
    const val COURSES = "courses"
    const val SESSIONS = "sessions"
    const val CONTENT = "content"
    const val PAY = "pay"
    const val REGISTER = "register"
    const val LOGIN = "login"
    const val OFFICER = "officer"
    val ALL = listOf(MENU, COURSES, SESSIONS, CONTENT, PAY, REGISTER, LOGIN, OFFICER)

    // Default sets. A per-customer set (override) wins over these.
    val DEFAULT_NEW = listOf(MENU, COURSES, SESSIONS, CONTENT, REGISTER, OFFICER)
    val DEFAULT_EXISTING = listOf(MENU, COURSES, SESSIONS, CONTENT, PAY, LOGIN, OFFICER)

    // A batch (many chats) may only carry general information: never a payment link or a personal login link
    val BATCH_OK = setOf(MENU, COURSES, SESSIONS, CONTENT)
    // What you can send to one chat from the Customer buttons screen (Talk to an officer is the customer's choice)
    val ONE_CHAT_OK = setOf(MENU, COURSES, SESSIONS, CONTENT, PAY, REGISTER, LOGIN)

    // Customer segment, stored once at first contact (the "new" flag on a chat flips after the first reply)
    const val SEG_NEW = "new"
    const val SEG_EXISTING = "existing"

    // SVT match status of a registration (set by an officer; no SVT system is called)
    const val UNMATCHED = "unmatched"
    const val MATCHED = "matched"
    const val NEEDS_OFFICER = "needs_officer"
    val MATCH_STATUSES = listOf(UNMATCHED, MATCHED, NEEDS_OFFICER)

    // Batch pacing defaults (both editable)
    const val DELAY_MIN_DEFAULT = 30
    const val DELAY_MAX_DEFAULT = 90
    const val CAP_DEFAULT = 30
    const val WINDOW_MIN_DEFAULT = 60       // a bare number counts as a menu choice for this long after a menu

    const val DEFAULT_HEADER = "Hello! How can we help you? Reply with a number:"
    const val DEFAULT_FOOTER = "Reply 0 to see this menu again, or just type your question."

    fun label(id: String): String = when (id) {
        MENU -> "Main menu"
        COURSES -> "List of courses"
        SESSIONS -> "Next sessions"
        CONTENT -> "View course content"
        PAY -> "How to pay"
        REGISTER -> "Register"
        LOGIN -> "Login"
        OFFICER -> "Talk to an officer"
        else -> id
    }

    fun matchLabel(s: String): String = when (s) {
        MATCHED -> "Matched"
        NEEDS_OFFICER -> "Needs officer"
        else -> "Unmatched"
    }

    // Whole-message keywords (English and Swahili). Only an exact match counts, so normal questions
    // ("how do I pay for Excel?") still go to the AI.
    fun keywords(id: String): List<String> = when (id) {
        MENU -> listOf("menu", "main menu", "menyu")
        COURSES -> listOf("courses", "list of courses", "course list", "kozi", "orodha ya kozi")
        SESSIONS -> listOf("next sessions", "next session", "sessions", "timetable", "ratiba")
        CONTENT -> listOf("course content", "view course content", "content", "maudhui")
        PAY -> listOf("how to pay", "pay", "payment", "lipa", "malipo")
        REGISTER -> listOf("register", "registration", "jisajili", "usajili")
        LOGIN -> listOf("login", "log in", "ingia")
        OFFICER -> listOf("officer", "talk to an officer", "agent", "afisa", "ongea na afisa")
        else -> emptyList()
    }

    // ---------- sets ----------

    fun parseList(csv: String?): List<String> {
        val ids = (csv ?: "").split(',').map { it.trim().lowercase() }.filter { it in ALL }.toSet()
        return ALL.filter { it in ids }
    }

    fun toCsv(ids: Collection<String>): String = ALL.filter { it in ids }.joinToString(",")

    // The buttons this customer gets: their own set if one is saved, otherwise the set for their segment,
    // always limited to the buttons ticked as available.
    fun setFor(segment: String, override: List<String>?, newSet: List<String>, existingSet: List<String>,
               available: Collection<String>): List<String> {
        val base = override ?: if (segment == SEG_NEW) newSet else existingSet
        return ALL.filter { it in base && it in available }
    }

    // A missing segment (chats from before A070) means an existing customer
    fun segmentOf(stored: String?): String = if (stored == SEG_NEW) SEG_NEW else SEG_EXISTING

    // Numbered menu items: everything except "Main menu" itself; Login only when allowed for this customer
    fun menuItems(buttons: List<String>, loginAllowed: Boolean): List<String> =
        buttons.filter { it != MENU && (it != LOGIN || loginAllowed) }

    fun menuText(header: String, items: List<String>, footer: String): String {
        val sb = StringBuilder(header.trim().ifBlank { DEFAULT_HEADER })
        items.forEachIndexed { i, id -> sb.append('\n').append(i + 1).append(". ").append(label(id)) }
        if (footer.isNotBlank()) sb.append("\n\n").append(footer.trim())
        return sb.toString()
    }

    // ---------- matching a reply ----------

    fun normalize(text: String): String =
        text.lowercase().replace(Regex("[^\\p{L}\\p{Nd} ]"), " ").replace(Regex("\\s+"), " ").trim()

    // "2", " 2 ", "2." or "2)" -> 2; anything else -> null
    fun numberChoice(text: String): Int? =
        Regex("^\\s*(\\d{1,2})\\s*[.)]?\\s*$").find(text)?.groupValues?.get(1)?.toIntOrNull()

    fun isRecent(sentAt: Long, now: Long, windowMs: Long): Boolean = sentAt > 0L && now - sentAt in 0L..windowMs

    // A bare number picks item n of the list sent to this chat, only while that list is recent
    fun pick(text: String, items: List<String>, sentAt: Long, now: Long, windowMs: Long): String? {
        if (!isRecent(sentAt, now, windowMs)) return null
        val n = numberChoice(text) ?: return null
        return items.getOrNull(n - 1)
    }

    // Which button a keyword message asks for (only buttons this customer has; Main menu always works)
    fun keywordButton(text: String, allowed: Collection<String>): String? {
        val t = normalize(text)
        if (t.isEmpty()) return null
        return ALL.firstOrNull { id -> (id == MENU || id in allowed) && keywords(id).any { it == t } }
    }

    // ---------- links ----------

    // Replace {name} placeholders; values are passed through encode (URL encoding for links)
    fun fill(template: String, values: Map<String, String>, encode: (String) -> String): String {
        var out = template
        values.forEach { (k, v) -> out = out.replace("{$k}", encode(v)) }
        return out
    }

    // Login link only for a registered customer that an officer matched with SVT, and only when the
    // portal template is set (and has the SVT id it needs)
    fun loginAllowed(registered: Boolean, matchStatus: String?, template: String, svtId: String?): Boolean =
        registered && matchStatus == MATCHED && template.isNotBlank() &&
            (!template.contains("{svt_id}") || !svtId.isNullOrBlank())

    fun batchAllowed(id: String): Boolean = id in BATCH_OK

    // ---------- batch pacing ----------

    fun clampDelay(v: Int): Int = v.coerceIn(5, 900)
    fun clampCap(v: Int): Int = v.coerceIn(1, 100)

    // Random wait between two chats of a batch, in ms (r in 0..1)
    fun delayMs(minSec: Int, maxSec: Int, r: Double): Long {
        val lo = clampDelay(minOf(minSec, maxSec))
        val hi = clampDelay(maxOf(minSec, maxSec))
        return ((lo + (hi - lo) * r.coerceIn(0.0, 1.0)) * 1000).toLong()
    }

    fun batchTargets(selected: List<String>, cap: Int): List<String> = selected.distinct().take(clampCap(cap))

    // ---------- registration answers ----------

    fun validName(s: String): Boolean = s.trim().length in 3..80 && s.any { it.isLetter() }

    fun validEmail(s: String): Boolean = Regex("^[^@\\s]+@[^@\\s]+\\.[A-Za-z]{2,}$").matches(s.trim())

    // Tanzanian numbers to +255XXXXXXXXX; other international numbers with + kept as they are
    fun normalizePhone(s: String): String? {
        val raw = s.trim()
        val d = raw.filter { it.isDigit() }
        return when {
            d.length == 10 && d.startsWith("0") -> "+255" + d.substring(1)
            d.length == 12 && d.startsWith("255") -> "+$d"
            d.length == 9 && (d.startsWith("6") || d.startsWith("7")) -> "+255$d"
            raw.startsWith("+") && d.length in 8..15 -> "+$d"
            else -> null
        }
    }

    // NIDA number: 20 digits (dashes and spaces allowed when typed)
    fun cleanNida(s: String): String? {
        val d = s.filter { it.isDigit() }
        return if (d.length == 20 && s.none { it.isLetter() }) d else null
    }

    fun cleanPassport(s: String): String? {
        val p = s.trim().uppercase().replace(" ", "")
        return if (Regex("^[A-Z0-9]{6,12}$").matches(p) && p.any { it.isDigit() }) p else null
    }

    // Shown in the app as dots and the last 4 characters; never sent in WhatsApp
    fun maskId(id: String?): String {
        val s = id ?: ""
        if (s.length <= 4) return "••••"
        return "•".repeat(minOf(12, s.length - 4)) + s.takeLast(4)
    }

    // A reply that looks like a PIN (4–6 digits) right after a payment message
    fun looksLikePin(text: String): Boolean = Regex("^\\s*\\d{4,6}\\s*$").matches(text)

    // A long run of digits (an ID number typed into the chat) is masked in the app's own logs
    fun maskDigits(text: String): String =
        Regex("\\d{6,}").replace(text) { m -> maskId(m.value) }

    fun isCancel(text: String): Boolean = normalize(text) in setOf("cancel", "stop", "acha", "sitisha")
}
