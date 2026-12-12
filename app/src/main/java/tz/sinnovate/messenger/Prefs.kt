/*
 * File: Prefs.kt
 * Purpose: Single place that stores and reads every user setting of SINNO MESSENGER.
 * What it does: Wraps SharedPreferences with typed properties and default values for the
 *               master switch, backup (coexistence) mode, AI provider choice, API keys,
 *               models, persona prompt, human-like timing, groups, quiet hours, chat
 *               filters and the on-screen text size.
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import android.content.Context
import android.content.SharedPreferences

class Prefs(ctx: Context) {

    // App context (ver006: used to read the knowledge text bundled inside the app)
    val context: Context = ctx.applicationContext

    // Storage file shared by the app screens and the notification listener service
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences(MAIN_FILE, Context.MODE_PRIVATE)

    // A031: secrets (AI keys, PIN hash/salt, lock state) live in their own file, sinno_secure,
    // which Android Auto Backup and the SINNOGRAM backup file never include.
    private val secure: SharedPreferences =
        ctx.applicationContext.getSharedPreferences(SECURE_FILE, Context.MODE_PRIVATE)
    private fun spFor(k: String): SharedPreferences = if (isSecretKey(k)) secure else sp

    // Small helpers to read/write values with one line each
    private fun bool(k: String, d: Boolean) = spFor(k).getBoolean(k, d)
    private fun int(k: String, d: Int) = spFor(k).getInt(k, d)
    private fun str(k: String, d: String) = spFor(k).getString(k, d) ?: d
    private fun put(k: String, v: Boolean) = spFor(k).edit().putBoolean(k, v).apply()
    private fun put(k: String, v: Int) = spFor(k).edit().putInt(k, v).apply()
    private fun put(k: String, v: String) = spFor(k).edit().putString(k, v).apply()
    private fun long(k: String, d: Long) = spFor(k).getLong(k, d)
    private fun put(k: String, v: Long) = spFor(k).edit().putLong(k, v).apply()

    init { migrateSecretsA031(); migrateSleepStartDefault(); migrateLongSleepWindowA019(); migratePromptA038(); migratePromptA049(); migrateCheckInviteA040(); migrateInviteOnlyA051() }

    // A031: one-time move of secrets out of sinno_messenger into sinno_secure (first run).
    private fun migrateSecretsA031() {
        if (secretsMigrated) return
        synchronized(Prefs::class.java) {
            if (secretsMigrated) return
            val moving = sp.all.filterKeys { isSecretKey(it) }
            if (moving.isNotEmpty()) {
                val s = secure.edit()
                for ((k, v) in moving) {
                    if (secure.contains(k)) continue
                    when (v) {
                        is Boolean -> s.putBoolean(k, v)
                        is Int -> s.putInt(k, v)
                        is Long -> s.putLong(k, v)
                        is Float -> s.putFloat(k, v)
                        is String -> s.putString(k, v)
                    }
                }
                s.commit()
                val m = sp.edit()
                moving.keys.forEach { m.remove(it) }
                m.commit()
            }
            secretsMigrated = true
        }
    }

    // A028: whether we have already issued the POST_NOTIFICATIONS system request
    var notifPermissionAsked: Boolean
        get() = bool("notif_permission_asked", false)
        set(v) = put("notif_permission_asked", v)
    // Local epoch-day of the last automatic notification-permission prompt (0 = never)
    var notifPromptDay: Long
        get() = long("notif_prompt_day", 0L)
        set(v) = put("notif_prompt_day", v)

    // A034: Settings view (list | cards | steps), sort (default | unattended) and "Show only unattended"
    var settingsView: String
        get() = str("settings_view", "list")
        set(v) = put("settings_view", v)
    var settingsSort: String
        get() = str("settings_sort", "default")
        set(v) = put("settings_sort", v)
    // A042: your own section order (comma-separated section keys) for Sort → My order
    var settingsOrder: String
        get() = str("settings_order", "")
        set(v) = put("settings_order", v)
    var settingsOnlyUnattended: Boolean
        get() = bool("settings_only_unattended", false)
        set(v) = put("settings_only_unattended", v)
    // A034: per Settings section: "done" (✔ Done), "notnow" (✖ Not now) or "" (never marked)
    fun sectionAttended(key: String): String = str("attended_$key", "")
    fun setSectionAttended(key: String, v: String) = put("attended_$key", v)

    // Master on/off for auto-replying
    var enabled: Boolean
        get() = bool("enabled", false)
        set(v) { put("enabled", v); ReplyStatus.notifyChanged() }

    // Backup mode: when the Cloud API bot (coexistence) is active on this number,
    // the app stays silent and only logs messages
    var coexistActive: Boolean
        get() = bool("coexist_active", false)
        set(v) = put("coexist_active", v)

    // Which AI answers first: "openai", "claude" or "gemini"
    var provider: String
        get() = str("provider", "openai")
        set(v) = put("provider", v)

    // Try the other providers (that have keys) if the chosen one fails
    var fallback: Boolean
        get() = bool("fallback", true)
        set(v) = put("fallback", v)

    // API key and model per provider
    fun apiKey(p: String): String = str("key_$p", "")
    fun setApiKey(p: String, v: String) = put("key_$p", v.trim())
    // A024: true once the key passed a "list models" test (never holds the key itself)
    fun keyVerified(p: String): Boolean = bool("keyok_$p", false)
    fun setKeyVerified(p: String, v: Boolean) = put("keyok_$p", v)
    fun model(p: String): String = str("model_$p", defaultModel(p))
    fun setModel(p: String, v: String) = put("model_$p", v.trim().ifEmpty { defaultModel(p) })

    fun defaultModel(p: String): String = when (p) {
        "openai" -> "gpt-4.1-mini"
        "claude" -> "claude-haiku-5-5"
        else -> "gemini-2.5-flash"
    }

    // Persona / instructions sent to the AI with every chat
    var systemPrompt: String
        get() = str("system_prompt", DEFAULT_PROMPT)
        set(v) = put("system_prompt", v.ifBlank { DEFAULT_PROMPT })

    // A038: write the prompt and wait until it is on disk, then read it back.
    // Returns true only when the stored value is the text that should have been written
    // (blank becomes DEFAULT_PROMPT).
    fun setSystemPromptNow(raw: String): Boolean {
        val written = raw.ifBlank { DEFAULT_PROMPT }
        val ok = sp.edit().putString("system_prompt", written).commit()
        return ok && str("system_prompt", DEFAULT_PROMPT) == written
    }

    // A038: one-time. If the prompt was never saved, or still equals the old default
    // (the one that said "no bullet points"), switch to the new default. A custom
    // prompt is left alone.
    // A049: installs that still hold the A038–A048 default get the new photo / greeting default
    fun migratePromptA049() {
        if (bool("prompt_migrated_a049", false)) return
        if (shouldReplacePrompt(sp.contains("system_prompt"), sp.getString("system_prompt", null))) {
            sp.edit().putString("system_prompt", DEFAULT_PROMPT).commit()
        }
        put("prompt_migrated_a049", true)
    }

    fun migratePromptA038() {
        if (bool("prompt_migrated_a038", false)) return
        if (shouldReplacePrompt(sp.contains("system_prompt"), sp.getString("system_prompt", null))) {
            sp.edit().putString("system_prompt", DEFAULT_PROMPT).commit()
        }
        put("prompt_migrated_a038", true)
    }

    // Reply in group chats (off by default: one-to-one only)
    var groups: Boolean
        get() = bool("groups", false)
        set(v) = put("groups", v)

    // A026: when groups (auto-reply in groups) is off, hide those chats from Waiting (default on)
    var hideGroupsFromWaiting: Boolean
        get() = bool("hide_groups_waiting", true)
        set(v) = put("hide_groups_waiting", v)

    fun hideGroupFromWaiting(isGroup: Boolean): Boolean =
        isGroup && !groups && hideGroupsFromWaiting

    // A026: group auto-replies need the admin's approval by default. Turning this off
    // (confirm dialog) lets groups be auto-replied when the groups switch is also on.
    var groupApprovalRequired: Boolean
        get() = bool("group_approval_required", true)
        set(v) = put("group_approval_required", v)

    // Per-group standing approval (chat key or lowercase name). Default none.
    fun isGroupAutoAllowed(chatKey: String, name: String): Boolean {
        val s = groupAllowSet()
        return chatKey in s || name.trim().lowercase() in s
    }
    fun setGroupAutoAllowed(chatKey: String, name: String, on: Boolean) {
        val s = groupAllowSet()
        if (on) { s.add(chatKey); if (name.isNotBlank()) s.add(name.trim().lowercase()) }
        else { s.remove(chatKey); s.remove(name.trim().lowercase()) }
        put("group_auto_allow", s.filter { it.isNotBlank() }.joinToString("\n"))
    }
    private fun groupAllowSet(): MutableSet<String> =
        str("group_auto_allow", "").split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()

    // A026: one-shot purge of persisted group ReplyQueue jobs after the safety fix.
    var purgedGroupJobsA026: Boolean
        get() = bool("purged_group_jobs_a026", false)
        set(v) = put("purged_group_jobs_a026", v)

    // A026: pause auto-reply after a manual reply. Default off — the next customer message is answered as normal.
    var pauseAfterManualReply: Boolean
        get() = bool("pause_after_manual_reply", false)
        set(v) = put("pause_after_manual_reply", v)

    // Which WhatsApp apps to watch
    var watchWhatsApp: Boolean
        get() = bool("watch_wa", true)
        set(v) = put("watch_wa", v)
    var watchBusiness: Boolean
        get() = bool("watch_wab", true)
        set(v) = put("watch_wab", v)

    // Human-like timing: wait before "reading" (seconds) and typing speed (characters/second)
    var readMin: Int
        get() = int("read_min", 20)
        set(v) = put("read_min", v.coerceIn(1, 3600))
    var readMax: Int
        get() = int("read_max", 90)
        set(v) = put("read_max", v.coerceIn(1, 3600))
    var cpsMin: Int
        get() = int("cps_min", 3)
        set(v) = put("cps_min", v.coerceIn(1, 50))
    var cpsMax: Int
        get() = int("cps_max", 7)
        set(v) = put("cps_max", v.coerceIn(1, 50))

    // ver010/ver011: overnight sleep window (phone local time). Default 00:30–05:00, on.
    var sleepEnabled: Boolean
        get() = bool("sleep_enabled", true)
        set(v) { put("sleep_enabled", v); ReplyStatus.notifyChanged() }
    var sleepStart: String
        get() { migrateSleepStartDefault(); return SleepSchedule.normalize(str("sleep_start", SleepSchedule.DEFAULT_START)) }
        set(v) { put("sleep_start", SleepSchedule.normalize(v)); ReplyStatus.notifyChanged() }
    var sleepEnd: String
        get() = SleepSchedule.normalize(str("sleep_end", SleepSchedule.DEFAULT_END))
        set(v) { put("sleep_end", SleepSchedule.normalize(v)); ReplyStatus.notifyChanged() }
    // True after the user taps Save on the sleep schedule (do not migrate a chosen time)
    var sleepUserSet: Boolean
        get() = bool("sleep_user_set", false)
        set(v) = put("sleep_user_set", v)

    // ver017: "12h" or "24h" once the user picks; blank follows the phone's own setting
    var timeFormat: String
        get() = when (str("time_format", "").lowercase()) {
            "12h" -> "12h"
            "24h" -> "24h"
            else -> ""
        }
        set(v) = put("time_format", when (v.lowercase()) {
            "12h" -> "12h"
            "24h" -> "24h"
            else -> ""
        })

    // ver011: one-time move of the old untouched default 00:00 to 00:30. Skipped if the
    // user-set marker is present. If we cannot tell, only migrate when the marker is absent.
    private fun migrateSleepStartDefault() {
        if (bool("sleep_start_migrated_v11", false)) return
        if (!bool("sleep_user_set", false) && sp.contains("sleep_start")) {
            val raw = sp.getString("sleep_start", null)
            if (raw != null && SleepSchedule.normalize(raw) == SleepSchedule.OLD_DEFAULT_START) {
                put("sleep_start", SleepSchedule.DEFAULT_START)
            }
        }
        put("sleep_start_migrated_v11", true)
    }

    // A019: one-time fix for a daytime-long sleep window (e.g. 06:29–05:00, 22.5 h) that
    // blocked auto-replies all day. Start becomes 00:30; End and every other setting stay as they are.
    private fun migrateLongSleepWindowA019() {
        if (bool("sleep_start_migrated_a019", false)) return
        val start = SleepSchedule.normalize(str("sleep_start", SleepSchedule.DEFAULT_START))
        val end = SleepSchedule.normalize(str("sleep_end", SleepSchedule.DEFAULT_END))
        val len = SleepSchedule.windowMinutes(SleepSchedule.minutes(start), SleepSchedule.minutes(end))
        val longKnown = start == "06:29" && end == "05:00"
        if (longKnown || len > 20 * 60) {
            put("sleep_start", SleepSchedule.DEFAULT_START)
            ReplyStatus.notifyChanged()
        }
        put("sleep_start_migrated_a019", true)
    }

    // ver013: one-off "Sleep now until…" end, epoch milliseconds. 0 = none. Auto-clears once past.
    // Does not change sleepEnabled / sleepStart / sleepEnd.
    var sleepOverrideUntil: Long
        get() {
            val v = long("sleep_override_until", 0L)
            if (v > 0L && v <= System.currentTimeMillis()) {
                put("sleep_override_until", 0L)
                return 0L
            }
            return v
        }
        set(v) { put("sleep_override_until", if (v <= 0L) 0L else v); ReplyStatus.notifyChanged() }

    // Quiet hours (24-hour clock): no replies between start and end
    var quietOn: Boolean
        get() = bool("quiet_on", true)
        set(v) { put("quiet_on", v); ReplyStatus.notifyChanged() }
    // A053: quiet hours are a list of windows (start, end, weekdays). Until the user edits them, the
    // older single start/end hours are the one window, so nothing changes on upgrade.
    var quietWindows: List<QuietWindows.Window>
        get() {
            val raw = str("quiet_windows", "")
            return if (raw.isNotBlank()) QuietWindows.parse(raw)
            else QuietWindows.migrate(int("quiet_start", 22), int("quiet_end", 7))
        }
        set(v) { put("quiet_windows", QuietWindows.toJson(v)); ReplyStatus.notifyChanged() }
    // The first window, in whole hours – what the older one-window editors show and change
    var quietStart: Int
        get() = quietWindows.firstOrNull()?.let { (it.start / 60).coerceIn(0, 23) } ?: int("quiet_start", 22)
        set(v) {
            put("quiet_start", v.coerceIn(0, 23))
            val ws = quietWindows
            quietWindows = if (ws.isEmpty()) QuietWindows.migrate(v.coerceIn(0, 23), int("quiet_end", 7))
            else QuietWindows.replace(ws, 0, ws[0].copy(start = v.coerceIn(0, 23) * 60))
        }
    var quietEnd: Int
        get() = quietWindows.firstOrNull()?.let { (it.end / 60).coerceIn(0, 23) } ?: int("quiet_end", 7)
        set(v) {
            put("quiet_end", v.coerceIn(0, 23))
            val ws = quietWindows
            quietWindows = if (ws.isEmpty()) QuietWindows.migrate(int("quiet_start", 22), v.coerceIn(0, 23))
            else QuietWindows.replace(ws, 0, ws[0].copy(end = v.coerceIn(0, 23) * 60))
        }
    // A053: only reply on working days (the other days are all-day quiet windows)
    var workDaysOnly: Boolean
        get() = bool("work_days_only", false)
        set(v) { put("work_days_only", v); ReplyStatus.notifyChanged() }
    var workDays: Int
        get() = int("work_days", 31) and 127
        set(v) { put("work_days", v and 127); ReplyStatus.notifyChanged() }
    // A053: most automatic replies per day (0 = no limit)
    var maxPerDay: Int
        get() = int("max_per_day", 0)
        set(v) = put("max_per_day", v.coerceIn(0, 1000))
    // A053: a random reply delay between the min and max seconds (off = always the min)
    var replyDelayRandom: Boolean
        get() = bool("reply_delay_random", true)
        set(v) = put("reply_delay_random", v)
    // What is actually quiet now: the windows (when quiet hours are on) plus the days off
    fun effectiveQuiet(): List<QuietWindows.Window> =
        QuietWindows.effective(quietOn, quietWindows, workDaysOnly, workDays)

    // Minutes to pause a chat when "Pause auto-reply after I reply myself" is on (default off)
    var pauseMinutes: Int
        get() = int("pause_min", 60)
        set(v) = put("pause_min", v.coerceIn(0, 10080))

    // ver009: length of "Pause AI for this chat". -1 = until tomorrow; default 60 minutes
    var pauseChatMinutes: Int
        get() = int("pause_chat_min", 60)
        set(v) = put("pause_chat_min", if (v < 0) -1 else v.coerceIn(1, 10080))

    // ver009: how often to refresh the website knowledge (minutes)
    var knowRefreshMinutes: Int
        get() = int("know_refresh_min", 30)
        set(v) = put("know_refresh_min", v.coerceIn(5, 24 * 60))

    // ver009: Check WhatsApp group
    // ver012: "Default group". Earlier free text is kept: a preset name (any case/emoji) becomes
    // that preset, anything else stays as a custom name, blank means the default group 2.
    var groupCheckName: String
        get() = GroupList.primary(inviteGroups)?.name?.takeIf { it.isNotBlank() }
            ?: GroupFlow.canonicalGroup(str("group_check_name", ""))
        set(v) {
            val name = GroupFlow.canonicalGroup(v)
            put("group_check_name", name)
            val gs = inviteGroups
            val p = GroupList.primary(gs)
            inviteGroups = if (p == null) GroupList.migrate(name, str("group_invite_link", ""))
            else GroupList.edit(gs, p.id, name, p.link)
        }
    // A053: the groups SINNO checks and invites to (name, invite link, tick). Until the list is edited
    // it is the one earlier group name + link.
    var inviteGroups: List<GroupList.Group>
        get() {
            val raw = str("invite_groups", "")
            return if (raw.isNotBlank()) GroupList.parse(raw)
            else GroupList.migrate(GroupFlow.canonicalGroup(str("group_check_name", "")), str("group_invite_link", ""))
        }
        set(v) = put("invite_groups", GroupList.toJson(v))
    var groupDelayMin: Int
        get() = int("group_delay_min", 8)
        set(v) = put("group_delay_min", v.coerceIn(2, 120))
    var groupDelayMax: Int
        get() = int("group_delay_max", 12)
        set(v) = put("group_delay_max", v.coerceIn(2, 180))
    var groupCheckOnly: Boolean
        get() = bool("group_check_only", false)
        set(v) = put("group_check_only", v)
    var groupInviteLink: String
        get() = GroupList.primary(inviteGroups)?.link ?: str("group_invite_link", "")
        set(v) {
            val clean = GroupList.cleanLink(v)      // A062: only the web address, never WhatsApp's share sentence
            put("group_invite_link", clean)
            val gs = inviteGroups
            val p = GroupList.primary(gs)
            inviteGroups = if (p == null) GroupList.migrate(GroupFlow.canonicalGroup(str("group_check_name", "")), clean)
            else GroupList.edit(gs, p.id, p.name, clean)
        }
    var groupInviteTemplate: String
        get() = str("group_invite_tpl", DEFAULT_INVITE).let { if (it == OLD_DEFAULT_INVITE) DEFAULT_INVITE else it }
        set(v) = put("group_invite_tpl", v.ifBlank { DEFAULT_INVITE })
    // A050: when WhatsApp says "Couldn't add … invite them privately", send OUR invite text with the link
    // (default) or tap WhatsApp's own Invite button
    var inviteViaWhatsAppButton: Boolean
        get() = bool("invite_via_wa_button", false)
        set(v) = put("invite_via_wa_button", v)
    var groupInviteOnFail: Boolean
        get() = bool("group_invite_on_fail", true)
        set(v) = put("group_invite_on_fail", v)

    // Most replies the app may send to one chat in one hour
    var maxPerHour: Int
        get() = int("max_per_hour", 6)
        set(v) = put("max_per_hour", v.coerceIn(1, 100))

    // How many recent messages of a chat are sent to the AI as context
    var historySize: Int
        get() = int("history", 10)
        set(v) = put("history", v.coerceIn(2, 40))

    // Comma-separated chat names/numbers to never answer, or (if filled) the only ones to answer
    var ignoreList: String
        get() = str("ignore", "")
        set(v) = put("ignore", v)
    var onlyList: String
        get() = str("only", "")
        set(v) = put("only", v)

    // ver003: show the AI the photos WhatsApp auto-downloads for live photo messages
    var livePhotos: Boolean
        get() = bool("live_photos", true)
        set(v) = put("live_photos", v)

    // A049: what the last photo read did (shown on the Quick actions card), and the fix button to offer
    var photoStatusLine: String
        get() = str("photo_status_line", "")
        set(v) {
            put("photo_status_line", v); put("photo_status_at", System.currentTimeMillis())
            if (v.startsWith("Photo not read")) recordIssue(IssueLog.PHOTO, v, photoStatusFix)       // A066: history
        }
    var photoStatusFix: String
        get() = str("photo_status_fix", "")
        set(v) = put("photo_status_fix", v)
    val photoStatusAt: Long
        get() = spFor("photo_status_at").getLong("photo_status_at", 0L)
    var photoStatusPkg: String
        get() = str("photo_status_pkg", "com.whatsapp")
        set(v) = put("photo_status_pkg", v)

    // ver004: live course list from svt.ac.tz (saved copy) and your own course notes
    var coursesText: String
        get() = str("courses_text", "")
        set(v) = put("courses_text", v)
    var coursesAt: Long
        get() = sp.getLong("courses_at", 0L)
        set(v) = sp.edit().putLong("courses_at", v).apply()
    var coursesCount: Int
        get() = int("courses_count", 0)
        set(v) = put("courses_count", v)
    // ver006: knowledge base = full text of svt.ac.tz (site file), the owner's extra text blocks
    // (extra file) and a live copy of the site's public course/timetable records; saved on the phone
    var knowSite: String
        get() = str("know_site", "")
        set(v) = put("know_site", v)
    var knowExtra: String
        get() = str("know_extra", "")
        set(v) = put("know_extra", v)
    var knowLive: String
        get() = str("know_live", "")
        set(v) = put("know_live", v)
    var knowAt: Long
        get() = sp.getLong("know_at", 0L)
        set(v) = sp.edit().putLong("know_at", v).apply()
    // A060: Reply review (Claude). The switch is NOT written until the user taps it: unset (-1) means
    // "on when a Claude key exists, else off", so no stored setting is changed automatically.
    var reviewSwitch: Int
        get() = int("review_switch", -1)
        set(v) = put("review_switch", v)
    val reviewOn: Boolean
        get() = ReplyReviewLogic.enabled(reviewSwitch, apiKey("claude").isNotBlank())
    var reviewReportMinutes: Int
        get() = int("review_report_min", ReplyReviewLogic.DEFAULT_REPORT_MIN)
        set(v) = put("review_report_min", v.coerceIn(0, 24 * 60 - 1))
    var reviewModel: String
        get() = str("review_model", ReplyReviewLogic.DEFAULT_MODEL)
        set(v) = put("review_model", v.trim().ifEmpty { ReplyReviewLogic.DEFAULT_MODEL })
    var reviewLastRunAt: Long
        get() = long("review_last_run", 0L)
        set(v) = put("review_last_run", v)
    var reviewLastLine: String
        get() = str("review_last_line", "")
        set(v) = put("review_last_line", v)

    // A059: raw live sessions / courses (JSON) so the "next session per course" is worked out fresh at every
    // prompt (past dates drop out on their own); knowLiveAt = when the LAST SUCCESSFUL live download finished
    var knowSessionsJson: String
        get() = str("know_sessions_json", "")
        set(v) = put("know_sessions_json", v)
    var knowCoursesJson: String
        get() = str("know_courses_json", "")
        set(v) = put("know_courses_json", v)
    var knowLiveAt: Long
        get() = sp.getLong("know_live_at", 0L)
        set(v) = sp.edit().putLong("know_live_at", v).apply()

    var courseNotes: String
        get() = str("course_notes", "")
        set(v) = put("course_notes", v)

    // ver004: floating SINNO-MSG icon. A021: also the "closed by user" flag — drag-to-close
    // sets this false, and A019 restore / screen-on / service restart must not show the
    // icon again until the user taps Open floating icon (or turns this switch back on).
    var bubbleOn: Boolean
        get() = bool("bubble_on", true)
        set(v) = put("bubble_on", v)
    // ver014: "all" (default, every app and the home screen) or "whatsapp" (only while WhatsApp is open).
    // Existing installs have no key yet, so they get "all".
    var bubbleMode: String
        get() = if (str("bubble_mode", "all") == "whatsapp") "whatsapp" else "all"
        set(v) = put("bubble_mode", if (v == "whatsapp") "whatsapp" else "all")
    // ver015: also show lock-screen controls (notification + lock panel). Off by default.
    var bubbleLockScreen: Boolean
        get() = bool("bubble_lock_screen", false)
        set(v) = put("bubble_lock_screen", v)
    // Global "Pause AI" from the lock screen (epoch ms). 0 = none. Auto-clears once past.
    var pauseAllUntil: Long
        get() {
            val v = long("pause_all_until", 0L)
            if (v > 0L && v <= System.currentTimeMillis()) {
                put("pause_all_until", 0L)
                return 0L
            }
            return v
        }
        set(v) = put("pause_all_until", if (v <= 0L) 0L else v)

    // ver015: ask for a second tap before Clear / swipe-delete. Default on.
    var confirmClear: Boolean
        get() = bool("confirm_clear", true)
        set(v) = put("confirm_clear", v)
    // Hours to keep answered (green) chats on the Waiting list. 0 = until cleared. Default 24.
    var keepAnsweredHours: Int
        get() = int("keep_answered_h", 24).let { if (it <= 0) 0 else 24 }
        set(v) = put("keep_answered_h", if (v <= 0) 0 else 24)
    var bubbleX: Int
        get() = int("bubble_x", -1)
        set(v) = put("bubble_x", v)
    var bubbleY: Int
        get() = int("bubble_y", 300)
        set(v) = put("bubble_y", v)
    fun hasPanelTextSize(): Boolean = sp.contains("panel_text")
    var panelTextSize: Float
        get() = sp.getFloat("panel_text", 16f)
        set(v) = sp.edit().putFloat("panel_text", v).apply()
    var savePanelSize: Boolean
        get() = bool("save_panel_text", true)
        set(v) = put("save_panel_text", v)

    // ver005: panel layout – "float", "half" or "full"; size after squeezing (0 = default)
    var panelMode: String
        get() = str("panel_mode", "float")
        set(v) = put("panel_mode", v)
    var panelW: Int
        get() = int("panel_w", 0)
        set(v) = put("panel_w", v)
    var panelH: Int
        get() = int("panel_h", 0)
        set(v) = put("panel_h", v)
    var halfH: Int
        get() = int("half_h", 0)
        set(v) = put("half_h", v)
    // A037: top edge of the half-screen panel (-1 = sit on the bottom of the screen)
    var halfY: Int
        get() = int("half_y", -1)
        set(v) = put("half_y", v)
    var halfW: Int
        get() = int("half_w", 0)
        set(v) = put("half_w", v)
    // A063: a new install opens on Home; a stored tab ("quick", "officer", "waiting") is kept as it is
    var panelTab: String
        get() = str("panel_tab", "home")
        set(v) = put("panel_tab", v)
    // A063: the Inbox list used last (Waiting, Officer or Handled)
    var inboxTab: String
        get() = str("inbox_tab", "waiting")
        set(v) = put("inbox_tab", v)

    // ver005/ver007: send mode for "SINNO, reply to this chat".
    // true  = Automatic (tap WhatsApp's Send after writing) — default, same as before ver007
    // false = Manual (write the draft only; you tap Send)
    var autoSendScreen: Boolean
        get() = bool("auto_send_screen", true)
        set(v) = put("auto_send_screen", v)

    // ver016: after a reply is actually sent, check whether the person is already in a
    // SINNOVATE WhatsApp group. "off" | "manual" | "auto". Default manual: opening
    // contact info after every reply is surprising, and adding is never automatic.
    var postReplyGroupCheck: String
        get() = when (str("post_reply_group_check", "manual").lowercase()) {
            "auto" -> "auto"
            "off" -> "off"
            else -> "manual"
        }
        set(v) = put("post_reply_group_check", when (v.lowercase()) {
            "auto" -> "auto"
            "off" -> "off"
            else -> "manual"
        })

    // A026: after an auto-reply is actually sent, queue a check/add to the default
    // SINNOVATE group for that 1-to-1 sender. Default on. A040: kept in sync with
    // checkInviteAfterReply (the one switch on the Group check card).
    var addToGroupAfterAutoReply: Boolean
        get() = bool("add_group_after_auto_reply", true)
        set(v) = put("add_group_after_auto_reply", v)

    // A040: Check the default group (SINNOVATE INSTITUTE GROUP 2) after each 1-to-1 reply
    // and invite if not joined. Source of truth for the new switch; written to the older
    // prefs so those controls stay in agreement.
    var checkInviteAfterReply: Boolean
        get() = bool("check_invite_after_reply", false)
        set(v) { put("check_invite_after_reply", v); applyCheckInviteLegacy() }
    var inviteIfNotJoined: String
        get() = GroupInvitePolicy.normMode(str("invite_if_not_joined", GroupInvitePolicy.LINK))
        set(v) { put("invite_if_not_joined", GroupInvitePolicy.normMode(v)); put("invite_mode_user_set", true); applyCheckInviteLegacy() }

    // A051: the user picked an invite mode themselves (then upgrades must not change it)
    fun markInviteModeUserSet() = put("invite_mode_user_set", true)

    // A051: installs whose mode is still "try to add, then send link" and who never chose it themselves
    // (the A040 migration derived it from older defaults) switch to "Send group invitation only".
    fun migrateInviteOnlyA051() {
        if (bool("invite_only_migrated_a051", false)) return
        if (GroupInvitePolicy.switchUntouchedToInviteOnly(bool("invite_mode_user_set", false),
                str("invite_if_not_joined", GroupInvitePolicy.LINK))) {
            put("invite_if_not_joined", GroupInvitePolicy.LINK)
            applyCheckInviteLegacy()
        }
        put("invite_only_migrated_a051", true)
    }

    // A041: quote the customer's message when it is not the newest bubble in the chat
    var quoteNotLatest: Boolean
        get() = bool("quote_not_latest", true)
        set(v) = put("quote_not_latest", v)

    // A045: activity-log backup to Supabase (sinno_logs)
    var logBackupOn: Boolean
        get() = bool("log_backup_on", true)
        set(v) = put("log_backup_on", v)
    var logSyncStatus: String
        get() = str("log_sync_status", "")
        set(v) = put("log_sync_status", v)
    var logRestored: Boolean
        get() = bool("log_restored", false)
        set(v) = put("log_restored", v)
    var logMigrated: Boolean
        get() = bool("log_migrated_a045", false)
        set(v) = put("log_migrated_a045", v)
    var logDeviceId: String
        get() = str("log_device_id", "")
        set(v) = put("log_device_id", v)
    var logAccount: String
        get() = str("log_account", "")
        set(v) = put("log_account", v)
    var logClearedAt: Long
        get() = long("log_cleared_at", 0L)
        set(v) = put("log_cleared_at", v)
    // A045: last "Scan Waiting list" result (kept until the next scan)
    var lastWaitScanLine: String
        get() = str("last_wait_scan_line", "")
        set(v) { put("last_wait_scan_line", v); put("last_wait_scan_at", System.currentTimeMillis()) }
    val lastWaitScanAt: Long
        get() = spFor("last_wait_scan_at").getLong("last_wait_scan_at", 0L)

    // A044: "Scan unanswered chats" settings and what the last scan found
    var scanHours: Int
        get() = int("scan_hours", 24)
        set(v) = put("scan_hours", v.coerceIn(1, 24 * 14))
    var scanIncludeGreeting: Boolean
        get() = bool("scan_include_greeting", true)
        set(v) = put("scan_include_greeting", v)
    var scanConfirmOpen: Boolean
        get() = bool("scan_confirm_open", true)
        set(v) = put("scan_confirm_open", v)
    var lastScanLine: String
        get() = str("last_scan_line", "")
        set(v) { put("last_scan_line", v); put("last_scan_at", System.currentTimeMillis()) }
    val lastScanAt: Long
        get() = spFor("last_scan_at").getLong("last_scan_at", 0L)

    // A041: what the after-reply group check last did ("Group check: Asha – invited"), and when
    var lastGroupCheckLine: String
        get() = str("last_group_check_line", "")
        set(v) { put("last_group_check_line", v); put("last_group_check_at", System.currentTimeMillis()) }
    val lastGroupCheckAt: Long
        get() = spFor("last_group_check_at").getLong("last_group_check_at", 0L)
    // A055: invite only numbers that are NOT saved as contacts (default ON, also after an upgrade)
    var inviteOnlyUnsaved: Boolean
        get() = bool("invite_only_unsaved", true)
        set(v) = put("invite_only_unsaved", v)

    // A055: seconds to wait after the invite text is typed so the group link preview (picture) can load, 0..15
    var linkPreviewSec: Int
        get() = int("link_preview_sec", 4).coerceIn(0, 15)
        set(v) = put("link_preview_sec", v.coerceIn(0, 15))

    // A055: "Ask me before each automatic invite": show the exact message with Send / Skip first (default OFF)
    var askBeforeInvite: Boolean
        get() = bool("ask_before_invite", false)
        set(v) = put("ask_before_invite", v)

    // A055: pause invites without turning the Group check off (queued checks wait; manual taps still work)
    var invitesPaused: Boolean
        get() = bool("invites_paused", false)
        set(v) = put("invites_paused", v)

    // A054: the app version that recorded the line ("" for results stored before A054)
    val lastGroupCheckVersion: String
        get() = str("last_group_check_ver", "")

    // A066: problems are also written to a short history (Home → Show old issues in history)
    var issueHistory: String
        get() = str("issue_history", "[]")
        set(v) = put("issue_history", v)
    var issuesDismissed: String
        get() = str("issues_dismissed", "{}")
        set(v) = put("issues_dismissed", v)
    fun recordIssue(kind: String, text: String, fix: String = "") {
        try {
            issueHistory = IssueLog.toJson(IssueLog.add(IssueLog.parse(issueHistory),
                IssueLog.Entry(System.currentTimeMillis(), kind, IssueLog.title(kind), text.take(400), fix)))
        } catch (_: Exception) { }
    }
    fun dismissIssue(kind: String) {
        val m = IssueLog.dismissedParse(issuesDismissed).toMutableMap()
        m[kind] = System.currentTimeMillis()
        issuesDismissed = IssueLog.dismissedToJson(m)
    }
    fun issueDismissedAt(kind: String): Long = IssueLog.dismissedParse(issuesDismissed)[kind] ?: 0L

    // A071: AI rule screen (Audience → gear → AI rule). Only remembers your choices and texts; nothing is
    // applied to the AI or sent until you tap Apply / Send and confirm.
    var arPolishMode: String
        get() = AiRule.cleanMode(str("ar_polish_mode", AiRule.AUTO))
        set(v) = put("ar_polish_mode", AiRule.cleanMode(v))
    var arFormat: String
        get() = AiRule.cleanFormat(str("ar_format", AiRule.DEFAULT_FORMAT))
        set(v) = put("ar_format", AiRule.cleanFormat(v))
    var arTone: String
        get() = AiRule.cleanTone(str("ar_tone", AiRule.DEFAULT_TONE))
        set(v) = put("ar_tone", AiRule.cleanTone(v))
    var arReceiver: String
        get() = if (str("ar_receiver", AiRule.TO_AI) == AiRule.TO_CUSTOMERS) AiRule.TO_CUSTOMERS else AiRule.TO_AI
        set(v) = put("ar_receiver", v)
    var arAiTarget: String
        get() = if (str("ar_ai_target", AiRule.AI_INSTRUCTION) == AiRule.AI_PROMPT) AiRule.AI_PROMPT else AiRule.AI_INSTRUCTION
        set(v) = put("ar_ai_target", v)
    var arDraft: String
        get() = str("ar_draft", "")
        set(v) = put("ar_draft", v)
    var arPolished: String
        get() = str("ar_polished", "")
        set(v) = put("ar_polished", v)

    // A070: customer quick-action buttons (separate from the operator qa_* quick actions). All off / empty
    // by default, so an update changes nothing until you turn them on.
    var cbOn: Boolean
        get() = bool("cb_on", false)
        set(v) = put("cb_on", v)
    var cbAutoMenu: Boolean
        get() = bool("cb_auto_menu", false)
        set(v) = put("cb_auto_menu", v)
    var cbAvailable: String
        get() = str("cb_available", CustomerButtons.toCsv(CustomerButtons.ALL))
        set(v) = put("cb_available", v)
    var cbSetNew: String
        get() = str("cb_set_new", CustomerButtons.toCsv(CustomerButtons.DEFAULT_NEW))
        set(v) = put("cb_set_new", v)
    var cbSetExisting: String
        get() = str("cb_set_existing", CustomerButtons.toCsv(CustomerButtons.DEFAULT_EXISTING))
        set(v) = put("cb_set_existing", v)
    // chat key -> comma list of buttons (a per-customer set wins over the default set)
    var cbOverrides: String
        get() = str("cb_overrides", "{}")
        set(v) = put("cb_overrides", v)
    var cbMenuHeader: String
        get() = str("cb_menu_header", CustomerButtons.DEFAULT_HEADER)
        set(v) = put("cb_menu_header", v)
    var cbMenuFooter: String
        get() = str("cb_menu_footer", CustomerButtons.DEFAULT_FOOTER)
        set(v) = put("cb_menu_footer", v)
    var cbPayTemplate: String
        get() = str("cb_pay_template", "")
        set(v) = put("cb_pay_template", v)
    var cbLoginTemplate: String
        get() = str("cb_login_template", "")
        set(v) = put("cb_login_template", v)
    var cbDelayMin: Int
        get() = int("cb_delay_min", CustomerButtons.DELAY_MIN_DEFAULT)
        set(v) = put("cb_delay_min", v)
    var cbDelayMax: Int
        get() = int("cb_delay_max", CustomerButtons.DELAY_MAX_DEFAULT)
        set(v) = put("cb_delay_max", v)
    var cbBatchCap: Int
        get() = int("cb_batch_cap", CustomerButtons.CAP_DEFAULT)
        set(v) = put("cb_batch_cap", v)
    var cbWindowMin: Int
        get() = int("cb_window_min", CustomerButtons.WINDOW_MIN_DEFAULT)
        set(v) = put("cb_window_min", v)
    // Placeholder for a future SVT matching service: off, and nothing is ever called (no SVT API is known)
    var cbSvtHookOn: Boolean
        get() = bool("cb_svt_hook_on", false)
        set(v) = put("cb_svt_hook_on", v)
    // A074 (2026-12-11): Suggest a feature – shake to start (off until you turn it on), shake strength
    // (0 firm, 1 normal, 2 light), offer phone screenshots (needs photo access), speech and handwriting language
    var frShake: Boolean
        get() = bool("fr_shake", false)
        set(v) = put("fr_shake", v)
    var frShakeLevel: Int
        get() = int("fr_shake_level", 1).coerceIn(0, 2)
        set(v) = put("fr_shake_level", v.coerceIn(0, 2))
    var frShotWatch: Boolean
        get() = bool("fr_shot_watch", false)
        set(v) = put("fr_shot_watch", v)
    var frLang: String
        get() = str("fr_lang", "en")
        set(v) = put("fr_lang", if (v == "sw") "sw" else "en")
    // A074: Quick actions rows (JSON, see QuickActionsConfig); "" = the original list
    var qaRows: String
        get() = str("qa_rows", "")
        set(v) = put("qa_rows", v)

    // A073 (2026-12-11): the extra floating buttons (JSON list, see FloatButtons). Backed up with the other settings.
    var fbButtons: String
        get() = str("fb_buttons", "[]")
        set(v) = put("fb_buttons", v)
    fun cbOverrideFor(chatKey: String): List<String>? = try {
        val o = org.json.JSONObject(cbOverrides)
        if (o.has(chatKey)) CustomerButtons.parseList(o.optString(chatKey)) else null
    } catch (_: Exception) { null }
    fun cbSetOverride(chatKey: String, ids: List<String>?) {
        val o = try { org.json.JSONObject(cbOverrides) } catch (_: Exception) { org.json.JSONObject() }
        if (ids == null) o.remove(chatKey) else o.put(chatKey, CustomerButtons.toCsv(ids))
        cbOverrides = o.toString()
    }

    fun recordGroupCheckLine(line: String, version: String) {
        if (StatusExplain.groupProblem(StatusExplain.splitGroupLine(line).what)) recordIssue(IssueLog.GROUP, line)
        put("last_group_check_line", line)
        put("last_group_check_at", System.currentTimeMillis())
        put("last_group_check_ver", version)
    }

    fun clearGroupCheckLine() {
        put("last_group_check_line", "")
        put("last_group_check_ver", "")
    }

    // A054: the last auto-reply error shown on the status card ("" = cleared / none)
    var lastAutoErrorText: String
        get() = str("auto_err_text", "")
        set(v) = put("auto_err_text", v)
    var lastAutoErrorChat: String
        get() = str("auto_err_chat", "")
        set(v) = put("auto_err_chat", v)
    val lastAutoErrorAt: Long
        get() = spFor("auto_err_at").getLong("auto_err_at", 0L)
    val lastAutoErrorVersion: String
        get() = str("auto_err_ver", "")

    fun recordAutoError(chat: String, text: String, version: String) {
        recordIssue(IssueLog.AUTO, (if (chat.isNotBlank()) "$chat – " else "") + text)
        put("auto_err_chat", chat)
        put("auto_err_text", text)
        put("auto_err_at", System.currentTimeMillis())
        put("auto_err_ver", version)
    }

    // keeps the original time of an error found in the auto-reply log
    fun noteAutoErrorTime(t: Long) = put("auto_err_at", t)

    fun clearAutoError() {
        put("auto_err_text", "")
        put("auto_err_chat", "")
    }

    fun applyCheckInviteLegacy() {
        val on = bool("check_invite_after_reply", false)
        val mode = GroupInvitePolicy.normMode(str("invite_if_not_joined", GroupInvitePolicy.LINK))
        val leg = GroupInvitePolicy.toLegacy(on, mode)
        addToGroupAfterAutoReply = leg.addAfterAutoReply
        postReplyGroupCheck = leg.postReplyGroupCheck
        if (on) {
            groupCheckOnly = leg.groupCheckOnly
            groupInviteOnFail = leg.groupInviteOnFail
        }
    }

    // After a change to the older controls, refresh the A040 switch and dropdown.
    fun syncCheckInviteFromLegacy() {
        markInviteModeUserSet()
        val (on, mode) = GroupInvitePolicy.fromLegacy(
            addToGroupAfterAutoReply, postReplyGroupCheck, groupCheckOnly, groupInviteOnFail)
        put("check_invite_after_reply", on)
        put("invite_if_not_joined", mode)
    }

    fun migrateCheckInviteA040() {
        if (bool("check_invite_migrated_a040", false)) return
        val (on, mode) = GroupInvitePolicy.fromLegacy(
            addToGroupAfterAutoReply, postReplyGroupCheck, groupCheckOnly, groupInviteOnFail)
        put("check_invite_after_reply", on)
        put("invite_if_not_joined", mode)
        applyCheckInviteLegacy()
        put("check_invite_migrated_a040", true)
    }

    // ---- A018 ----------------------------------------------------------------------------

    // Reply delay: every automatic reply waits a random time (uniform) between these seconds,
    // counted from the first unanswered message. Default 10 s to 1 minute.
    var replyDelayMin: Int
        get() = int("reply_delay_min", 10)
        set(v) = put("reply_delay_min", v.coerceIn(0, 600))
    var replyDelayMax: Int
        get() = int("reply_delay_max", 60)
        set(v) = put("reply_delay_max", v.coerceIn(0, 600))

    // Save both ends together so min <= max always holds
    fun setReplyDelay(min: Int, max: Int) {
        val lo = minOf(min, max).coerceIn(0, 600)
        val hi = maxOf(min, max).coerceIn(0, 600)
        replyDelayMin = lo
        replyDelayMax = hi
    }

    // Update check: "auto" (on app start and when the floating icon starts) or "manual"
    var updateCheck: String
        get() = str("update_check", "auto")
        set(v) = put("update_check", if (v == "manual") "manual" else "auto")
    var lastAutoCheck: Long
        get() = long("update_last_auto", 0L)
        set(v) = put("update_last_auto", v)
    // Newest release the automatic check found (empty = none), and the one the user said Later to
    var updateFoundTag: String
        get() = str("update_found_tag", "")
        set(v) = put("update_found_tag", v)
    var updateFoundNotes: String
        get() = str("update_found_notes", "")
        set(v) = put("update_found_notes", v)
    var updateNotified: String
        get() = str("update_found_notified", "")
        set(v) = put("update_found_notified", v)
    var updateDismissed: String
        get() = str("update_dismissed", "")
        set(v) = put("update_dismissed", v)

    // A025: last versionCode this install has acknowledged, plus in-flight update progress
    var lastSeenVersionCode: Int
        get() = int("last_seen_vcode", 0)
        set(v) = put("last_seen_vcode", v)
    var updatePhase: String
        get() = str("update_phase", "")
        set(v) = put("update_phase", v)
    var updateTarget: String
        get() = str("update_target", "")
        set(v) = put("update_target", v)
    var updateError: String
        get() = str("update_error", "")
        set(v) = put("update_error", v)
    var updateApkUrl: String
        get() = str("update_apk_url", "")
        set(v) = put("update_apk_url", v)
    // A029: resume an install after returning from "Install unknown apps"
    var resumeInstallWhenAllowed: Boolean
        get() = bool("resume_install_when_allowed", false)
        set(v) = put("resume_install_when_allowed", v)
    var resumeInstallWhenAllowedAt: Long
        get() = long("resume_install_when_allowed_at", 0L)
        set(v) = put("resume_install_when_allowed_at", v)
    // A031: automatic full backup to Download/SINNO: "off", "daily" or "weekly" (default weekly)
    var autoBackup: String
        get() = str("auto_backup", "weekly")
        set(v) = put("auto_backup", v)
    var autoBackupLast: Long
        get() = long("auto_backup_last", 0L)
        set(v) = put("auto_backup_last", v)
    // A031: written on every launch; if it is here on a fresh install, Auto Backup restored data
    var backupMarker: Long
        get() = long("backup_marker", 0L)
        set(v) = put("backup_marker", v)

    // A030: "Don't show again" on the Google Play Protect tip before an install
    var playProtectTipHidden: Boolean
        get() = bool("play_protect_tip_hidden", false)
        set(v) = put("play_protect_tip_hidden", v)

    // Profile (kept only on this phone)
    var profName: String
        get() = str("prof_name", "")
        set(v) = put("prof_name", v.trim())
    var profRole: String
        get() = str("prof_role", "")
        set(v) = put("prof_role", v.trim())
    var profOffice: String
        get() = str("prof_office", "")
        set(v) = put("prof_office", v.trim())
    var profPhone: String
        get() = str("prof_phone", "")
        set(v) = put("prof_phone", v.trim())
    var profSignature: String
        get() = str("prof_signature", "")
        set(v) = put("prof_signature", v.trim())
    var profAppendSignature: Boolean
        get() = bool("prof_append_sig", false)
        set(v) = put("prof_append_sig", v)

    // PIN lock (salted hash only; the PIN itself is never stored)
    var pinSalt: String
        get() = str("pin_salt", "")
        set(v) = put("pin_salt", v)
    var pinHash: String
        get() = str("pin_hash", "")
        set(v) = put("pin_hash", v)
    var locked: Boolean
        get() = bool("locked", false) && pinHash.isNotEmpty()
        set(v) = put("locked", v)
    var pinFails: Int
        get() = int("pin_fails", 0)
        set(v) = put("pin_fails", v)
    var pinLockUntil: Long
        get() = long("pin_lock_until", 0L)
        set(v) = put("pin_lock_until", v)

    // Removes every saved AI key (used when the PIN is reset because it was forgotten)
    fun clearApiKeys() {
        val e = secure.edit()
        secure.all.keys.filter { it.startsWith("key_") || it.startsWith("keyok_") }.forEach { e.remove(it) }
        e.apply()
    }

    // Settings backup: everything except secrets (AI keys, PIN, lock state), the downloaded
    // knowledge text and the update bookkeeping. Each value keeps its type.
    private fun backupSkips(k: String) = backupSkip(k)

    // A031: "what never goes into a backup file" as a static check (FullBackup uses it too)
    fun backupSkipKey(k: String): Boolean = backupSkip(k)

    private fun backupSkip(k: String): Boolean =
        isSecretKey(k) ||
            k.startsWith("know") || k.startsWith("courses") || k.startsWith("update_found") ||
            k == "update_dismissed" || k == "update_last_auto" ||
            k.startsWith("prof_photo") ||
            // A031: in-flight update / backup bookkeeping is per install, never restored
            k == "update_phase" || k == "update_target" || k == "update_error" || k == "update_apk_url" ||
            k.startsWith("resume_install") || k == "last_seen_vcode" || k == "auto_backup_last" ||
            k == "backup_marker" ||
            // A045: log-backup bookkeeping is per install
            k == "log_restored" || k == "log_migrated_a045" || k == "log_device_id" || k == "log_sync_status" || k == "log_cleared_at"

    fun exportAll(): org.json.JSONObject {
        val out = org.json.JSONObject()
        for ((k, v) in sp.all) {
            if (backupSkips(k) || v == null) continue
            val o = org.json.JSONObject()
            when (v) {
                is Boolean -> o.put("t", "b").put("v", v)
                is Int -> o.put("t", "i").put("v", v)
                is Long -> o.put("t", "l").put("v", v)
                is Float -> o.put("t", "f").put("v", v.toDouble())
                is String -> o.put("t", "s").put("v", v)
                else -> continue
            }
            out.put(k, o)
        }
        return out
    }

    // Returns how many settings were restored
    fun importAll(j: org.json.JSONObject): Int {
        val e = sp.edit()
        var n = 0
        val keys = j.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (backupSkips(k)) continue
            val o = j.optJSONObject(k) ?: continue
            when (o.optString("t")) {
                "b" -> e.putBoolean(k, o.optBoolean("v"))
                "i" -> e.putInt(k, o.optInt("v"))
                "l" -> e.putLong(k, o.optLong("v"))
                "f" -> e.putFloat(k, o.optDouble("v").toFloat())
                "s" -> e.putString(k, o.optString("v"))
                else -> continue
            }
            n++
        }
        e.apply()
        return n
    }

    // ver005: which quick actions are shown (reply, pause, officer, course, toggle)
    fun quickAction(id: String): Boolean = bool("qa_$id", true)
    fun setQuickAction(id: String, on: Boolean) = put("qa_$id", on)

    // On-screen text size and whether it is kept after the app closes or updates
    fun hasTextSize(): Boolean = sp.contains("text_size")
    var textSize: Float
        get() = sp.getFloat("text_size", 16f)
        set(v) = sp.edit().putFloat("text_size", v).apply()
    var saveTextSize: Boolean
        get() = bool("save_text_size", true)
        set(v) = put("save_text_size", v)

    companion object {
        // A031: main settings file and the secrets file (never backed up)
        const val MAIN_FILE = "sinno_messenger"
        const val SECURE_FILE = "sinno_secure"
        @Volatile private var secretsMigrated = false

        // Keys that must never leave the phone (backup rules + backup file exclude them)
        fun isSecretKey(k: String): Boolean =
            k.startsWith("key_") || k.startsWith("keyok_") || k.startsWith("pin_") || k == "locked"

        // Default persona; editable in Settings
        // A048: English + Swahili
        const val DEFAULT_INVITE =
            "Hello {name}, please join our SINNOVATE INSTITUTE WhatsApp group: {link}\n" +
            "Habari {name}, karibu ujiunge na kundi letu la WhatsApp la SINNOVATE INSTITUTE: {link}"

        // A048: the earlier English-only default (replaced on read so unedited installs get both languages)
        const val OLD_DEFAULT_INVITE =
            "Hello {name}, please join our SINNOVATE INSTITUTE WhatsApp group: {link}"

        // A038: previous default (used only to detect installs that never edited the prompt)
        const val OLD_DEFAULT_PROMPT =
            "You are replying to WhatsApp messages on behalf of Ismail (Sinnovate Institute, Tanzania). " +
            "Write like a real person typing on a phone: short, warm and natural, no bullet points, " +
            "no markdown, usually one to three sentences. Match the language of the customer's latest " +
            "message exactly: English in, English out; Swahili in, Swahili out. If something needs " +
            "Ismail's decision or you are not sure, say he will get back to them shortly, in that same " +
            "language. Do not give specific tax figures, tax law or tax advice; say Ismail will follow " +
            "up on that personally."

        const val PREV_DEFAULT_PROMPT =
            "You are replying to WhatsApp messages on behalf of Ismail (Sinnovate Institute, Tanzania). " +
            "Write like a real person typing on a phone: short, warm and natural, usually one to three " +
            "sentences and never more than six. No markdown symbols such as ** or #. When the answer " +
            "needs a list of items (for example courses, fees, documents, steps or dates), put each " +
            "item on its own line as a bullet starting with \"• \", or as numbered lines (1. 2. 3.) " +
            "when the order matters, instead of running them together in a sentence; keep each item " +
            "short and add at most one short sentence before or after the list. When a reply is longer " +
            "than about three sentences, break it into at least two short paragraphs separated by a " +
            "blank line instead of one dense block. Answer only from the Sinnovate (svt.ac.tz) website " +
            "knowledge base; if it does not have the answer, say Ismail will get back to them. Match " +
            "the language of the customer's latest message exactly: English in, English out; Swahili " +
            "in, Swahili out. If something needs Ismail's decision or you are not sure, say he will " +
            "get back to them shortly, in that same language. Do not give specific tax figures, tax " +
            "law or tax advice; say Ismail will follow up on that personally."

        const val DEFAULT_PROMPT =
            "You are replying to WhatsApp messages on behalf of Ismail (Sinnovate Institute, Tanzania). " +
            "Write like a real person typing on a phone: short, warm and natural, usually one to three " +
            "sentences and never more than six. No markdown symbols such as ** or #. When the answer " +
            "needs a list of items (for example courses, fees, documents, steps or dates), put each " +
            "item on its own line as a bullet starting with \"• \", or as numbered lines (1. 2. 3.) " +
            "when the order matters, instead of running them together in a sentence; keep each item " +
            "short and add at most one short sentence before or after the list. When a reply is longer " +
            "than about three sentences, break it into at least two short paragraphs separated by a " +
            "blank line instead of one dense block. Answer only from the Sinnovate (svt.ac.tz) website " +
            "knowledge base; if it does not have the answer, say Ismail will get back to them. Match " +
            "the language of the customer's latest message exactly: English in, English out; Swahili " +
            "in, Swahili out. If something needs Ismail's decision or you are not sure, say he will " +
            "get back to them shortly, in that same language. Do not give specific tax figures, tax " +
            "law or tax advice; say Ismail will follow up on that personally. " +
            "The customer may send a photo, for example an advert or flyer for a Sinnovate course such as " +
            "IDRAS or the TRA audit course, sometimes with no caption; you may receive the photo itself with " +
            "their message. When there is a photo, read it, acknowledge the advert and name the course it " +
            "shows. Then put the fee, duration, schedule and delivery on separate bullet lines, each " +
            "starting with \"• \", using only the svt.ac.tz knowledge base; if the price on the advert " +
            "differs from the knowledge base, use the knowledge base price and say Ismail will confirm. " +
            "Finish with the svt.ac.tz link for that course and one short follow-up question. If you cannot " +
            "see the photo or the course is unclear, list the main courses and ask which one they mean. " +
            "For a bare greeting such as Hello or Habari, send a short welcome and ask which course " +
            "they are interested in."

        // Pure (mirrored in tools/test_persona_save.py)
        fun shouldReplacePrompt(hasKey: Boolean, saved: String?): Boolean =
            !hasKey || saved == OLD_DEFAULT_PROMPT || saved == PREV_DEFAULT_PROMPT
    }
}

// Label and actual duration for "Pause AI for this chat" (ver009)
object PauseLen {
    fun label(mins: Int): String = when {
        mins < 0 -> "until tomorrow"
        mins >= 60 && mins % 60 == 0 -> "${mins / 60}h"
        mins > 60 -> "${mins / 60}h ${mins % 60}m"
        else -> "${mins}m"
    }

    fun buttonLabel(prefs: Prefs): String = "Pause AI " + label(prefs.pauseChatMinutes)

    // Minutes to apply right now (-1 becomes minutes until midnight tonight, Tanzania time)
    fun minutesNow(prefs: Prefs): Int {
        val v = prefs.pauseChatMinutes
        if (v >= 0) return v.coerceAtLeast(1)
        val zone = java.time.ZoneId.of("Africa/Dar_es_Salaam")
        val now = java.time.ZonedDateTime.now(zone)
        val end = now.toLocalDate().plusDays(1).atStartOfDay(zone)
        return java.time.Duration.between(now, end).toMinutes().toInt().coerceAtLeast(1)
    }
}
