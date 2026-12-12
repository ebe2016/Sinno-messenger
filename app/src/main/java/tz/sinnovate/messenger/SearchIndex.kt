/*
 * File: SearchIndex.kt
 * Purpose: What the 🔍 Search from the floating button (A075) can find, and how well each thing matches.
 * What it does: Four groups, shown under their own headers in this order:
 *               - Places: every Settings section, the app's tabs (Home, Inbox › Waiting / Officer / Handled,
 *                 Actions, Posts, Select & Sender, Audience) and screens (Customer buttons, Floating buttons, Suggest
 *                 a feature, Profile, Import chats). Each has a path ("Settings › Floating icon over WhatsApp") and
 *                 words to match: its title, its path, the help texts of what is inside it, and Settings-search
 *                 synonyms ("night" finds Sleep schedule).
 *               - Chats and contacts: name or number of every chat SINNOGRAM knows.
 *               - Messages: chats whose saved messages contain the words (with a short piece of the message).
 *               - Courses: the live svt.ac.tz courses (number, title, summary).
 *               score() and the matching rules are pure and mirrored by tools/test_search_a075.py.
 * Created: 2026-12-12 (A075)
 */
package tz.sinnovate.messenger

object SearchIndex {
    const val G_PLACES = "Places"
    const val G_CHATS = "Chats and contacts"
    const val G_MESSAGES = "Messages"
    const val G_COURSES = "Courses"
    val GROUPS = listOf(G_PLACES, G_CHATS, G_MESSAGES, G_COURSES)
    const val MAX_PER_GROUP = 25

    // target kinds: "settings:<section tag>", "tab:<NavShell id>", "screen:<id>", "chat:<chat key>", "url:<link>"
    data class Place(val title: String, val path: String, val icon: String, val target: String, val words: String = "")

    data class Hit(val group: String, val icon: String, val title: String, val path: String, val target: String,
                   val score: Int, val extra: String = "")

    // ---------------- the places ----------------
    val PLACES: List<Place> = listOf(
        Place("Home", "App › Home", "🏠", "tab:" + NavShell.TAB_HOME, "start main what needs attention recent results"),
        Place("Waiting", "App › Inbox › Waiting", "📥", "tab:" + NavShell.TAB_WAITING, "inbox unanswered customers waiting new"),
        Place("Officer", "App › Inbox › Officer", "🧑‍💼", "tab:" + NavShell.TAB_OFFICER, "inbox officer hand over human resolve"),
        Place("Handled", "App › Inbox › Handled", "✅", "tab:" + NavShell.TAB_HANDLED, "inbox handled done answered resolved"),
        Place("Actions", "App › Actions", "➕", "tab:" + NavShell.TAB_QUICK, "quick actions pause ai sleep group tools reply course link"),
        Place("Posts", "App › Posts", "📝", "tab:" + NavShell.POSTS, "create post campaign drafts"),
        Place("Select & Sender", "App › Posts › Select & Sender", "📤", "tab:" + NavShell.COLLECTION, "saved posts share send campaign"),
        Place("Audience", "App › Audience", "👥", "tab:" + NavShell.AUDIENCE, "customers pools ai rule contacts list"),
        Place("Customer buttons", "App › Customer buttons", "☰", "screen:customer_buttons", "menu courses next sessions how to pay register login officer numbered"),
        Place("Floating buttons", "Settings › Floating icon › Floating buttons", "🔘", "screen:floating_buttons", "extra buttons overlay long press"),
        Place("Suggest a feature", "Settings › About › Suggest a feature", "💡", "screen:feature", "idea feedback request new feature screenshot"),
        Place("Profile", "App › Profile", "👤", "screen:profile", "account name phone pin lock sign in"),
        Place("Import chats", "App › Import WhatsApp chats", "📂", "screen:import", "export chat txt history import"),
        Place("App updates", "Settings › App updates", "⬆", "settings:updates", "update version install check"),
        Place("Profile & security", "Settings › Profile & security", "👤", "settings:profile", "pin lock backup restore"),
        Place("How the AI should reply", "Settings › How the AI should reply", "✍", "settings:persona", "instructions rules persona tone"),
        Place("Which chats", "Settings › Which chats", "💬", "settings:chats", "groups ignore reply only business"),
        Place("Waiting and Officer lists", "Settings › Waiting and Officer lists", "📑", "settings:lists", "tabs lists clear confirm"),
        Place("Backup mode (Cloud API bot)", "Settings › Backup mode", "☁", "settings:backup", "cloud api bot coexistence"),
        Place("Photos", "Settings › Photos", "📷", "settings:photos", "images pictures live photos"),
        Place("Knowledge for the AI", "Settings › Knowledge for the AI", "📚", "settings:knowledge", "website courses svt knowledge refresh"),
        Place("Floating icon over WhatsApp", "Settings › Floating icon over WhatsApp", "◉", "settings:floating", "bubble overlay icon lock screen whatsapp only"),
        Place("Timing and limits", "Settings › Timing and limits", "⏱", "settings:timing", "delay pause limits per hour"),
        Place("Sleep schedule", "Settings › Sleep schedule", "😴", "settings:sleep", "night sleep wake bedtime"),
        Place("Quiet hours", "Settings › Quiet hours", "🌙", "settings:quiet", "silent mute do not disturb"),
        Place("About", "Settings › About", "ℹ", "settings:about", "version info help"),
        Place("Auto-reply status", "Settings › Auto-reply status", "⏺", "settings:auto_status", "status errors attempts sent today"),
        Place("Text size", "Settings › Text size", "Aa", "settings:text", "font size display zoom"),
        Place("Window size", "Settings › Window size", "▢", "settings:window", "half screen full screen floating card"),
        Place("Auto-reply / Send mode", "Settings › Auto-reply / Send mode", "🤖", "settings:send", "automatic manual draft send mode auto reply on off"),
        Place("Group check", "Settings › Group check", "👥", "settings:group", "whatsapp group invite joined add"),
        Place("AI jobs", "Settings › AI jobs", "🧠", "settings:ai_jobs", "follow up course answers officer hand over"),
        Place("AI setup", "Settings › AI setup", "🔑", "settings:ai", "chatgpt openai claude gemini api key provider connect")
    )

