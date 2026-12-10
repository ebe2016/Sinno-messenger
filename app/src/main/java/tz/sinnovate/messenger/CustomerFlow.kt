/*
 * File: CustomerFlow.kt
 * Purpose: The customer side of the customer quick-action buttons (A070): what SINNOGRAM answers when a
 *          customer picks a menu number or types a button keyword, and the registration form in chat.
 * What it does: Keeps, per chat, the last numbered list sent (menu, course list, course options) and the
 *               course chosen, builds the button messages from the live course data and the live timetable
 *               (Timetable.kt), runs the registration steps (name, course, email, phone, NIDA or passport) and
 *               stores registrations on this phone only. NIDA / passport numbers are never sent back in
 *               WhatsApp and are masked in the app and the logs. No SVT system and no payment API is called:
 *               How to pay sends your payment link template (or the course page), Login sends your portal
 *               link template only to registered customers an officer marked as matched.
 *               The state and registrations live in files/customer_private/, which is left out of backups.
 * Created: 2026-12-10 (A070)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale

object CustomerFlow {

    const val PRIVATE_DIR = "customer_private"
    private const val STATE_FILE = "customer_state.json"
    private const val REG_FILE = "customer_registrations.json"
    private const val FORM_MAX_AGE_MS = 24L * 3_600_000L
    private const val COURSES_PAGE = "https://svt.ac.tz/courses"
    private val DATE_FMT = DateTimeFormatter.ofPattern("d MMMM yyyy (EEEE)", Locale.US)

    // Kinds of numbered list last sent to a chat
    private const val K_MAIN = "main"
    private const val K_COURSES = "courses"
    private const val K_OPTIONS = "options"
    private const val K_PAY = "pay"
    private const val K_FORM = "form"

    // Form steps
    private const val F_NAME = "name"
    private const val F_COURSE = "course"
    private const val F_EMAIL = "email"
    private const val F_PHONE = "phone"
    private const val F_NATION = "nation"
    private const val F_ID = "id"
    private const val F_CONFIRM = "confirm"

    data class Reply(
        val text: String,
        val officer: Boolean = false,          // Talk to an officer: add to the Officer list and pause the AI
        val officerNote: String? = null,       // put on the Officer list without pausing (new registration)
        val logLine: String = ""
    )

    data class Registration(
        val key: String, val name: String, val course: String, val email: String, val phone: String,
        val nationality: String, val idType: String, val idNumber: String, val at: Long,
        val matchStatus: String, val svtId: String
    )

    private val lock = Any()

    private fun dir(ctx: Context): File = File(ctx.applicationContext.filesDir, PRIVATE_DIR).apply { mkdirs() }
    private fun load(f: File): JSONObject =
        if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrElse { JSONObject() } else JSONObject()

    private fun stateOf(ctx: Context, key: String): JSONObject? = synchronized(lock) {
        load(File(dir(ctx), STATE_FILE)).optJSONObject(key)
    }

    private fun saveState(ctx: Context, key: String, o: JSONObject?) = synchronized(lock) {
        val f = File(dir(ctx), STATE_FILE)
        val all = load(f)
        if (o == null) all.remove(key) else all.put(key, o)
        f.writeText(all.toString())
    }

    private fun setList(ctx: Context, key: String, kind: String, items: List<String>, purpose: String = "") {
        val o = stateOf(ctx, key) ?: JSONObject()
        o.put("kind", kind).put("items", JSONArray(items)).put("purpose", purpose).put("at", System.currentTimeMillis())
        o.remove("form")
        saveState(ctx, key, o)
    }

    private fun selectedCourse(ctx: Context, key: String): String? = stateOf(ctx, key)?.optString("course")?.ifBlank { null }

    private fun selectCourse(ctx: Context, key: String, courseId: String) {
        val o = stateOf(ctx, key) ?: JSONObject()
        saveState(ctx, key, o.put("course", courseId))
    }

    // ---------------- live course data ----------------

    data class CourseInfo(val id: String, val number: Int, val title: String, val url: String,
                          val summary: String, val duration: String)

    fun courses(prefs: Prefs): List<CourseInfo> = try {
        val arr = JSONArray(prefs.knowCoursesJson.ifBlank { "[]" })
        val byId = HashMap<String, JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { byId[it.optString("id")] = it }
        Timetable.parseCourses(prefs.knowCoursesJson).sortedBy { it.number }.map { c ->
            val o = byId[c.id] ?: JSONObject()
            val slug = o.optString("slug").trim()
            val summary = listOf("short_description", "subtitle", "summary", "description")
                .map { if (o.isNull(it)) "" else o.optString(it).trim() }.firstOrNull { it.isNotBlank() } ?: ""
            val duration = if (o.isNull("duration")) "" else o.optString("duration").trim()
            CourseInfo(c.id, c.number, c.title,
                if (slug.isNotBlank() && Regex("^[a-z0-9-]+$").matches(slug)) "$COURSES_PAGE/$slug" else COURSES_PAGE,
                summary.replace(Regex("\\s+"), " ").take(400), duration.take(60))
        }
    } catch (_: Exception) { emptyList() }

    private fun courseName(c: CourseInfo) = "Course ${c.number}: ${c.title}"

    private fun nextSession(prefs: Prefs, c: CourseInfo): String? = try {
        if (!Timetable.usable(prefs.knowSessionsJson, prefs.knowLiveAt, System.currentTimeMillis())) null
        else {
            val entries = Timetable.entries(Timetable.parseSessions(prefs.knowSessionsJson),
                Timetable.parseCourses(prefs.knowCoursesJson), Timetable.today())
            val e = entries.firstOrNull { it.number == c.number }
            e?.upcoming?.firstOrNull()?.format(DATE_FMT) ?: "no date published yet"
        }
    } catch (_: Exception) { null }

    // ---------------- who gets which buttons ----------------

    fun buttonsFor(ctx: Context, prefs: Prefs, chat: ChatStore.Chat?): List<String> {
        val key = chat?.key ?: ""
        return CustomerButtons.setFor(chat?.segment ?: CustomerButtons.SEG_EXISTING, prefs.cbOverrideFor(key),
            CustomerButtons.parseList(prefs.cbSetNew), CustomerButtons.parseList(prefs.cbSetExisting),
            CustomerButtons.parseList(prefs.cbAvailable))
    }

    fun loginAllowed(ctx: Context, prefs: Prefs, key: String): Boolean {
        val r = registrationFor(ctx, key)
        return CustomerButtons.loginAllowed(r != null, r?.matchStatus, prefs.cbLoginTemplate, r?.svtId)
    }

    private fun windowMs(prefs: Prefs) = prefs.cbWindowMin.coerceIn(5, 24 * 60) * 60_000L

    // ---------------- messages for each button ----------------

    fun menu(ctx: Context, prefs: Prefs, chat: ChatStore.Chat): Reply {
        val items = CustomerButtons.menuItems(buttonsFor(ctx, prefs, chat), loginAllowed(ctx, prefs, chat.key))
        setList(ctx, chat.key, K_MAIN, items)
        return Reply(CustomerButtons.menuText(prefs.cbMenuHeader, items, prefs.cbMenuFooter), logLine = "menu sent")
    }

    // The message for one button (also used by the Customer buttons screen). null = cannot be answered now.
    fun button(ctx: Context, prefs: Prefs, chat: ChatStore.Chat, id: String): Reply? {
        val key = chat.key
        return when (id) {
            CustomerButtons.MENU -> menu(ctx, prefs, chat)
            CustomerButtons.COURSES -> courseList(ctx, prefs, key, "select")
            CustomerButtons.SESSIONS -> sessions(prefs)
            CustomerButtons.CONTENT -> selectedCourse(ctx, key)?.let { content(ctx, prefs, key, it) }
                ?: courseList(ctx, prefs, key, "content")
            CustomerButtons.PAY -> selectedCourse(ctx, key)?.let { pay(ctx, prefs, chat, it) }
                ?: courseList(ctx, prefs, key, "pay")
            CustomerButtons.REGISTER -> startForm(ctx, prefs, key)
            CustomerButtons.LOGIN -> login(ctx, prefs, chat)
            CustomerButtons.OFFICER -> Reply("Thank you. An officer will reply to you here soon.", officer = true,
                logLine = "asked to talk to an officer")
            else -> null
        }
    }

    private fun courseList(ctx: Context, prefs: Prefs, key: String, purpose: String): Reply? {
        val list = courses(prefs)
        if (list.isEmpty()) return null                         // no live course data: the AI answers instead
        setList(ctx, key, K_COURSES, list.map { it.id }, purpose)
        val head = when (purpose) {
            "pay" -> "Which course do you want to pay for? Reply with a number:"
            "content" -> "Which course would you like to see? Reply with a number:"
            "register" -> "Which course? Reply with a number:"
            else -> "Our courses – reply with a number to choose one:"
        }
        return Reply(head + "\n" + list.mapIndexed { i, c -> "${i + 1}. ${courseName(c)}" }.joinToString("\n") +
            "\n\nReply 0 for the main menu.", logLine = "course list sent ($purpose)")
    }

    private fun sessions(prefs: Prefs): Reply {
        val now = System.currentTimeMillis()
        if (!Timetable.usable(prefs.knowSessionsJson, prefs.knowLiveAt, now)) {
            return Reply("The session dates are being updated and will be confirmed shortly. Reply 0 for the main menu.",
                logLine = "next sessions (timetable not available)")
        }
        val entries = try {
            Timetable.entries(Timetable.parseSessions(prefs.knowSessionsJson), Timetable.parseCourses(prefs.knowCoursesJson), Timetable.today())
        } catch (_: Exception) { emptyList() }
        if (entries.isEmpty()) return Reply("No sessions are published right now. Reply 0 for the main menu.", logLine = "next sessions (none)")
        val lines = entries.joinToString("\n") { e ->
            val name = if (e.number != null) "Course ${e.number}: ${e.title}" else e.title
            "• $name – " + (e.upcoming.firstOrNull()?.format(DATE_FMT) ?: "no date published yet")
        }
        return Reply("Next sessions:\n$lines\n\nReply 0 for the main menu.", logLine = "next sessions sent")
    }

    private fun content(ctx: Context, prefs: Prefs, key: String, courseId: String): Reply? {
        val c = courses(prefs).firstOrNull { it.id == courseId } ?: return null
        val sb = StringBuilder(courseName(c))
        if (c.summary.isNotBlank()) sb.append('\n').append(c.summary)
        if (c.duration.isNotBlank()) sb.append("\nDuration: ").append(c.duration)
        nextSession(prefs, c)?.let { sb.append("\nNext session: ").append(it) }
        sb.append("\nDetails and fee: ").append(c.url)
        val avail = CustomerButtons.parseList(prefs.cbAvailable)
        val opts = listOf(CustomerButtons.PAY, CustomerButtons.REGISTER).filter { it in avail } + CustomerButtons.MENU
        setList(ctx, key, K_OPTIONS, opts)
        selectCourse(ctx, key, courseId)
        sb.append("\n\n").append(opts.mapIndexed { i, id ->
            "${i + 1}. " + if (id == CustomerButtons.PAY) "Pay now" else CustomerButtons.label(id) }.joinToString("\n"))
        return Reply(sb.toString(), logLine = "course content sent (${courseName(c)})")
    }

    // How to pay: your payment link template ({course}, {phone}, {slug}), or the course page when no template is set.
    // There is no extra confirmation step, and no PIN or password is ever asked for in WhatsApp.
    private fun pay(ctx: Context, prefs: Prefs, chat: ChatStore.Chat, courseId: String): Reply? {
        val c = courses(prefs).firstOrNull { it.id == courseId } ?: return null
        val phone = (registrationFor(ctx, chat.key)?.phone ?: chat.number ?: "").filter { it.isDigit() }
        val tpl = prefs.cbPayTemplate.trim()
        val warn = "Enter your PIN or password only on your phone's payment prompt – never send it in WhatsApp."
        setList(ctx, chat.key, K_PAY, listOf(CustomerButtons.MENU))
        selectCourse(ctx, chat.key, courseId)
        val text = if (tpl.isBlank()) {
            "To register and pay for ${courseName(c)}, use the course page:\n${c.url}\n\n$warn"
        } else {
            val link = CustomerButtons.fill(tpl, mapOf("course" to c.title, "phone" to phone,
                "slug" to c.url.substringAfterLast('/')), { Uri.encode(it) })
            "Pay for ${courseName(c)}:\n$link\n\n$warn"
        }
        return Reply(text, logLine = "payment link sent (${courseName(c)})")
    }

    private fun login(ctx: Context, prefs: Prefs, chat: ChatStore.Chat): Reply {
        val r = registrationFor(ctx, chat.key)
        if (r == null || !CustomerButtons.loginAllowed(true, r.matchStatus, prefs.cbLoginTemplate, r.svtId)) {
            return Reply("Login is available once your registration is confirmed. Reply REGISTER to register, " +
                "or OFFICER to talk to an officer.", logLine = "login refused (not registered and matched)")
        }
        val link = CustomerButtons.fill(prefs.cbLoginTemplate.trim(), mapOf("svt_id" to r.svtId,
            "phone" to r.phone.filter { it.isDigit() }), { Uri.encode(it) })
        return Reply("Your portal: $link", logLine = "login link sent")
    }

    // ---------------- the customer replied ----------------

    // Sensitive text (an ID number typed during registration) is masked before it is logged or stored
    fun maskForLog(ctx: Context, chatKey: String, text: String): String {
        val f = stateOf(ctx, chatKey)?.optJSONObject("form") ?: return text
        return if (f.optString("step") == F_ID) CustomerButtons.maskDigits(text).let {
            if (it == text && text.trim().length in 6..20) "[ID number hidden]" else it
        } else text
    }

    // null = not a customer-button reply: the normal AI reply goes ahead
    fun handle(ctx: Context, prefs: Prefs, chat: ChatStore.Chat, text: String, firstContact: Boolean): Reply? {
        val key = chat.key
        val now = System.currentTimeMillis()
        val st = stateOf(ctx, key)
        // 1. registration form in progress
        val form = st?.optJSONObject("form")
        if (st != null && form != null) {
            if (now - form.optLong("at") < FORM_MAX_AGE_MS) return formStep(ctx, prefs, chat, form, text)
            st.remove("form"); saveState(ctx, key, st)
        }
        // 2. a number answering the last list sent to this chat (only while it is recent)
        val kind = st?.optString("kind") ?: ""
        val at = st?.optLong("at") ?: 0L
        val recent = CustomerButtons.isRecent(at, now, windowMs(prefs))
        val num = CustomerButtons.numberChoice(text)
        if (recent && kind == K_PAY && CustomerButtons.looksLikePin(text)) {
            return Reply("Please never send your PIN or password here. Enter it only on your phone's payment prompt.",
                logLine = "PIN-like message after a payment link (warned; not repeated)")
        }
        if (recent && num != null && kind.isNotEmpty()) {
            if (num == 0) return menu(ctx, prefs, chat)
            val items = jsonList(st?.optJSONArray("items"))
            val picked = CustomerButtons.pick(text, items, at, now, windowMs(prefs))
                ?: return Reply("Please reply with a number from the list (1–${items.size}), or 0 for the main menu.",
                    logLine = "number $num not on the list")
            if (kind == K_COURSES) {
                selectCourse(ctx, key, picked)
                return when (st?.optString("purpose")) {
                    "pay" -> pay(ctx, prefs, chat, picked)
                    "content" -> content(ctx, prefs, key, picked)
                    "register" -> startForm(ctx, prefs, key)
                    else -> content(ctx, prefs, key, picked)
                }
            }
            return button(ctx, prefs, chat, picked)
        }
        // 3. a keyword (Main menu, Register, …) for a button this customer has
        CustomerButtons.keywordButton(text, buttonsFor(ctx, prefs, chat))?.let { id ->
            return button(ctx, prefs, chat, id)
        }
        // 4. the first message of a new customer: the menu, when "Send the menu automatically" is on
        if (firstContact && prefs.cbAutoMenu && chat.segment == CustomerButtons.SEG_NEW) return menu(ctx, prefs, chat)
        return null
    }

    private fun jsonList(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    // ---------------- registration form ----------------

    private fun startForm(ctx: Context, prefs: Prefs, key: String): Reply {
        val o = stateOf(ctx, key) ?: JSONObject()
        val course = selectedCourse(ctx, key)?.let { id -> courses(prefs).firstOrNull { it.id == id } }
        o.put("form", JSONObject().put("step", F_NAME).put("at", System.currentTimeMillis())
            .put("course", course?.let { courseName(it) } ?: ""))
        saveState(ctx, key, o)
        return Reply("Registration (reply CANCEL any time to stop).\nWhat is your full name?", logLine = "registration started")
    }

    private fun formStep(ctx: Context, prefs: Prefs, chat: ChatStore.Chat, f: JSONObject, text: String): Reply {
        val key = chat.key
        val t = text.trim()
        fun save(next: String, msg: String, log: String = "registration: $next"): Reply {
            f.put("step", next).put("at", System.currentTimeMillis())
            val o = stateOf(ctx, key) ?: JSONObject()
            saveState(ctx, key, o.put("form", f))
            return Reply(msg, logLine = log)
        }
        if (CustomerButtons.isCancel(t)) {
            val o = stateOf(ctx, key) ?: JSONObject()
            o.remove("form"); saveState(ctx, key, o)
            return Reply("Registration stopped. Reply 0 or MENU for the main menu.", logLine = "registration cancelled")
        }
        val list = courses(prefs)
        fun courseQuestion(): String =
            if (list.isEmpty()) "Which course do you want to join?"
            else "Which course? Reply with a number:\n" + list.mapIndexed { i, c -> "${i + 1}. ${courseName(c)}" }.joinToString("\n")
        return when (f.optString("step")) {
            F_NAME -> if (!CustomerButtons.validName(t)) save(F_NAME, "Please type your full name.")
                else { f.put("name", t.take(80))
                    val pre = f.optString("course")
                    if (pre.isNotBlank()) save(F_COURSE, "Course: $pre\nReply 1 to keep it, or reply 2 to choose another course.")
                    else save(F_COURSE, courseQuestion()) }
            F_COURSE -> {
                val pre = f.optString("course")
                val n = CustomerButtons.numberChoice(t)
                when {
                    pre.isNotBlank() && f.optBoolean("choosing").not() && n == 1 -> save(F_EMAIL, "Your email address?")
                    pre.isNotBlank() && f.optBoolean("choosing").not() && n == 2 -> { f.put("choosing", true); save(F_COURSE, courseQuestion()) }
                    list.isNotEmpty() && n != null && n in 1..list.size -> { f.put("course", courseName(list[n - 1]))
                        selectCourse(ctx, key, list[n - 1].id); save(F_EMAIL, "Your email address?") }
                    list.isEmpty() && t.length >= 3 -> { f.put("course", t.take(100)); save(F_EMAIL, "Your email address?") }
                    else -> save(F_COURSE, "Please reply with a number from the list.\n" + courseQuestion())
                }
            }
            F_EMAIL -> if (!CustomerButtons.validEmail(t)) save(F_EMAIL, "That email does not look right. Please type it again (for example name@gmail.com).")
                else { f.put("email", t.lowercase())
                    val wa = chat.number?.let { CustomerButtons.normalizePhone(it) }
                    if (wa != null) { f.put("wa", wa); save(F_PHONE, "Your phone number? Reply 1 to use this WhatsApp number ($wa), or type another number.") }
                    else save(F_PHONE, "Your phone number? (for example 0712 345 678)") }
            F_PHONE -> {
                val wa = f.optString("wa")
                val p = if (t == "1" && wa.isNotBlank()) wa else CustomerButtons.normalizePhone(t)
                if (p == null) save(F_PHONE, "Please type a phone number, for example 0712 345 678 or +255712345678.")
                else { f.put("phone", p); save(F_NATION, "Are you Tanzanian?\n1. Yes – I will give my NIDA number\n2. No – I will give my passport number") }
            }
            F_NATION -> when (CustomerButtons.numberChoice(t)) {
                1 -> { f.put("nationality", "Tanzanian"); f.put("idType", "nida"); save(F_ID, "Your NIDA number (20 digits)?") }
                2 -> { f.put("nationality", "Other"); f.put("idType", "passport"); save(F_ID, "Your passport number?") }
                else -> save(F_NATION, "Please reply 1 (Tanzanian, NIDA) or 2 (not Tanzanian, passport).")
            }
            F_ID -> {
                val nida = f.optString("idType") == "nida"
                val id = if (nida) CustomerButtons.cleanNida(t) else CustomerButtons.cleanPassport(t)
                if (id == null) save(F_ID, if (nida) "A NIDA number has 20 digits. Please type it again." else "Please type your passport number again (letters and numbers only).",
                    "registration: ID not valid (not stored)")
                else { f.put("idNumber", id)
                    // the summary never repeats the ID number
                    save(F_CONFIRM, "Please check your details:\nName: ${f.optString("name")}\nCourse: ${f.optString("course")}\n" +
                        "Email: ${f.optString("email")}\nPhone: ${f.optString("phone")}\n" +
                        (if (nida) "NIDA number: received" else "Passport number: received") +
                        "\n\nReply 1 to confirm, or 2 to start again.", "registration: ID received (hidden)") }
            }
            F_CONFIRM -> when (CustomerButtons.numberChoice(t)) {
                1 -> {
                    saveRegistration(ctx, Registration(key, f.optString("name"), f.optString("course"), f.optString("email"),
                        f.optString("phone"), f.optString("nationality"), f.optString("idType"), f.optString("idNumber"),
                        System.currentTimeMillis(), CustomerButtons.UNMATCHED, ""))
                    val o = stateOf(ctx, key) ?: JSONObject()
                    o.remove("form"); saveState(ctx, key, o)
                    SvtMatchHook.submit(prefs)          // placeholder: off, calls nothing
                    Reply("Thank you, ${f.optString("name")}. Your registration details are saved. An officer will confirm them " +
                        "and get back to you here.", officerNote = "New registration: ${f.optString("course")}",
                        logLine = "registration saved")
                }
                2 -> startForm(ctx, prefs, key)
                else -> save(F_CONFIRM, "Reply 1 to confirm, or 2 to start again.")
            }
            else -> startForm(ctx, prefs, key)
        }
    }

    // ---------------- registrations (this phone only) ----------------

    private fun regFile(ctx: Context) = File(dir(ctx), REG_FILE)

    private fun toReg(o: JSONObject) = Registration(o.optString("key"), o.optString("name"), o.optString("course"),
        o.optString("email"), o.optString("phone"), o.optString("nationality"), o.optString("idType"),
        o.optString("idNumber"), o.optLong("at"), o.optString("matchStatus").ifBlank { CustomerButtons.UNMATCHED },
        o.optString("svtId"))

    fun saveRegistration(ctx: Context, r: Registration) = synchronized(lock) {
        val all = load(regFile(ctx))
        all.put(r.key, JSONObject().put("key", r.key).put("name", r.name).put("course", r.course).put("email", r.email)
            .put("phone", r.phone).put("nationality", r.nationality).put("idType", r.idType).put("idNumber", r.idNumber)
            .put("at", r.at).put("matchStatus", r.matchStatus).put("svtId", r.svtId))
        regFile(ctx).writeText(all.toString())
    }

    fun registrationFor(ctx: Context, key: String): Registration? = synchronized(lock) {
        load(regFile(ctx)).optJSONObject(key)?.let { toReg(it) }
    }

    fun registrations(ctx: Context): List<Registration> = synchronized(lock) {
        val all = load(regFile(ctx))
        val out = mutableListOf<Registration>()
        all.keys().forEach { k -> all.optJSONObject(k)?.let { out.add(toReg(it)) } }
        out.sortedByDescending { it.at }
    }

    // An officer sets the SVT match status and SVT id (used by the Login link template)
    fun setMatch(ctx: Context, key: String, status: String, svtId: String) = synchronized(lock) {
        val all = load(regFile(ctx))
        val o = all.optJSONObject(key) ?: return@synchronized
        o.put("matchStatus", if (status in CustomerButtons.MATCH_STATUSES) status else CustomerButtons.UNMATCHED)
        o.put("svtId", svtId.trim().take(60))
        regFile(ctx).writeText(all.toString())
    }
}

// Placeholder for matching registrations against SVT data. There is no known SVT API, so this is off by default
// and never makes a network call, even when switched on; it only reports that no service is connected.
object SvtMatchHook {
    fun submit(prefs: Prefs): String =
        if (!prefs.cbSvtHookOn) "off" else "no SVT matching service is connected (nothing was sent)"
}
