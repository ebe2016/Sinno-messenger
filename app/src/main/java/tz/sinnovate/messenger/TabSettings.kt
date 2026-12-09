/*
 * File: TabSettings.kt
 * Purpose: Maps each main-screen tab to the Settings sections its gear opens (A025).
 * What it does: The title-bar gear and the i button are contextual: gear shows only the
 *               sections for the tab you are on, and Info starts a walkthrough of that tab.
 *               App-wide settings live under the profile icon. There is no separate Courses
 *               or Groups tab today; those settings are included with Quick actions (the
 *               Course link and Group check buttons live there).
 *
 * Mapping (gear filter → Settings card tags):
 *   Quick actions  ("quick")
 *     auto-reply / send mode, auto-reply status, reply delay & pause, group check,
 *     which chats, photos, knowledge / courses, persona (how the AI should reply),
 *     which quick actions are shown (lists)
 *   Officer        ("officer")
 *     Officer / Waiting lists, confirm-clear & keep-answered (lists), persona,
 *     customers waiting
 *   Waiting        ("waiting")
 *     auto-reply / send mode (including "Add new contacts to group after auto-reply"
 *     and the default group to add to), auto-reply status, reply delay & pause, which chats
 *     (groups switch, "Hide group chats from Waiting when groups are off", ignore /
 *     reply-only lists), quiet hours, sleep, customers waiting, list options.
 *     Nothing app-wide (text size, updates, AI, floating icon, …) — those stay in Profile.
 *   Profile        ("profile")  — opened from the profile icon, not the gear
 *     text size, window size, floating icon, sleep & quiet hours (including 12/24-hour
 *     clock), AI jobs, AI setup (and each provider), app updates (with install progress),
 *     phone permissions, profile & security (PIN, backup / export), activity log / stats,
 *     about / version
 *   App settings   (no filter)  — "App settings" from Profile; search is intact; every section
 *
 * Badge taps: Sleeping / Quiet hours → Profile at sleep / quiet. Auto-reply 😴 / 😊 → Waiting/Quick
 * auto-reply section.
 */
package tz.sinnovate.messenger

object TabSettings {

    const val FILTER_QUICK = "quick"
    const val FILTER_OFFICER = "officer"
    const val FILTER_WAITING = "waiting"
    const val FILTER_PROFILE = "profile"

    val QUICK_SECTIONS = listOf(
        "send", "auto_status", "timing", "group", "chats", "photos", "knowledge", "persona", "lists"
    )
    val OFFICER_SECTIONS = listOf("lists", "waiting", "persona")
    val WAITING_SECTIONS = listOf(
        "send", "auto_status", "timing", "chats", "quiet", "sleep", "waiting", "lists"
    )
    val PROFILE_SECTIONS = listOf(
        "text", "window", "floating", "sleep", "quiet", "ai_jobs", "ai", "ai_provider",
        "updates", "permissions", "profile", "backup", "log", "about"
    )

    fun sectionsFor(filter: String?): List<String>? = when (filter) {
        FILTER_QUICK -> QUICK_SECTIONS
        FILTER_OFFICER -> OFFICER_SECTIONS
        FILTER_WAITING -> WAITING_SECTIONS
        FILTER_PROFILE -> PROFILE_SECTIONS
        else -> null   // null = every section (App settings)
    }

    fun title(filter: String?): String = when (filter) {
        FILTER_QUICK -> "Quick actions settings"
        FILTER_OFFICER -> "Officer settings"
        FILTER_WAITING -> "Waiting settings"
        FILTER_PROFILE -> "Profile"
        else -> "Settings"
    }

    // A063: Home has no settings of its own; its gear opens the Quick actions settings as before
    fun filterForTab(tab: String?): String =
        if (tab.isNullOrBlank() || tab == "home") FILTER_QUICK else if (tab == "handled") FILTER_WAITING else tab

    fun introKey(filterOrTab: String?): String = when (filterOrTab) {
        "home" -> "tab_home"
        "handled" -> "tab_handled"
        FILTER_QUICK, "quick" -> "tab_quick"
        FILTER_OFFICER, "officer" -> "tab_officer"
        FILTER_WAITING, "waiting" -> "tab_waiting"
        FILTER_PROFILE -> "header_profile"
        else -> "info"
    }

    // Which filtered screen a section belongs to (for deep links and badge / drawer targets)
    fun filterOwning(section: String?): String? {
        val s = when (section) {
            "pause" -> "timing"
            "display" -> "text"
            "search" -> null
            else -> section
        } ?: return null
        return when {
            s in PROFILE_SECTIONS -> FILTER_PROFILE
            s in WAITING_SECTIONS || s in QUICK_SECTIONS ->
                if (s in listOf("waiting") && s !in QUICK_SECTIONS) FILTER_WAITING
                else FILTER_QUICK
            s in OFFICER_SECTIONS -> FILTER_OFFICER
            else -> FILTER_PROFILE
        }
    }

    fun include(filter: String?, tag: String): Boolean {
        val set = sectionsFor(filter) ?: return true
        return tag in set
    }
}