    // Help texts whose key starts with this belong to that place (their words make the place findable)
    val HELP_PREFIX: Map<String, String> = mapOf(
        "fb_" to "screen:floating_buttons", "cb_" to "screen:customer_buttons", "fr_" to "screen:feature",
        "suggest_" to "screen:feature", "group_" to "settings:group", "invite_" to "settings:group",
        "quiet_" to "settings:quiet", "sleep_" to "settings:sleep", "pause_" to "settings:timing",
        "text_" to "settings:text", "window_" to "settings:window", "ai_" to "settings:ai", "update_" to "settings:updates",
        "profile_" to "screen:profile", "inbox_" to "tab:" + NavShell.TAB_WAITING, "post_" to "tab:" + NavShell.POSTS,
        "ar_" to "tab:" + NavShell.AUDIENCE, "send_" to "settings:send", "auto_" to "settings:auto_status",
        "home_" to "tab:" + NavShell.TAB_HOME, "status_" to "settings:auto_status"
    )

    // ---------------- matching (pure) ----------------

    fun norm(s: String): String = s.lowercase().replace(Regex("[^\\p{L}\\p{N}+]+"), " ").trim().replace(Regex(" +"), " ")

    fun digits(s: String): String = s.filter { it.isDigit() }

    /**
     * How well `title` / `words` match the query (0 = no match). Every query word must be found somewhere.
     * 100 title is the query · 80 title starts with it · 60 a title word starts with it · 40 title contains it
     * · 20 found only in the other words. Synonyms (from Settings search) count as found, at 15.
     */
    fun score(query: String, title: String, words: String, synonyms: List<String> = emptyList()): Int {
        val q = norm(query)
        if (q.isEmpty()) return 0
        val t = norm(title)
        val all = t + " " + norm(words)
        val parts = q.split(" ").filter { it.isNotEmpty() }
        val direct = parts.all { p -> all.contains(p) }
        if (!direct) {
            val syn = synonyms.map { norm(it) }.filter { it.isNotEmpty() && it != q }
            return if (syn.any { s -> all.contains(s) }) 15 else 0
        }
        return when {
            t == q -> 100
            t.startsWith(q) -> 80
            t.split(" ").any { it.startsWith(parts.first()) } && parts.all { t.contains(it) } -> 60
            parts.all { t.contains(it) } -> 40
            else -> 20
        }
    }

    // A number query ("0712 345", "+255712") matches phone numbers by digits only
    fun numberMatch(query: String, number: String?): Boolean {
        val q = digits(query)
        if (q.length < 3 || number == null) return false
        val n = digits(number)
        return n.contains(q) || (q.startsWith("0") && n.contains(q.drop(1))) || (q.startsWith("255") && n.contains(q.drop(3)))
    }

    // A short piece of the message around the first hit (for the Messages group)
    fun snippet(text: String, query: String, width: Int = 70): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        val first = norm(query).split(" ").firstOrNull { it.isNotEmpty() } ?: return flat.take(width)
        val i = flat.lowercase().indexOf(first)
        if (i < 0) return flat.take(width) + if (flat.length > width) "…" else ""
        val start = maxOf(0, i - width / 3)
        val end = minOf(flat.length, start + width)
        return (if (start > 0) "…" else "") + flat.substring(start, end) + if (end < flat.length) "…" else ""
    }

    // Best first inside each group; groups in GROUPS order; at most MAX_PER_GROUP each
    fun arrange(hits: List<Hit>): List<Pair<String, List<Hit>>> =
        GROUPS.mapNotNull { g ->
            val list = hits.filter { it.group == g }.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.title.lowercase() })
                .take(MAX_PER_GROUP)
            if (list.isEmpty()) null else g to list
        }

    // ---------------- the search (call off the main thread) ----------------

    fun search(ctx: android.content.Context, prefs: Prefs, query: String): List<Pair<String, List<Hit>>> {
        val q = query.trim()
        if (norm(q).length < 2 && digits(q).length < 3) return emptyList()
        val syn = SettingsQuery.expand(q)
        val hits = mutableListOf<Hit>()

        // Places (+ the help texts that belong to them)
        val helpWords = HashMap<String, StringBuilder>()
        for (k in HelpTexts.keys()) {
            val target = HELP_PREFIX.entries.firstOrNull { k.startsWith(it.key) }?.value ?: continue
            helpWords.getOrPut(target) { StringBuilder() }.append(' ').append(HelpTexts.title(k)).append(' ').append(HelpTexts[k] ?: "")
        }
        for (p in PLACES) {
            val s = score(q, p.title, p.path + " " + p.words + (helpWords[p.target] ?: ""), syn)
            if (s > 0) hits.add(Hit(G_PLACES, p.icon, p.title, p.path, p.target, s))
        }

        // Chats and contacts; Messages
        val store = ChatStore(ctx)
        val people = try { store.allPeople() } catch (_: Exception) { emptyList() }
        var msgHits = 0
        for (ch in people) {
            val byName = score(q, ch.name, "")
            val byNumber = numberMatch(q, ch.number ?: ch.name)
            if (byName > 0 || byNumber) {
                hits.add(Hit(G_CHATS, if (ch.group) "👥" else "💬", ch.name,
                    listOfNotNull(ch.number?.takeIf { it.isNotBlank() }, if (ch.group) "group" else null)
                        .joinToString(" · ").ifBlank { "WhatsApp chat" }, "chat:" + ch.key, maxOf(byName, if (byNumber) 70 else 0)))
            }
            if (msgHits < MAX_PER_GROUP && norm(q).length >= 3) {
                val m = try { store.history(ch.key) } catch (_: Exception) { emptyList() }
                val found = m.lastOrNull { score(q, "", it.text) > 0 }
                if (found != null) {
                    msgHits++
                    hits.add(Hit(G_MESSAGES, if (found.role == "user") "🗨" else "↩", ch.name,
                        "“" + snippet(found.text, q) + "”", "chat:" + ch.key, 20))
                }
            }
        }

        // Courses
        for (c in CustomerFlow.courses(prefs)) {
            val s = score(q, c.title, "course ${c.number} " + c.summary + " " + c.duration)
            if (s > 0) hits.add(Hit(G_COURSES, "📚", "Course ${c.number}: ${c.title}",
                c.url.removePrefix("https://"), "url:" + c.url, s, c.url))
        }
        return arrange(hits)
    }
}
