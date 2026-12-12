/*
 * File: SettingsActivity.kt
 * Purpose: Settings screen (opened with the gear icon).
 * What it does: Lets you set the AI provider and fallback, the API key and model for ChatGPT,
 *               Claude and Gemini (with a Test button each), the persona prompt, groups on/off,
 *               which WhatsApp apps to watch, backup mode for the Cloud API bot, human-like
 *               timing, quiet hours, pause and hourly limits, and ignore / reply-only lists.
 *               Each section with saveable fields has its own Save button, grey until that
 *               section is edited. Toggles apply at once. Also holds "Check for update", which
 *               installs new versions from the public GitHub releases repo.
 *               ver003: "Photos" card (live-photo switch and photo permission).
 *               ver004: "Course information" (live svt.ac.tz list + notes) and "Floating icon" cards.
 *               ver008: can be opened with EXTRA_CHECK_UPDATE so the floating panel's
 *               "Check for updates" reuses this screen's Update / permission dialogs.
 *               A019: a keyword search at the top; stronger section headers.
 *               A020: the title-bar gear (app screens and the floating panel) opens this
 *               complete Settings panel in one tap. Every section lives here.
 *               A035: "How the AI should reply" (instructions + Save) moved inside AI setup.
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.ArrayDeque

class SettingsActivity : Activity() {

    companion object {
        const val EXTRA_CHECK_UPDATE = "check_update"

        const val EXTRA_SECTION = "section"
        const val EXTRA_SEARCH = "focus_search"
        const val EXTRA_FILTER = "filter"
        const val EXTRA_START_INSTALL = "start_install"

        // Open Settings and run the existing update check (used by the floating panel gear)
        fun launchCheck(ctx: Context) {
            ctx.startActivity(
                Intent(ctx, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_CHECK_UPDATE, true)
            )
        }

        // Open Settings, optionally scrolled to a section tag (updates, ai, persona, chats,
        // photos, knowledge, floating, timing, sleep, quiet). A025: optional filter limits
        // the screen to one tab (quick / officer / waiting) or to Profile (app-wide settings).
        fun open(ctx: Context, section: String? = null, filter: String? = null) {
            val i = Intent(ctx, SettingsActivity::class.java)
            // A026: SINGLE_TOP|CLEAR_TOP delivers a new filter to an already-running Settings
            // (the A025 bug: a previous full Settings was reused and kept showing every section).
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val sec = when (section) {
                "pause" -> "timing"
                "display" -> "text"
                "search" -> null
                else -> section
            }
            if (section == "search") i.putExtra(EXTRA_SEARCH, true)
            if (!sec.isNullOrBlank()) i.putExtra(EXTRA_SECTION, sec)
            // Always set the extra so a stale unfiltered intent cannot linger
            i.putExtra(EXTRA_FILTER, filter ?: "")
            ctx.startActivity(i)
        }

        // Open the filtered settings for a tab, or Profile. Scrolls to a section when given.
        fun openFilter(ctx: Context, filter: String, section: String? = null) {
            open(ctx, section, filter)
        }

        // A052: open the full App settings screen directly (all sections, searchable), optionally scrolled
        // to a section. Never the Profile steps list. A fresh screen is started so Back returns to where
        // the user was.
        fun openAppSettings(ctx: Context, section: String? = null) {
            val i = Intent(ctx, SettingsActivity::class.java)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val sec = when (section) {
                "pause" -> "timing"
                "display" -> "text"
                else -> section
            }
            if (!sec.isNullOrBlank()) i.putExtra(EXTRA_SECTION, sec)
            i.putExtra(EXTRA_FILTER, "")
            ctx.startActivity(i)
        }

        // Open Profile (app-wide settings). The full searchable Settings stays at open(ctx).
        fun openProfile(ctx: Context, section: String? = null) {
            open(ctx, section, TabSettings.FILTER_PROFILE)
        }

        // Start an install from the overlay / a notification (needs this activity for the confirm)
        fun launchInstall(ctx: Context) {
            ctx.startActivity(
                Intent(ctx, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_FILTER, TabSettings.FILTER_PROFILE)
                    .putExtra(EXTRA_SECTION, "updates")
                    .putExtra(EXTRA_START_INSTALL, true)
            )
        }

        // Open Settings and put the cursor in the search box (title-bar gear / ☰ drawer)
        fun openSearch(ctx: Context) {
            val i = Intent(ctx, SettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_SEARCH, true)
            ctx.startActivity(i)
        }
    }

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private var updateStatusView: TextView? = null
    private var filterArg: String? = null
    // A052: filters of the screens this activity replaced ("" = full App settings); Back walks back through them
    private val filterStack = ArrayDeque<String>()
    private var pendingInstall = false
    private var updateProgressListener: (() -> Unit)? = null
    private var pendingCheck = false
    private var pendingSection: String? = null
    private var pendingSearch = false
    private var searchQuery = ""
    private var draftTextSize: Float? = null
    private var draftSaveSize: Boolean? = null
    private var draftPanelMode: String? = null
    private var previewingSize = false
    private var savedScroll = 0

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (InfoMode.consumeBack()) return
        // A052: this screen replaced another filtered screen in the same activity: go back to it first
        val prev = if (filterStack.isEmpty()) null else filterStack.removeLast()
        if (prev != null) {
            filterArg = prev.ifBlank { null }
            intent?.putExtra(EXTRA_FILTER, prev)
            build()
            return
        }
        super.onBackPressed()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        SectionSave.writeState(outState)
    }

    override fun onDestroy() {
        SetupScanUi.release(this)
        updateProgressListener?.let { UpdateProgress.removeListener(it) }
        updateProgressListener = null

        TextScale.removeListener(this)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SectionSave.readState(savedInstanceState)   // A038: put unsaved drafts back after a rotation / process restart
        prefs = Prefs(this)
        filterArg = intent?.getStringExtra(EXTRA_FILTER)?.ifBlank { null }
        TextScale.bind(this) {
            if (previewingSize) return@bind
            savedScroll = findViewById<android.view.View>(android.R.id.content)
                ?.findViewWithTag<android.widget.ScrollView>("sinno_scroll")?.scrollY ?: 0
            build()
        }
        UpdateProgress.reconcile(this)
        build()
        showInstallStatus(intent)
        if (intent?.getBooleanExtra(EXTRA_CHECK_UPDATE, false) == true) pendingCheck = true
        if (intent?.getBooleanExtra(EXTRA_START_INSTALL, false) == true) pendingInstall = true
        pendingSection = intent?.getStringExtra(EXTRA_SECTION)
        if (intent?.getBooleanExtra(EXTRA_SEARCH, false) == true) pendingSearch = true
        if (updateProgressListener == null) {
            updateProgressListener = { if (!isFinishing) { /* status views paint themselves */ } }
            UpdateProgress.addListener(updateProgressListener!!)
        }
    }

    // Coming back from Android's permission screens: redraw so the ✔ / ✖ marks are current
    private var firstResume = true
    override fun onResume() {
        super.onResume()
        if (intent?.getBooleanExtra("ask_contacts", false) == true) {
            intent.removeExtra("ask_contacts")
            SavedContact.explainAndRequest(this)
        }
        if (firstResume) firstResume = false else build()
        SetupScanUi.refresh(this)   // A033: back from a fix screen -> Check setup list shrinks
        UpdateProgress.justUpdatedMessage(this)?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
        if (pendingInstall) {
            pendingInstall = false
            intent?.removeExtra(EXTRA_START_INSTALL)
            UpdateProgress.requestNotifications(this)
            UpdateProgress.installLatest(this)
        }
        window?.decorView?.post { if (hasWindowFocus()) ProviderConnect.checkClipboard(this) { ok, msg -> afterConnect(ok, msg) } }
        if (pendingCheck) {
            pendingCheck = false
            intent?.removeExtra(EXTRA_CHECK_UPDATE)
            updateStatusView?.let { checkForUpdate(it) }
        }
        pendingSection?.let { sec ->
            pendingSection = null
            intent?.removeExtra(EXTRA_SECTION)
            UiKit.scrollToSection(this, sec)
        }
        if (pendingSearch) {
            pendingSearch = false
            intent?.removeExtra(EXTRA_SEARCH)
            focusSearch()
        }
    }

    // Android's installer reports back here after an update is downloaded
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        // only when the new intent names a filter (an install / update intent leaves the screen as it is)
        if (intent?.hasExtra(EXTRA_FILTER) == true) {
            val newFilter = intent.getStringExtra(EXTRA_FILTER)?.ifBlank { null }
            if (newFilter != filterArg) filterStack.addLast(filterArg ?: "")
            filterArg = newFilter
        }
        showInstallStatus(intent)
        if (intent?.getBooleanExtra(EXTRA_CHECK_UPDATE, false) == true) pendingCheck = true
        if (intent?.getBooleanExtra(EXTRA_START_INSTALL, false) == true) pendingInstall = true
        intent?.getStringExtra(EXTRA_SECTION)?.let { pendingSection = it }
        if (intent?.getBooleanExtra(EXTRA_SEARCH, false) == true) {
            pendingSearch = true
        }
        build()
        if (pendingSearch) focusSearch()
        pendingSection?.let { UiKit.scrollToSection(this, it) }
        if (pendingInstall) {
            pendingInstall = false
            intent?.removeExtra(EXTRA_START_INSTALL)
            UpdateProgress.requestNotifications(this)
            UpdateProgress.installLatest(this)
        }
    }

    private fun focusSearch() {
        val input = findViewById<android.view.View>(android.R.id.content)
            ?.findViewWithTag<android.widget.EditText>("sinno_search_input") ?: return
        input.requestFocus()
        input.post {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    // Photo permission answered: tell the user (the screen updates next time it opens)
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == SavedContact.REQ) Toast.makeText(this,
            if (SavedContact.granted(this)) "Contacts access allowed" else "Contacts access not allowed: SINNO will use the chat title instead",
            Toast.LENGTH_LONG).show()
        if (requestCode == 7) FeatureGestures.sync(this)   // A074: start watching screenshots once allowed
        if (requestCode == 7) Toast.makeText(this,
            if (ImageUtil.canReadPhotos(this)) "Photo access allowed" else
                "Photo access not allowed (choose \"Allow all\" if Android asks)", Toast.LENGTH_LONG).show()
        if (requestCode == UpdateProgress.REQ_POST_NOTIFICATIONS ||
            requestCode == NotifyPrompt.REQ_POST_NOTIFICATIONS) {
            UpdateProgress.notify(this)
        }
    }

    private fun showInstallStatus(i: Intent?) {
        UpdateProgress.handleInstallerStatus(this, i)?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
    }

    private fun num(e: EditText, d: Int): Int = e.text.toString().trim().toIntOrNull() ?: d

    private fun include(tag: String) = TabSettings.include(filterArg, tag)

    // [P001] Build the screen
    private fun build() {
        // A052: filterArg is kept by onCreate / onNewIntent / Back (it can differ from the launch intent)
        val empty = UiKit.label(this, "No settings match. Clear the search (✕) or try another word.",
            0.95f, true, UiKit.MUTED).apply {
            tag = "sinno_search_empty"
            visibility = android.view.View.GONE
            setPadding(0, UiKit.dp(this@SettingsActivity, 24), 0, UiKit.dp(this@SettingsActivity, 12))
        }
        InfoMode.mark(empty, "search_empty")
        val showSearch = filterArg == null   // search stays on the full App settings screen
        val searchBar = if (showSearch) UiKit.searchBox(this, "Search settings", searchQuery) { q ->
            searchQuery = q
            filterSettings(q, empty)
        } else null
        // A034: View (List / Cards / Steps), Sort and "Show only unattended" sit under the search box
        val viewsUi = SettingsViews(this, prefs, { t -> extraKeywords(t) }) { savedScroll = 0; build() }
        views = viewsUi
        val top = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        searchBar?.let { top.addView(it) }
        top.addView(viewsUi.bar())
        val c = UiKit.screen(this, TabSettings.title(filterArg), onGear = null, onBack = { onBackPressed() },
            extraTop = top, showGear = false)

        UpdateProgress.justUpdatedMessage(this)?.let {
            c.addView(UiKit.label(this, "✓  $it", 1f, true, UiKit.GREEN))
        }
        if (showSearch) c.addView(empty)
        if (include("text")) addTextSizeCard(c)
        if (include("window")) addWindowSizeCard(c)

        if (include("updates")) {
        // [P011] App updates from the public releases repo
        val upd = UiKit.card(this, "App updates", "⬆")
        upd.tag = "updates"
        InfoMode.mark(upd, "updates")
        AppInfoCards.addUpdateReady(this, upd) { build() }
        upd.addView(UiKit.label(this, "Installed: SINNOGRAM " + Updater.installedVersion(this), 0.9f))
        val status = UiKit.label(this, "", 0.85f, false, UiKit.MUTED)
        updateStatusView = status
        upd.addView(status)
        val checkBtn = UiKit.button(this, "Check for update") { checkForUpdate(status) }
        upd.addView(checkBtn)
        val installBtn = UiKit.button(this, "Install / Update now") { UpdateProgress.installLatest(this) }
        InfoMode.mark(installBtn, "update_install")
        upd.addView(installBtn)
        UpdateProgress.attachUi(this, upd, installBtn)
        UiKit.updateModeRows(this, upd)
        c.addView(upd)
        }
        if (include("permissions")) AppInfoCards.addPermissions(this, c)
        if (include("send")) addSendModeCard(c)
        if (include("auto_status")) addAutoReplyStatusCard(c)
        if (include("waiting")) AppInfoCards.addWaiting(this, c)
        if (include("rules")) AppInfoCards.addRules(this, prefs, c)
        if (include("log")) AppInfoCards.addLog(this, prefs, c) { build() }

        if (include("profile")) {
        // A018: profile, PIN lock, backup and export
        val profCard = UiKit.card(this, "Profile & security", "👤")
        profCard.tag = "profile"
        InfoMode.mark(profCard, "profile_setup")
        profCard.addView(UiKit.label(this, Profile.summary(prefs), 0.9f, false, UiKit.MUTED))
        profCard.addView(UiKit.button(this, "Open profile, PIN lock and backup", primary = false) {
            ProfileActivity.open(this)
        })
        c.addView(profCard)
        }

        // [P002] A024: AI jobs (what the AI does) and AI setup (provider, key, model, fallback)
        if (include("ai_jobs")) addAiJobsCard(c)
        if (include("ai")) addAiSetupCards(c)

        // [P004] Persona prompt. A035: on screens that show AI setup it lives inside AI setup;
        // the Quick / Officer tab settings (no AI setup there) still show it as its own section.
        if (include("persona") && !include("ai")) {
        val persona = UiKit.card(this, "How the AI should reply", "✍")
        persona.tag = "persona"
        addPersonaBlock(persona)
        c.addView(persona)
        }

        if (include("chats")) {
        // [P005] Which chats
        val chats = UiKit.card(this, "Which chats", "💬")
        chats.tag = "chats"
        InfoMode.mark(chats, "settings_chats")
        val groups = UiKit.switch(this, "Reply in group chats", prefs.groups) { on -> prefs.groups = on }
        InfoMode.mark(groups, "reply_in_groups")
        var approvalUpdating = false
        val approval = UiKit.switch(this, "Require my approval for group replies",
            prefs.groupApprovalRequired) { on -> }
        InfoMode.mark(approval, "group_approval")
        approval.setOnCheckedChangeListener { _, on ->
            if (approvalUpdating) return@setOnCheckedChangeListener
            if (!on && prefs.groupApprovalRequired) {
                approvalUpdating = true
                approval.isChecked = true
                approvalUpdating = false
                android.app.AlertDialog.Builder(this)
                    .setTitle("Auto-reply in groups without approval?")
                    .setMessage("Group messages will then be auto-replied when “Reply in group chats” is on, still subject to the ignore list, quiet hours, sleep and other rules. You can also allow auto-reply for one group at a time from its Waiting row. Are you sure?")
                    .setPositiveButton("Turn approval off") { _, _ ->
                        prefs.groupApprovalRequired = false
                        approvalUpdating = true
                        approval.isChecked = false
                        approvalUpdating = false
                    }
                    .setNegativeButton("Keep approval on", null)
                    .show()
            } else {
                prefs.groupApprovalRequired = on
            }
        }
        val hideGroups = UiKit.switch(this,
            "Hide group chats from Waiting when groups are off",
            prefs.hideGroupsFromWaiting) { on -> prefs.hideGroupsFromWaiting = on }
        InfoMode.mark(hideGroups, "hide_groups_waiting")
        val wa = UiKit.switch(this, "Watch WhatsApp", prefs.watchWhatsApp) { on -> prefs.watchWhatsApp = on }
        val wab = UiKit.switch(this, "Watch WhatsApp Business", prefs.watchBusiness) { on -> prefs.watchBusiness = on }
        val ignore = UiKit.input(this, "e.g. Mama, +255712…", prefs.ignoreList)
        val only = UiKit.input(this, "leave empty to answer everyone", prefs.onlyList)
        chats.addView(UiKit.sectionHeading(this, "Group chats", first = true))
        chats.addView(groups)
        chats.addView(approval)
        chats.addView(UiKit.label(this,
            "When approval is on (the default), a group message never auto-sends. It waits on the Waiting list as “Group – needs approval” until you tap Approve & send, or you allow auto-reply for that group. The Reply in group chats switch alone does not send anything.",
            0.85f, false, UiKit.MUTED))
        chats.addView(hideGroups)
        chats.addView(UiKit.sectionHeading(this, "WhatsApp apps to watch"))
        chats.addView(wa)
        chats.addView(wab)
        chats.addView(UiKit.sectionHeading(this, "Never reply to"))
        chats.addView(UiKit.label(this, "Never reply to (comma-separated names/numbers)", 0.85f, false, UiKit.MUTED))
        chats.addView(ignore)
        chats.addView(UiKit.sectionHeading(this, "Reply only to"))
        chats.addView(UiKit.label(this, "Reply ONLY to (comma-separated, optional)", 0.85f, false, UiKit.MUTED))
        chats.addView(only)
        val chatSave = SectionSave(this).watch("ignore", ignore, "chats_ignore").watch("only", only, "chats_only")
        chats.addView(chatSave.button {
            prefs.ignoreList = ignore.text.toString()
            prefs.onlyList = only.text.toString()
            true
        })
        c.addView(chats)
        }

        if (include("lists")) {
        val lists = UiKit.card(this, "Waiting and Officer lists", "📑")
        lists.tag = "lists"
        val confirmSw = UiKit.switch(this, "Confirm before clearing", prefs.confirmClear) { on ->
            prefs.confirmClear = on
        }
        InfoMode.mark(confirmSw, "confirm_clear")
        lists.addView(UiKit.sectionHeading(this, "Confirm before clearing", first = true))
        lists.addView(confirmSw)
        lists.addView(UiKit.label(this,
            "When this is on, Clear and the swipe delete icon ask for a second tap. When it is off, one tap removes the row.",
            0.85f, false, UiKit.MUTED))
        lists.addView(UiKit.sectionHeading(this, "Keep answered chats"))
        val keepDd = UiKit.dropdown(this, listOf("24" to "24 hours", "0" to "Until cleared"),
            if (prefs.keepAnsweredHours == 0) "0" else "24") { id -> prefs.keepAnsweredHours = id.toInt() }
        InfoMode.mark(keepDd, "keep_answered")
        lists.addView(keepDd)
        lists.addView(UiKit.label(this,
            "A green ✓ chat stays on the Waiting list until you clear it, or for 24 hours if you chose that. A new message from the customer turns it red and moves it to the top. The Waiting count only includes unanswered (red) chats.",
            0.85f, false, UiKit.MUTED))
        lists.addView(UiKit.sectionHeading(this, "Show these quick actions"))
        listOf("reply" to "SINNO, reply to this chat", "course" to "Send course link",
            "pause" to "Pause AI for this chat", "officer" to "Send to Officer list",
            "toggle" to "Auto-reply ON/OFF").forEach { (id, label) ->
            lists.addView(android.widget.CheckBox(this).apply {
                text = label
                isChecked = prefs.quickAction(id)
                setOnCheckedChangeListener { _, on -> prefs.setQuickAction(id, on) }
            })
        }
        c.addView(lists)
        }

        // [P006] Backup mode for the Cloud API bot on the same number
        if (include("backup")) {
        val backup = UiKit.card(this, "Backup mode (Cloud API bot)", "☁")
        backup.tag = "backup"
        InfoMode.mark(backup, "settings_backup")
        backup.addView(UiKit.label(this,
            "Turn this ON while coexistence is active and the Cloud API bot is answering this " +
            "number. The app then stays silent and only logs. Turn it OFF to let the app reply.",
            0.85f, false, UiKit.MUTED))
        val coexist = UiKit.switch(this, "Cloud API bot is active on this number", prefs.coexistActive) { on -> prefs.coexistActive = on }
        backup.addView(coexist)
        c.addView(backup)
        }

        // [P014] Photos (ver003): let the AI look at photos customers send
        if (include("photos")) {
        val photosCard = UiKit.card(this, "Photos", "📷")
        photosCard.tag = "photos"
        InfoMode.mark(photosCard, "settings_photos")
        photosCard.addView(UiKit.sectionHeading(this, "Photos in live messages", first = true))
        photosCard.addView(UiKit.label(this,
            "Imported chats: the AI sees the photos when you export with \"Include media\".\n" +
            "Live messages: the app takes the photo WhatsApp auto-downloads, so turn on photo " +
            "auto-download in WhatsApp (Settings → Storage and data). If two chats send photos at the " +
            "same moment, the photo is skipped to avoid mixing them up.", 0.85f, false, UiKit.MUTED))
        val livePhotos = UiKit.switch(this, "Let the AI see photos in live messages", prefs.livePhotos) { on -> prefs.livePhotos = on }
        photosCard.addView(livePhotos)
        val acc = ImageUtil.access(this)
        photosCard.addView(UiKit.sectionHeading(this, "Photo access"))
        photosCard.addView(UiKit.label(this,
            when (acc) {
                ImageUtil.Access.FULL -> "✔ Photo access allowed"
                ImageUtil.Access.PARTIAL -> "✖ Only the photos you selected are shared. Choose Allow all so new WhatsApp photos can be read."
                ImageUtil.Access.NONE -> "✖ Photo access not allowed yet"
            }, 0.9f, true, if (acc == ImageUtil.Access.FULL) UiKit.GREEN else UiKit.RED))
        if (acc != ImageUtil.Access.FULL) photosCard.addView(UiKit.button(this, "Allow photo access") {
            requestPermissions(ImageUtil.permissionRequest(), 7)
        })
        photosCard.addView(UiKit.label(this,
            "If WhatsApp has not saved a photo, SINNO takes a screenshot of the chat instead, only when that chat " +
            "is open on screen (Android 11 or newer, Accessibility on).", 0.8f, false, UiKit.MUTED))
        c.addView(photosCard)
        }

        // [P015] Course information (ver004): live list from svt.ac.tz + your own notes
        if (include("knowledge")) {
        val courses = UiKit.card(this, "Knowledge for the AI", "📚")
        courses.tag = "knowledge"
        InfoMode.mark(courses, "settings_knowledge")
        val cStatus = UiKit.label(this, CourseData.status(prefs), 0.9f, true)
        courses.addView(cStatus)
        courses.addView(UiKit.label(this,
            "The AI reads the full text of every page of svt.ac.tz (plus the live course and timetable records) " +
            "and answers in its own words. Extra text blocks added to the knowledge file are included too. " +
            "Refreshed on the interval you set (default 30 minutes). Add anything else the AI should know below.",
            0.85f, false, UiKit.MUTED))
        val refreshBtn = UiKit.button(this, "Refresh knowledge now", primary = false) {
            cStatus.text = "Downloading…"
            io.execute {
                val msg = try { "✔ " + CourseData.refresh(prefs) + " of 3 knowledge sources downloaded" }
                          catch (e: Exception) { "✖ Could not download: ${e.message}" }
                runOnUiThread { cStatus.text = msg + "\n" + CourseData.status(prefs) }
            }
        }
        courses.addView(refreshBtn)
        courses.addView(UiKit.label(this, "Auto-refresh knowledge", 0.85f, false, UiKit.MUTED).apply {
            setPadding(0, UiKit.dp(this@SettingsActivity, 8), 0, 0)
        })
        val choices = listOf(15 to "Every 15 minutes", 30 to "Every 30 minutes", 60 to "Every hour", 180 to "Every 3 hours")
        choices.forEach { (mins, label) ->
            val on = prefs.knowRefreshMinutes == mins
            courses.addView(UiKit.button(this, (if (on) "●  " else "○  ") + label, primary = on) {
                prefs.knowRefreshMinutes = mins
                Toast.makeText(this, "Knowledge will refresh ${label.substringAfter("Every ")}", Toast.LENGTH_SHORT).show()
                build()
            })
        }
        val notes = UiKit.input(this, "Extra course information (optional)", prefs.courseNotes, lines = 4)
        courses.addView(notes)
        val knowSave = SectionSave(this).watch("notes", notes, "knowledge_notes")
        courses.addView(knowSave.button {
            prefs.courseNotes = notes.text.toString()
            true
        })
        c.addView(courses)
        }

        // [P016] Floating SINNO-MSG icon over WhatsApp (ver004)
        if (include("floating")) {
        val fl = UiKit.card(this, "Floating icon over WhatsApp", "◉")
        fl.tag = "floating"
        InfoMode.mark(fl, "floating")
        val bubbleOn = UiKit.switch(this, "Show the SINNOGRAM floating icon", prefs.bubbleOn) { on ->
            FloatingBubble.setUserVisible(this, on)
            if (on && !FloatingBubble.canOverlay(this)) FloatingBubble.requestOverlayPermission(this)
        }
        fl.addView(UiKit.sectionHeading(this, "Floating icon", first = true))
        fl.addView(bubbleOn)
        fl.addView(UiKit.sectionHeading(this, "Where the icon shows"))
        fl.addView(UiKit.label(this, "Floating icon: Show on all apps / WhatsApp only", 0.85f, false, UiKit.MUTED))
        val bubbleDd = UiKit.dropdown(this, listOf("all" to "Show on all apps", "whatsapp" to "WhatsApp only"),
            if (prefs.bubbleMode == "whatsapp") "whatsapp" else "all") { id -> prefs.bubbleMode = id }
        InfoMode.mark(bubbleDd, "floating")
        fl.addView(bubbleDd)
        fl.addView(UiKit.label(this,
            "On all apps the icon stays on the home screen and over other apps. WhatsApp only hides it when you leave WhatsApp.",
            0.85f, false, UiKit.MUTED))
        val lockSw = UiKit.switch(this, "Also on lock screen", prefs.bubbleLockScreen) { on ->
            prefs.bubbleLockScreen = on
            if (on && !LockNotify.canNotify(this)) {
                Toast.makeText(this, "Allow notifications so the lock-screen controls can appear", Toast.LENGTH_LONG).show()
                NotifyPrompt.prompt(this, LockNotify.CHANNEL_ID, triggered = true)
            }
            LockNotify.sync(this)
        }
        InfoMode.mark(lockSw, "lock_screen")
        fl.addView(lockSw)
        // A073 (2026-12-11): extra floating buttons (also opened by a long press on the floating icon)
        fl.addView(UiKit.sectionHeading(this, "Floating buttons"))
        fl.addView(UiKit.label(this, "Extra buttons inside WhatsApp chats, the chat list, the home screen or other apps.",
            0.85f, false, UiKit.MUTED))
        val fbBtn = UiKit.button(this, "Floating buttons…", primary = false) { FloatButtonsActivity.open(this) }
        InfoMode.mark(fbBtn, "fb_settings")
        fl.addView(fbBtn)
        fl.addView(UiKit.label(this,
            "Android will not draw the floating icon over the lock screen on this phone. When this is on, a notification on the lock screen opens a SINNO panel there (status, pause, sleep, auto-reply). Anyone holding the phone could pause or wake the AI. Customer messages are never shown on the lock screen.",
            0.85f, false, UiKit.MUTED))
        if (prefs.bubbleLockScreen && !LockNotify.canNotify(this)) {
            fl.addView(UiKit.label(this, "✖ Notifications are off — the lock-screen controls cannot appear.",
                0.9f, true, UiKit.RED))
            fl.addView(UiKit.button(this, "Allow notifications") { NotifyPrompt.prompt(this, LockNotify.CHANNEL_ID, triggered = true) })
        }
        val over = FloatingBubble.canOverlay(this)
        val usage = FloatingBubble.hasUsageAccess(this)
        fl.addView(UiKit.label(this, (if (over) "✔" else "✖") + " Display over other apps (required)",
            0.9f, true, if (over) UiKit.GREEN else UiKit.RED))
        if (!over) {
            fl.addView(UiKit.label(this,
                "The icon cannot appear until you allow Display over other apps. Tap the button below — nothing is drawn over the system until then.",
                0.85f, false, UiKit.RED))
            fl.addView(UiKit.button(this, "Allow display over other apps") {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:$packageName")))
            })
        }
        fl.addView(UiKit.label(this, (if (usage) "✔" else "✖") + " Usage access (needed for WhatsApp only, to know when WhatsApp is open)",
            0.9f, true, if (usage) UiKit.GREEN else UiKit.RED))
        if (!usage) fl.addView(UiKit.button(this, "Allow usage access") {
            startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
        })
        c.addView(fl)
        }

        // [P007] Human-like timing and limits
        if (include("timing")) {
        val timing = UiKit.card(this, "Timing and limits", "⏱")
        timing.tag = "timing"
        InfoMode.mark(timing, "settings_timing")
        val readMin = UiKit.input(this, "seconds", prefs.replyDelayMin.toString(), number = true)
        val readMax = UiKit.input(this, "seconds", prefs.replyDelayMax.toString(), number = true)
        val pause = UiKit.input(this, "minutes", prefs.pauseMinutes.toString(), number = true)
        val perHour = UiKit.input(this, "replies", prefs.maxPerHour.toString(), number = true)
        val history = UiKit.input(this, "messages", prefs.historySize.toString(), number = true)
        listOf(
            "Reply delay – shortest (s)  (one random wait per reply)" to readMin,
            "Reply delay – longest (s)" to readMax,
            "Pause length after I reply myself (min, only if the switch below is on)" to pause,
            "Most replies per chat per hour" to perHour,
            "Messages of history sent to the AI" to history
        ).forEach { (t, e) ->
            val h = when (e) {
                readMin -> "Reply delay"
                pause -> "Pause length after I reply myself"
                perHour -> "Replies per hour"
                history -> "AI history"
                else -> null
            }
            if (h != null) timing.addView(UiKit.sectionHeading(this, h, first = e === readMin))
            timing.addView(UiKit.label(this, t, 0.85f, false, UiKit.MUTED))
            timing.addView(e)
        }
        val pauseMine = UiKit.switch(this, "Pause auto-reply after I reply myself",
            prefs.pauseAfterManualReply) { on -> prefs.pauseAfterManualReply = on }
        InfoMode.mark(pauseMine, "pause_after_manual")
        timing.addView(UiKit.sectionHeading(this, "Pause auto-reply when I reply myself"))
        timing.addView(pauseMine)
        timing.addView(UiKit.label(this,
            "Off by default: a reply you send yourself marks the row green (“replied by you”) and cancels any pending auto-reply to that message, but the sender’s next message is still auto-replied. Turn this on to pause that chat for the minutes above.",
            0.85f, false, UiKit.MUTED))
        timing.addView(UiKit.sectionHeading(this, "Pause AI length (when you tap Pause AI)"))
        var pauseChat = prefs.pauseChatMinutes
        val pauseLab = UiKit.label(this, PauseLen.label(pauseChat), 0.95f, true)
        timing.addView(pauseLab)
        val pausePicks = listOf(15 to "15 min", 30 to "30 min", 60 to "1 h", 120 to "2 h", 240 to "4 h", -1 to "Until tomorrow")
        val timingSave = SectionSave(this)
            .watch("dmin", readMin, "timing_dmin").watch("dmax", readMax, "timing_dmax")
            .watch("pause", pause, "timing_pause").watch("hour", perHour, "timing_hour").watch("hist", history, "timing_hist")
            .track("pchat", pauseChat.toString())
        val pauseOpts = pausePicks.map { it.first.toString() to it.second }.toMutableList()
        if (pauseOpts.none { it.first == pauseChat.toString() }) pauseOpts.add(pauseChat.toString() to PauseLen.label(pauseChat))
        val pauseDd = UiKit.dropdown(this, pauseOpts, pauseChat.toString()) { id ->
            val v = id.toIntOrNull() ?: return@dropdown
            pauseChat = v
            pauseLab.text = PauseLen.label(v)
            timingSave.set("pchat", v.toString())
        }
        InfoMode.mark(pauseDd, "pause_ai_length")
        timing.addView(pauseDd)
        timing.addView(timingSave.button {
            prefs.setReplyDelay(num(readMin, 10), num(readMax, 60))
            prefs.pauseMinutes = num(pause, 60)
            prefs.maxPerHour = num(perHour, 6)
            prefs.historySize = num(history, 10)
            prefs.pauseChatMinutes = pauseChat
            true
        })
        c.addView(timing)
        }
        if (include("group")) addGroupCard(c)

        // [P017] Overnight sleep schedule (ver010)
        if (include("sleep")) {
        val sleep = UiKit.card(this, "Sleep schedule", "😴")
        sleep.tag = "sleep"
        InfoMode.mark(sleep, "settings_sleep")
        sleep.addView(UiKit.label(this,
            "During these hours the account stays silent (no automatic replies or group checks). " +
            "Messages that arrive are left as Waiting and are not auto-replied when the window ends. " +
            "Times use this phone's clock. Default " +
            SleepSchedule.display(SleepSchedule.DEFAULT_START, prefs) + "–" +
            SleepSchedule.display(SleepSchedule.DEFAULT_END, prefs) + ".",
            0.85f, false, UiKit.MUTED))
        val sleepOn = UiKit.switch(this, "Sleep schedule on", prefs.sleepEnabled) { on -> prefs.sleepEnabled = on }
        sleep.addView(sleepOn)
        var sleepStartAt = SleepSchedule.minutes(prefs.sleepStart)
        var sleepEndAt = SleepSchedule.minutes(prefs.sleepEnd)
        val sleepStartBtn = UiKit.button(this, SleepSchedule.startLabel(sleepStartAt, prefs), primary = false) {}
        val sleepEndBtn = UiKit.button(this, SleepSchedule.endLabel(sleepEndAt, prefs), primary = false) {}
        fun relabelSleepTimes() {
            sleepStartBtn.text = SleepSchedule.startLabel(sleepStartAt, prefs)
            sleepEndBtn.text = SleepSchedule.endLabel(sleepEndAt, prefs)
        }
        fun pickSleep(title: String, initial: Int, set: (Int) -> Unit) {
            TimePickerDialog(this, { _, h, m ->
                set(h * 60 + m)
                relabelSleepTimes()
            }, initial / 60, initial % 60, SleepSchedule.use24h(prefs)).show()
        }
        sleepStartBtn.setOnClickListener { pickSleep("Start", sleepStartAt, { sleepStartAt = it }) }
        sleepEndBtn.setOnClickListener { pickSleep("End", sleepEndAt, { sleepEndAt = it }) }
        sleep.addView(sleepStartBtn)
        sleep.addView(sleepEndBtn)
        val sleepSave = SectionSave(this)
            .track("start", SleepSchedule.format(sleepStartAt))
            .track("end", SleepSchedule.format(sleepEndAt))
        fun relabelAndDirty() {
            relabelSleepTimes()
            sleepSave.set("start", SleepSchedule.format(sleepStartAt))
            sleepSave.set("end", SleepSchedule.format(sleepEndAt))
        }
        sleepStartBtn.setOnClickListener { pickSleep("Start", sleepStartAt, { sleepStartAt = it; relabelAndDirty() }) }
        sleepEndBtn.setOnClickListener { pickSleep("End", sleepEndAt, { sleepEndAt = it; relabelAndDirty() }) }
        sleep.addView(sleepSave.button {
            SleepSchedule.confirmLongWindow(this, prefs, sleepStartAt, sleepEndAt) {
                prefs.sleepStart = SleepSchedule.format(sleepStartAt)
                prefs.sleepEnd = SleepSchedule.format(sleepEndAt)
                prefs.sleepUserSet = true
                sleepSave.markSaved()
            }
            false
        })
        sleep.addView(UiKit.label(this, "Time format", 0.85f, false, UiKit.MUTED).apply {
            setPadding(0, UiKit.dp(this@SettingsActivity, 8), 0, 0)
        })
        val is24 = SleepSchedule.use24h(prefs)
        sleep.addView(UiKit.button(this, (if (!is24) "●  " else "○  ") + "12-hour (6:29 AM)", primary = !is24) {
            prefs.timeFormat = "12h"; build()
        })
        sleep.addView(UiKit.button(this, (if (is24) "●  " else "○  ") + "24-hour (06:29)", primary = is24) {
            prefs.timeFormat = "24h"; build()
        })
        sleep.addView(UiKit.label(this,
            "Sleep now until… starts silence immediately, without changing the hours above. " +
            "A time that has already passed today is taken as tomorrow.",
            0.85f, false, UiKit.MUTED))
        val sleepNowStatus = UiKit.label(this, SleepSchedule.statusLine(prefs) ?: "Not sleeping now.",
            0.9f, true, if (SleepSchedule.isSleeping(prefs)) UiKit.RED else UiKit.MUTED)
        sleep.addView(sleepNowStatus)
        fun applySleepNow(until: Long, how: String) {
            if (until <= System.currentTimeMillis()) {
                Toast.makeText(this, "Pick a time later than now", Toast.LENGTH_SHORT).show()
                return
            }
            prefs.sleepOverrideUntil = until
            val note = SleepSchedule.skipNote(prefs) ?: ("Sleeping until " + SleepSchedule.clock(until, prefs))
            sleepNowStatus.text = note
            sleepNowStatus.setTextColor(UiKit.RED)
            Toast.makeText(this, "$how – $note", Toast.LENGTH_LONG).show()
        }
        sleep.addView(UiKit.button(this, "Wake now", primary = false) {
            if (!SleepSchedule.overrideActive(prefs)) {
                Toast.makeText(this, "No one-off sleep to clear", Toast.LENGTH_SHORT).show()
                return@button
            }
            prefs.sleepOverrideUntil = 0L
            Toast.makeText(this, "Woken – the one-off sleep is cleared", Toast.LENGTH_SHORT).show()
            sleepNowStatus.text = SleepSchedule.statusLine(prefs) ?: "Not sleeping now."
            sleepNowStatus.setTextColor(if (SleepSchedule.isSleeping(prefs)) UiKit.RED else UiKit.MUTED)
        })
        listOf(
            "1 hour" to { SleepSchedule.plusHours(1) },
            "2 hours" to { SleepSchedule.plusHours(2) },
            "4 hours" to { SleepSchedule.plusHours(4) },
            "8 hours" to { SleepSchedule.plusHours(8) },
            SleepSchedule.untilChip(5 * 60, prefs) to { SleepSchedule.todayOrTomorrow("05:00") },
            SleepSchedule.untilChip(8 * 60, prefs, tomorrow = true) to { SleepSchedule.tomorrowAt("08:00") }
        ).forEach { (label, until) ->
            sleep.addView(UiKit.button(this, label, primary = false) { applySleepNow(until(), label) })
        }
        sleep.addView(UiKit.button(this, "Pick a time…", primary = false) {
            val now = java.util.Calendar.getInstance()
            TimePickerDialog(this, { _, h, m ->
                applySleepNow(SleepSchedule.todayOrTomorrow(h * 60 + m), SleepSchedule.untilChip(h * 60 + m, prefs))
            }, now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE), SleepSchedule.use24h(prefs)).show()
        })
        val typed = UiKit.input(this, SleepSchedule.typeHint(prefs), "")
        sleep.addView(typed)
        sleep.addView(UiKit.button(this, "Sleep until that time") {
            val raw = typed.text.toString().trim()
            val mins = SleepSchedule.parseFlexible(raw)
            if (mins == null) {
                Toast.makeText(this, SleepSchedule.typeError(prefs), Toast.LENGTH_SHORT).show()
                return@button
            }
            applySleepNow(SleepSchedule.todayOrTomorrow(mins), SleepSchedule.untilChip(mins, prefs))
        })
        c.addView(sleep)
        }

        // [P008] Quiet hours
        if (include("quiet")) {
        val quiet = UiKit.card(this, "Quiet hours", "🌙")
        quiet.tag = "quiet"
        InfoMode.mark(quiet, "settings_quiet")
        val quietOn: Switch = UiKit.switch(this, "No replies during quiet hours", prefs.quietOn) { on -> prefs.quietOn = on }
        val qs = UiKit.input(this, "0–23", prefs.quietStart.toString(), number = true)
        val qe = UiKit.input(this, "0–23", prefs.quietEnd.toString(), number = true)
        quiet.addView(quietOn)
        quiet.addView(UiKit.label(this, "Start hour (24h)", 0.85f, false, UiKit.MUTED))
        quiet.addView(qs)
        quiet.addView(UiKit.label(this, "End hour (24h)", 0.85f, false, UiKit.MUTED))
        quiet.addView(qe)
        val quietSave = SectionSave(this).watch("qs", qs, "quiet_start").watch("qe", qe, "quiet_end")
        quiet.addView(quietSave.button {
            prefs.quietStart = num(qs, 22)
            prefs.quietEnd = num(qe, 7)
            true
        })
        c.addView(quiet)
        }

        // A074 (2026-12-11): Suggest a feature – open it, shake to start it, offer the phone's own screenshots
        if (include("about")) {
            val fr = UiKit.card(this, "Suggest a feature", "💡")
            fr.tag = "feature"
            InfoMode.mark(fr, "fr_settings")
            fr.addView(UiKit.label(this, "Ask for a new SINNOGRAM feature by typing, voice or handwriting, with a screenshot. " +
                "It goes to the \"11 Feature requests\" tab of the roadmap Google Sheet, or share it with any app.",
                0.85f, false, UiKit.MUTED))
            val frOpen = UiKit.button(this, "💡  Suggest a feature") { FeatureRequestActivity.open(this) }
            InfoMode.mark(frOpen, "fr_settings")
            fr.addView(frOpen)
            val shake = UiKit.switch(this, "Shake the phone to suggest a feature (takes a screenshot first)", prefs.frShake) { on ->
                prefs.frShake = on
                FeatureGestures.sync(this)
                if (on && WaAccessibilityService.instance == null) Toast.makeText(this,
                    "Turn on SINNO accessibility so a shake can attach a screenshot", Toast.LENGTH_LONG).show()
            }
            InfoMode.mark(shake, "fr_shake")
            fr.addView(shake)
            val strength = UiKit.dropdown(this, (0..2).map { it.toString() to FeatureRequests.shakeLabel(it) },
                prefs.frShakeLevel.toString()) { prefs.frShakeLevel = it.toInt() }
            InfoMode.mark(strength, "fr_shake_level")
            fr.addView(strength)
            val shots = UiKit.switch(this, "Offer my phone's screenshots (also the three-finger swipe)", prefs.frShotWatch) { on ->
                prefs.frShotWatch = on
                if (on && ImageUtil.access(this) != ImageUtil.Access.FULL) requestPermissions(ImageUtil.permissionRequest(), 7)
                FeatureGestures.sync(this)
            }
            InfoMode.mark(shots, "fr_shot_watch")
            fr.addView(shots)
            if (prefs.frShotWatch && ImageUtil.access(this) != ImageUtil.Access.FULL) {
                fr.addView(UiKit.label(this, "Needs photo access with \"Allow all\" so new screenshots can be seen.",
                    0.85f, true, UiKit.RED))
            }
            fr.addView(UiKit.label(this, "Android does not let apps catch a three-finger swipe themselves, so SINNOGRAM " +
                "watches for the screenshot your phone makes and asks in a notification whether to attach it.",
                0.8f, false, UiKit.MUTED))
            c.addView(fr)
        }

        if (include("about")) {
            val about = UiKit.card(this, "About", "ℹ")
            about.tag = "about"
            InfoMode.mark(about, "about")
            about.addView(UiKit.label(this, "SINNOGRAM " + AppVersion.installedLabel(this) +
                "  (build ${AppVersion.installedCode(this)})", 0.95f, true))
            about.addView(UiKit.label(this,
                "The assistant that answers WhatsApp customers from the svt.ac.tz knowledge base.",
                0.85f, false, UiKit.MUTED))
            c.addView(about)
        }

        // A025: tab settings end with a link to Profile; Profile ends with a link to App settings
        if (filterArg != null && filterArg != TabSettings.FILTER_PROFILE) {
            c.addView(UiKit.divider(this))
            // A052: goes to the full App settings screen (was the Profile steps list)
            val all = UiKit.button(this, "App settings  →", primary = true) {
                openAppSettings(this)
            }
            InfoMode.mark(all, "all_settings_profile")
            c.addView(all)
        }
        if (filterArg == TabSettings.FILTER_PROFILE) {
            c.addView(UiKit.divider(this))
            val app = UiKit.button(this, "App settings  →", primary = true) {
                openAppSettings(this)   // full searchable Settings, on top of Profile so Back returns here
            }
            InfoMode.mark(app, "app_settings")
            c.addView(app)
        }


        viewsUi.attach(c, empty)
        viewsUi.update(searchQuery)
        if (savedScroll > 0) {
            val y = savedScroll
            val sv = findViewById<android.view.View>(android.R.id.content)
                ?.findViewWithTag<android.widget.ScrollView>("sinno_scroll")
            sv?.post { sv.scrollTo(0, y) }
        }
    }

    // A034: SettingsViews decides what shows (search + view + sort + only unattended)
    private var views: SettingsViews? = null

    // UiKit.scrollToSection asks first, so a section hidden by Cards / Steps comes to the front
    fun revealSection(tag: String) { views?.reveal(tag) }

    private fun filterSettings(q: String, empty: android.widget.TextView) {
        views?.let { it.update(q); return }
        val content = empty.parent as? android.widget.LinearLayout ?: return
        var any = false
        for (i in 0 until content.childCount) {
            val v = content.getChildAt(i)
            if (v === empty) continue
            val ok = SettingsQuery.matches(q, SettingsQuery.haystack(v, extraKeywords(v.tag)))
            v.visibility = if (ok || q.isBlank()) android.view.View.VISIBLE else android.view.View.GONE
            if (ok || q.isBlank()) any = true
        }
        empty.visibility = if (!any && q.isNotBlank()) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun extraKeywords(tag: Any?): String = when (tag?.toString()) {
        "text" -> "text size font display zoom save size small medium large extra large presets preview"
        "window" -> "window size layout half full floating card panel resize"
        "display" -> "text size font display zoom save size window layout half full floating card icon close drag"
        "updates" -> "update version automatic manual check for update ready install later progress retry verifying installing cancelled failed"
        "permissions" -> "phone permissions notification access battery background overlay display over other apps"
        "send" -> "quote reply swipe send mode automatic manual draft auto-reply auto reply after replying cloud api bot provider add new contacts to group after auto-reply default group sinnovate check group 2 invite"
        "waiting" -> "customers waiting unanswered officer import chat new customer"
        "rules" -> "current rules groups reply delay sleep quiet hours pause limit"
        "log" -> "activity log refresh clear history sent"
        "profile" -> "profile pin lock backup restore export signature photo security app settings text size window floating sleep ai updates"
        "about" -> "about version sinnogram"
        "feature" -> "suggest a feature request idea new feature voice speech handwriting screenshot shake three finger google sheet"
        "ai" -> "ai setup provider chatgpt openai claude anthropic gemini google api key model fallback connect " +
            "how the ai should reply prompt persona instructions rules role tone"
        "ai_provider" -> "connect api key openai chatgpt anthropic claude google gemini ai studio disconnect connected paste clipboard model test"
        "ai_jobs" -> "ai jobs auto-reply follow-up officer hand over group check course answers photos role persona instructions fallback work reply review claude daily report mistakes"
        "persona" -> "prompt persona instructions knowledge"
        "chats" -> "chats groups ignore reply-only whatsapp business auto-reply require my approval for group replies allow auto-reply for this group"
        "lists" -> "waiting officer lists clear confirm answered tabs quick actions"
        "backup" -> "backup mode cloud api bot coexistence silent"
        "photos" -> "photos picture image live photos"
        "knowledge" -> "knowledge website course timetable extra notes"
        "floating" -> "floating bubble overlay icon lock screen accessibility"
        "timing" -> "timing reply delay pause hourly limit history pause ai pause auto-reply after I reply myself"
        "group" -> "group check whatsapp group invite joined add to groups default group check sinnovate institute group 2 after each reply invite if not joined"
        "sleep" -> "sleep sleeping night schedule bedtime wake time format"
        "quiet" -> "quiet hours night silent mute dnd"
        else -> ""
    }


    private fun addAutoReplyStatusCard(c: android.widget.LinearLayout) {
        val card = UiKit.card(this, "Auto-reply status", "⏺")
        card.tag = "auto_status"
        InfoMode.mark(card, "auto_reply_status")
        val store = ChatStore(this)
        card.addView(UiKit.label(this, AutoReplyLog.statusLine(this, prefs, store), 0.95f, true,
            if (AutoReplyLog.lastOutcome == "ERR") UiKit.RED else UiKit.INK))
        card.addView(UiKit.button(this, "Answer all waiting") {
            val n = WaListenerService.instance?.answerAllWaiting { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            } ?: 0
            if (WaListenerService.instance == null)
                Toast.makeText(this, "Grant notification access first", Toast.LENGTH_LONG).show()
            else if (n > 0) Toast.makeText(this, "Answering $n chat(s) now", Toast.LENGTH_SHORT).show()
        })
        InfoMode.mark(card.getChildAt(card.childCount - 1), "answer_all_waiting")
        card.addView(UiKit.sectionHeading(this, "Recent attempts (API keys are never stored)"))
        val log = AutoReplyLog.load(this)
        if (log.isEmpty()) card.addView(UiKit.label(this, "Nothing yet.", 0.85f, false, UiKit.MUTED))
        for (e in log.take(50)) {
            val col = when (e.outcome) {
                "SENT" -> UiKit.GREEN
                "ERR" -> UiKit.RED
                "SKIP", "WAIT" -> UiKit.MUTED
                else -> UiKit.INK
            }
            card.addView(UiKit.label(this,
                "${SleepSchedule.dateTime(e.time, prefs)}  ${e.outcome}  ${e.chat}\n${e.detail}",
                0.85f, false, col).apply { setPadding(0, UiKit.dp(this@SettingsActivity, 6), 0, 0) })
        }
        c.addView(card)
    }

    private fun addTextSizeCard(c: android.widget.LinearLayout) {
        val card = UiKit.card(this, "Text size", "Aa")
        card.tag = "text"
        InfoMode.mark(card, "text_size")
        card.addView(UiKit.label(this,
            "Makes the text on every SINNOGRAM screen and on the floating panel larger or smaller. The number is the size in sp. All text is scaled from the default of 16. Each tap of ▼ or ▲ (or a preset) immediately re-scales all the text on this page by one step, so you can see the size right away. Tap Save to keep it.",
            0.85f, false, UiKit.MUTED))
        val track = SectionSave(this)
        var appSize = draftTextSize ?: TextScale.size(this)
        var saveOn = draftSaveSize ?: prefs.saveTextSize
        // Baseline is the last committed size, not the live preview, so Save stays tappable
        // after ▼ ▲ rebuild the page (A026).
        track.track("size", TextScale.stored(this).toString())
        track.track("save", prefs.saveTextSize.toString())
        val sizeLab = UiKit.label(this, appSize.toInt().toString(), 1.2f, true)
        val preview = UiKit.label(this, "Preview: The quick brown fox jumps over the lazy dog.", 1f, false, UiKit.INK)
        fun paintPreview() {
            sizeLab.text = appSize.toInt().toString()
            preview.text = "Preview at ${appSize.toInt()} sp (scale ${"%.2f".format(appSize / TextScale.DEFAULT)}×): The quick brown fox jumps over the lazy dog."
            track.set("size", appSize.toString())
            track.set("save", saveOn.toString())
            draftTextSize = appSize
            draftSaveSize = saveOn
        }
        fun live() {
            paintPreview()
            // A026: re-scale this Settings page immediately (one step per press).
            // previewingSize stops the TextScale bind from also rebuilding (which would double-build).
            savedScroll = findViewById<android.view.View>(android.R.id.content)
                ?.findViewWithTag<android.widget.ScrollView>("sinno_scroll")?.scrollY ?: 0
            previewingSize = true
            TextScale.preview(this, appSize)
            build()
            previewingSize = false
        }
        paintPreview()
        val row = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val smaller = UiKit.button(this, "▼", primary = false) {
            appSize = TextScale.clamp(appSize - 1f); live()
        }
        val bigger = UiKit.button(this, "▲", primary = false) {
            appSize = TextScale.clamp(appSize + 1f); live()
        }
        val stepLp = android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        smaller.layoutParams = stepLp; bigger.layoutParams = stepLp
        InfoMode.mark(smaller, "text_size"); InfoMode.mark(bigger, "text_size")
        row.addView(UiKit.label(this, "Text size", 0.95f, true, UiKit.GREEN_DARK),
            android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(smaller)
        row.addView(sizeLab)
        row.addView(bigger)
        card.addView(row)
        val presets = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
        }
        TextScale.PRESETS.forEach { pre ->
            val on = kotlin.math.abs(appSize - pre.size) < 0.4f
            val b = UiKit.button(this, pre.label, primary = on) { appSize = pre.size; live() }
            InfoMode.mark(b, "text_size_presets")
            presets.addView(b, android.widget.LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, UiKit.dp(this@SettingsActivity, 4), 0)
            })
        }
        card.addView(presets)
        card.addView(preview)
        val saveBox = android.widget.CheckBox(this).apply {
            text = "Save size"
            isChecked = saveOn
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TextScale.size(this@SettingsActivity))
            setOnCheckedChangeListener { _, on -> saveOn = on; paintPreview() }
        }
        InfoMode.mark(saveBox, "save_size")
        card.addView(saveBox)
        card.addView(UiKit.button(this, "Reset to Medium (16)", primary = false) {
            appSize = TextScale.DEFAULT; live()
        })
        card.addView(track.button {
            TextScale.commit(this, appSize, persist = saveOn)
            draftTextSize = null
            draftSaveSize = null
            WaListenerService.instance?.let { /* panel rebuilds via TextScale listeners */ }
            true
        })
        c.addView(card)
    }

    private fun addWindowSizeCard(c: android.widget.LinearLayout) {
        val card = UiKit.card(this, "Window size", "▢")
        card.tag = "window"
        InfoMode.mark(card, "window_layout")
        card.addView(UiKit.label(this,
            "How the floating panel (the icon over other apps) is sized: a movable floating card, half the screen pinned at the bottom, or full screen. This does not change the full-screen view inside the app. Tap Save to apply and keep the choice.",
            0.85f, false, UiKit.MUTED))
        val track = SectionSave(this)
        var mode = draftPanelMode ?: prefs.panelMode
        track.track("mode", prefs.panelMode)
        data class Mode(val id: String, val label: String, val hint: String)
        val modes = listOf(
            Mode("float", "Floating card", "A movable window you can drag and resize."),
            Mode("half", "Half screen", "Pinned to the bottom of the screen; drag the header to change the height."),
            Mode("full", "Full screen", "Fills the display over the app underneath.")
        )
        val modeHint = UiKit.label(this, modes.firstOrNull { it.id == mode }?.hint ?: "", 0.85f, false, UiKit.MUTED)
        val modeDd = UiKit.dropdown(this, modes.map { it.id to it.label }, mode) { id ->
            mode = id
            draftPanelMode = mode
            track.set("mode", mode)
            modeHint.text = modes.firstOrNull { it.id == id }?.hint ?: ""
        }
        InfoMode.mark(modeDd, "window_layout")
        track.set("mode", mode)
        card.addView(modeDd)
        card.addView(modeHint)
        card.addView(track.button {
            prefs.panelMode = mode
            draftPanelMode = null
            WaListenerService.instance?.bubbleApplyWindow()
            true
        })
        c.addView(card)
    }

    private fun addSendModeCard(c: android.widget.LinearLayout) {
        val card = UiKit.card(this, "Auto-reply / Send mode", "🤖")
        card.tag = "send"
        InfoMode.mark(card, "send_mode")
        card.addView(UiKit.sectionHeading(this, "Auto-reply", first = true))
        card.addView(UiKit.switch(this, "Auto-reply ON", prefs.enabled) { on ->
            prefs.enabled = on
            Toast.makeText(this, if (on) "Auto-reply ON" else "Auto-reply OFF", Toast.LENGTH_SHORT).show()
            WaListenerService.instance?.onAutoReplyToggled()
        })
        AppInfoCards.addCoexistAndProvider(this, prefs, card)
        if (prefs.coexistActive) {
            card.addView(UiKit.label(this, "Backup mode: Cloud API bot is active", 0.85f, false, UiKit.RED))
        }
        card.addView(UiKit.sectionHeading(this, "Add new contacts to a group"))
        val addAfter = UiKit.switch(this, "Add new contacts to group after auto-reply",
            prefs.addToGroupAfterAutoReply) { on ->
            prefs.addToGroupAfterAutoReply = on
            prefs.syncCheckInviteFromLegacy()
            if (on) GroupAddAfterReply.resume(this)
        }
        InfoMode.mark(addAfter, "add_after_reply")
        card.addView(addAfter)
        card.addView(UiKit.label(this,
            "After an auto-reply is actually sent to a 1-to-1 chat, SINNO checks whether that number is in either SINNOVATE WhatsApp group and adds them to the default group only if they are in neither. Group chats are skipped. Numbers already added or already members are not checked again. A failed check is tried again after a few hours, and is deferred during sleep or quiet hours.",
            0.85f, false, UiKit.MUTED))
        card.addView(UiKit.sectionHeading(this, "Default group to add to"))
        // A034: dropdown instead of big radio buttons, so a stray tap cannot change the group
        run {
            val cur = prefs.groupCheckName
            val opts = mutableListOf(GroupFlow.GROUP_2 to (GroupFlow.GROUP_2 + "  (default)"), GroupFlow.GROUP_1 to GroupFlow.GROUP_1)
            val sel = opts.firstOrNull { GroupFlow.norm(it.first) == GroupFlow.norm(cur) }?.first
                ?: cur.also { opts.add(cur to "Custom: $cur") }
            val dd = UiKit.dropdown(this, opts, sel) { id ->
                prefs.groupCheckName = id
                Toast.makeText(this, "Default group: $id", Toast.LENGTH_SHORT).show()
            }
            InfoMode.mark(dd, "default_group_dropdown")
            card.addView(dd)
        }
        card.addView(UiKit.sectionHeading(this, "Send mode"))
        card.addView(UiKit.label(this,
            "Send mode is used when you tap SINNO, reply to this chat.",
            0.85f, false, UiKit.MUTED))
        val track = SectionSave(this)
        var sendAuto = prefs.autoSendScreen
        var post = prefs.postReplyGroupCheck
        track.track("send", sendAuto.toString())
        track.track("post", post)
        // A034: dropdowns instead of radio buttons. Picking Automatic asks first; Save still applies it.
        val sendOpts = listOf("false" to "Manual — SINNO drafts, you tap Send",
            "true" to "Automatic — SINNO sends directly")
        val sendHint = UiKit.label(this, "", 0.85f, false, UiKit.MUTED)
        fun paintSendHint() {
            sendHint.text = if (sendAuto) "SINNO sends the reply to the customer directly, with no extra tap."
                else "SINNO drafts the reply; you review it and tap Send yourself."
        }
        lateinit var sendDd: android.widget.Spinner
        sendDd = UiKit.dropdown(this, sendOpts, sendAuto.toString()) { id ->
            if (id == "true") {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Switch Send mode to Automatic?")
                    .setMessage("SINNO will send replies to customers directly, with no extra tap from you. Tap Save below to apply.")
                    .setPositiveButton("Use Automatic") { _, _ ->
                        sendAuto = true; track.set("send", "true"); paintSendHint()
                    }
                    .setNegativeButton("Keep Manual") { _, _ -> UiKit.setDropdown(sendDd, sendOpts, sendAuto.toString()) }
                    .setOnCancelListener { UiKit.setDropdown(sendDd, sendOpts, sendAuto.toString()) }
                    .show()
            } else {
                sendAuto = false; track.set("send", "false"); paintSendHint()
            }
        }
        InfoMode.mark(sendDd, "send_mode_dropdown")
        paintSendHint()
        val postOpts = listOf("off" to "Off — do not check after a reply",
            "manual" to "Manual — a Check group button appears",
            "auto" to "Automatic — SINNO checks by itself")
        val postDd = UiKit.dropdown(this, postOpts, post) { id -> post = id; track.set("post", id) }
        InfoMode.mark(postDd, "post_check_dropdown")
        card.addView(sendDd)
        card.addView(sendHint)
        // A041: quote the message being answered when it is not the newest one
        val quoteSw = UiKit.switch(this, "Quote the customer's message when it isn't the latest",
            prefs.quoteNotLatest) { on -> prefs.quoteNotLatest = on }
        InfoMode.mark(quoteSw, "quote_not_latest")
        card.addView(quoteSw)
        card.addView(UiKit.label(this,
            "When SINNO answers a message that has other messages or notices below it, it quotes that message first (like swiping right on it in WhatsApp), then types and sends. Works for replies typed into the open chat; if quoting fails, a normal reply is sent.",
            0.85f, false, UiKit.MUTED))
        card.addView(UiKit.sectionHeading(this, "After replying: check WhatsApp group"))
        card.addView(UiKit.label(this,
            "Used after a reply is actually sent, to see whether this person is already in a SINNOVATE WhatsApp group. SINNO never adds them unless you tap Add.",
            0.85f, false, UiKit.MUTED))
        card.addView(postDd)
        card.addView(track.button {
            prefs.autoSendScreen = sendAuto
            prefs.postReplyGroupCheck = post
            prefs.syncCheckInviteFromLegacy()
            true
        })
        c.addView(card)
    }

    private fun addGroupCard(c: android.widget.LinearLayout) {
        val card = UiKit.card(this, "Group check", "👥")
        card.tag = "group"
        InfoMode.mark(card, "group_gear")
        card.addView(UiKit.sectionHeading(this, "After each reply", first = true))
        val warnBox = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        val link = UiKit.input(this, "Group invite link", prefs.groupInviteLink)
        lateinit var refreshInviteWarn: () -> Unit
        val checkSw = UiKit.switch(this, GroupInvitePolicy.SWITCH_LABEL, prefs.checkInviteAfterReply) { on ->
            prefs.checkInviteAfterReply = on
            if (on) GroupAddAfterReply.resume(this)
            refreshInviteWarn()
        }
        InfoMode.mark(checkSw, "check_invite_after_reply")
        card.addView(checkSw)
        card.addView(UiKit.label(this,
            "After a reply is actually sent to a 1-to-1 customer (auto-reply or SINNO reply), SINNO looks under Groups in common for the default group. If they have already joined, they are marked and nothing more is sent. If not, the choice below is used, once per customer, and waits during delays, sleep and quiet hours.",
            0.85f, false, UiKit.MUTED))
        card.addView(UiKit.sectionHeading(this, GroupInvitePolicy.MODE_LABEL))
        InviteModeUi.add(this, card, prefs) { refreshInviteWarn() }
        card.addView(warnBox)
        refreshInviteWarn = refreshInviteWarn@ {
            warnBox.removeAllViews()
            val need = GroupInvitePolicy.needsInviteLink(prefs.checkInviteAfterReply, prefs.inviteIfNotJoined)
            val empty = link.text.toString().trim().isBlank() && prefs.groupInviteLink.isBlank()
            if (!need || !empty) return@refreshInviteWarn
            warnBox.addView(UiKit.label(this, "Add the group invite link — required to send an invite when the customer is not in the group.",
                0.9f, true, UiKit.RED))
            val warnLink = UiKit.input(this, "Paste the group invite link", link.text.toString())
            warnBox.addView(warnLink)
            warnBox.addView(UiKit.button(this, "Save invite link", primary = true) {
                val v = warnLink.text.toString().trim().ifBlank { link.text.toString().trim() }
                if (v.isBlank()) {
                    android.widget.Toast.makeText(this, "Paste the invite link, then tap Save invite link.", android.widget.Toast.LENGTH_LONG).show()
                    return@button
                }
                prefs.groupInviteLink = v
                link.setText(prefs.groupInviteLink)      // A062: shows the stored address (a pasted sentence is cut down to the link)
                android.widget.Toast.makeText(this, "Invite link saved", android.widget.Toast.LENGTH_SHORT).show()
                refreshInviteWarn()
            })
        }
        refreshInviteWarn()
        card.addView(UiKit.label(this,
            "Opens each person's chat and contact info; if a SINNOVATE group is already under Groups in common they are marked Joined, otherwise Add to groups is used with the default group below, falling back to the invite link if adding is blocked.",
            0.85f, false, UiKit.MUTED))
        card.addView(UiKit.sectionHeading(this, "Default group"))
        val cur = prefs.groupCheckName
        val isG2 = GroupFlow.norm(cur) == GroupFlow.norm(GroupFlow.GROUP_2)
        val isG1 = GroupFlow.norm(cur) == GroupFlow.norm(GroupFlow.GROUP_1)
        val track = SectionSave(this)
        var chosen = when {
            isG2 -> "g2"
            isG1 -> "g1"
            else -> "custom"
        }
        val name = UiKit.input(this, "Custom group name (exact, as shown in WhatsApp)", if (!isG1 && !isG2) cur else "")
        name.isEnabled = chosen == "custom"
        track.track("which", chosen).watch("name", name, "group_name")
        val whichDd = UiKit.dropdown(this,
            listOf("g2" to GroupFlow.GROUP_2 + "  (default)", "g1" to GroupFlow.GROUP_1, "custom" to "Custom name"), chosen) { id ->
            chosen = id
            name.isEnabled = id == "custom"
            track.set("which", id)
        }
        InfoMode.mark(whichDd, "group_default_dropdown")
        card.addView(whichDd)
        card.addView(name)
        val tplInit = prefs.groupInviteTemplate
        val linkInit = link.text.toString()
        val tpl = UiKit.input(this, "Invite message ({name} {link})", tplInit, lines = 2)
        val dmin = UiKit.input(this, "Delay min (s)", prefs.groupDelayMin.toString(), number = true)
        val dmax = UiKit.input(this, "Delay max (s)", prefs.groupDelayMax.toString(), number = true)
        track.watch("link", link, "group_link").watch("tpl", tpl, "group_tpl").watch("dmin", dmin, "group_dmin").watch("dmax", dmax, "group_dmax")
        card.addView(UiKit.sectionHeading(this, "Group invite link"))
        card.addView(link)
        card.addView(UiKit.sectionHeading(this, "Invite message ({name} {link})"))
        card.addView(tpl)
        card.addView(UiKit.sectionHeading(this, InvitePreview.HEADING))
        card.addView(InvitePreview.view(this, tpl, { GroupList.selected(prefs.inviteGroups) }, link, { prefs.inviteGroups }))
        card.addView(UiKit.sectionHeading(this, "Delay between contacts (seconds, randomised)"))
        val delays = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
        delays.addView(dmin, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(0, 0, UiKit.dp(this@SettingsActivity, 6), 0)
        })
        delays.addView(dmax, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(delays)
        // A051: the older "Check only, don't add" / "Send invite link if adding fails" switches are gone here;
        // the two toggles under "If the customer is not in the group" decide this.
        card.addView(track.button {
            val group = when (chosen) {
                "g2" -> GroupFlow.GROUP_2
                "g1" -> GroupFlow.GROUP_1
                else -> name.text.toString().trim()
            }
            if (group.isBlank() || GroupFlow.isStatusRow(group)) {
                track.fail("Not saved: type a valid group name (not My status)")
                return@button false
            }
            if (link.text.toString() != linkInit && link.text.toString().isNotBlank() &&
                !GroupList.cleanLink(link.text.toString()).startsWith("http", ignoreCase = true)) {
                track.fail("Not saved: the invite link must be a web address (https://chat.whatsapp.com/…)")
                return@button false
            }
            prefs.groupCheckName = group
            // A062: only the boxes that were changed are written, so a copy of this page that was opened earlier
            // can never put its old link or old message back over a newer saved one
            if (link.text.toString() != linkInit) {
                prefs.groupInviteLink = link.text.toString()
                link.setText(prefs.groupInviteLink)      // the box now shows exactly what is stored (just the address)
            }
            if (tpl.text.toString() != tplInit) prefs.groupInviteTemplate = tpl.text.toString()
            prefs.groupDelayMin = num(dmin, 8)
            prefs.groupDelayMax = num(dmax, 12)
            refreshInviteWarn()
            true
        })
        c.addView(card)
    }

    // ---- A024: AI jobs --------------------------------------------------------------------------
    private fun jobRow(card: android.widget.LinearLayout, title: String, on: Boolean?, detail: String, section: String) {
        val mark = when (on) { true -> "✔ "; false -> "✖ "; null -> "• " }
        val col = when (on) { true -> UiKit.GREEN; false -> UiKit.MUTED; null -> UiKit.INK }
        card.addView(UiKit.label(this, mark + title, 0.95f, true, col))
        card.addView(UiKit.label(this, detail, 0.85f, false, UiKit.MUTED))
        card.addView(UiKit.button(this, "Open", primary = false) { UiKit.scrollToSection(this, section) })
    }

    private fun addAiJobsCard(c: android.widget.LinearLayout) {
        val card = UiKit.card(this, "AI jobs", "🧠")
        card.tag = "ai_jobs"
        InfoMode.mark(card, "ai_jobs")
        card.addView(UiKit.label(this,
            "The work the AI does for you. Each row shows whether it is on; tap Open to change it. " +
            "Which AI does the work (provider, key, model) is set in AI setup below.", 0.85f, false, UiKit.MUTED))
        jobRow(card, "Auto-reply to customers", prefs.enabled,
            AutoReplyLog.statusLine(this, prefs, ChatStore(this)), "send")
        jobRow(card, "Reply in group chats", prefs.groups,
            "On, but approval is " + (if (prefs.groupApprovalRequired) "required (no automatic group send)"
                else "off (groups can be auto-replied)") + ".", "chats")
        jobRow(card, "Look at photos", prefs.livePhotos,
            "The AI reads photos customers send (for example the course on an advert).", "photos")
        jobRow(card, "Answer course and website questions", null,
            "Uses the svt.ac.tz website text, the course timetable and your extra notes.", "knowledge")
        jobRow(card, "Hand over to the Officer", null,
            "The AI adds a hidden tag when it cannot answer, so the chat appears in the Officer list.", "lists")
        jobRow(card, GroupInvitePolicy.SWITCH_LABEL,
            prefs.checkInviteAfterReply,
            if (prefs.checkInviteAfterReply)
                GroupInvitePolicy.modeLabel(prefs.inviteIfNotJoined) + " · default group: " + prefs.groupCheckName
            else "Off. Open Group check to turn it on and choose how to invite if they have not joined.",
            "group")
        prefs.lastGroupCheckLine.takeIf { it.isNotBlank() }?.let { line ->
            card.addView(UiKit.label(this, "Last: $line · " + SleepSchedule.dateTime(prefs.lastGroupCheckAt, prefs),
                0.85f, false, UiKit.MUTED))
        }
        jobRow(card, "Quote the customer's message when it isn't the latest", prefs.quoteNotLatest,
            "SINNO quotes the message it answers when newer messages or notices are below it.", "send")
        jobRow(card, "How the AI should reply (role and instructions)", null,
            "Your instruction text: tone, language rules and what to say. In AI setup.",
            if (include("ai")) "ai" else "persona")
        jobRow(card, "Try another AI if the main one fails", prefs.fallback,
            "Main AI: " + AiClient.label(prefs.provider) + ". Fallback uses any other AI that is connected.", "ai")
        // A060: Reply review (Claude) – on/off, report time, model, status
        card.addView(UiKit.divider(this))
        ReplyReviewUi.addJobBlock(this, card) { if (!isFinishing && !isDestroyed) build() }
        c.addView(card)
    }

    // [P014] A035: instructions box + Reset + its own Save (used inside AI setup, or alone)
    private fun addPersonaBlock(host: android.widget.LinearLayout) {
        host.addView(UiKit.label(this,
            "Instructions for the AI: role, tone, language rules and what to say. Tap Save after editing.",
            0.85f, false, UiKit.MUTED))
        val prompt = UiKit.input(this, "Instructions for the AI", prefs.systemPrompt, lines = 6)
        host.addView(prompt)
        // A038: draft id "system_prompt" is restored after build() / rotation; Save stays green
        val personaSave = SectionSave(this).watch("prompt", prompt, "system_prompt")
        host.addView(UiKit.button(this, "Reset to default text", primary = false) {
            prompt.setText(Prefs.DEFAULT_PROMPT)
        })
        host.addView(personaSave.button(alreadySaved = SectionSave.ALREADY_PROMPT) {
            val typed = prompt.text.toString()
            val blank = typed.isBlank()
            if (!prefs.setSystemPromptNow(typed)) {
                android.widget.Toast.makeText(this, "Couldn't save the instructions. Try again.",
                    android.widget.Toast.LENGTH_LONG).show()
                return@button false
            }
            if (blank) {
                prompt.setText(Prefs.DEFAULT_PROMPT)
                personaSave.markSaved(toast = false)
                android.widget.Toast.makeText(this, "Empty box – default text restored",
                    android.widget.Toast.LENGTH_LONG).show()
                return@button false
            }
            true
        })
    }

    // ---- A024: AI setup -------------------------------------------------------------------------
    private fun addAiSetupCards(c: android.widget.LinearLayout) {
        val ai = UiKit.card(this, "AI setup", "🔑")
        ai.tag = "ai"
        InfoMode.mark(ai, "settings_ai")
        ai.addView(UiKit.label(this,
            "Choose the main AI, then connect each provider below. Tap Connect API, copy the key on the page " +
            "that opens, and come back: SINNOGRAM finds the key, tests it and connects by itself.",
            0.85f, false, UiKit.MUTED))
        ai.addView(UiKit.sectionHeading(this, "Main AI"))
        val provider = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                AiClient.PROVIDERS.map { AiClient.label(it) })
            setSelection(AiClient.PROVIDERS.indexOf(prefs.provider).coerceAtLeast(0))
        }
        ai.addView(provider)
        ai.addView(UiKit.sectionHeading(this, "Fallback"))
        ai.addView(UiKit.switch(this, "If it fails, try the other AIs (that have keys)", prefs.fallback) { on -> prefs.fallback = on })
        val aiSave = SectionSave(this).track("provider", prefs.provider)
        provider.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                aiSave.set("provider", AiClient.PROVIDERS[pos])
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        })
        ai.addView(aiSave.button {
            prefs.provider = AiClient.PROVIDERS[provider.selectedItemPosition]
            true
        })
        // A035: the AI's instructions belong to AI setup (own Save button)
        ai.addView(UiKit.divider(this))
        ai.addView(UiKit.sectionHeading(this, "✍ How the AI should reply"))
        addPersonaBlock(ai)
        // A034: test path for the 🔔 bell
        ai.addView(UiKit.sectionHeading(this, "Test the 🔔 AI alert"))
        ai.addView(UiKit.label(this,
            "Adds a fake \"API key rejected\" problem for the main AI so you can see the bell appear. Open the bell and tap Dismiss to remove it.",
            0.85f, false, UiKit.MUTED))
        val sim = UiKit.button(this, "Simulate rejected key", primary = false) {
            AiAlerts.simulate(this)
            Toast.makeText(this, "Test alert added – look at the 🔔 in the title bar", Toast.LENGTH_LONG).show()
        }
        InfoMode.mark(sim, "ai_bell_simulate")
        ai.addView(sim)
        c.addView(ai)
        for (p in AiClient.PROVIDERS) addProviderCard(c, p)
    }

    private fun afterConnect(ok: Boolean, msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (!isFinishing && !isDestroyed) build()
    }

    private fun addProviderCard(c: android.widget.LinearLayout, p: String) {
        val label = AiClient.label(p)
        val card = UiKit.card(this, label, "🔌")
        card.tag = "ai_provider"
        InfoMode.mark(card, "ai_connect")
        val key = prefs.apiKey(p)
        val st = ProviderConnect.status[p]
        val connected = key.isNotBlank() && prefs.keyVerified(p)
        val (text, col) = when {
            st == "checking" -> "Checking the key…" to UiKit.MUTED
            st != null && st.startsWith("error") -> ("✖ " + st.removePrefix("error: ")) to UiKit.RED
            connected -> ("Connected ✓   key " + ProviderConnect.mask(key)) to UiKit.GREEN
            key.isNotBlank() -> ("Key saved, not tested yet   key " + ProviderConnect.mask(key)) to UiKit.MUTED
            else -> "Not connected" to UiKit.MUTED
        }
        card.addView(UiKit.label(this, text, 0.95f, true, col))
        if (key.isBlank()) {
            card.addView(UiKit.button(this, "Connect API", primary = true) {
                if (ProviderConnect.begin(this, p)) {
                    Toast.makeText(this, "Copy your $label key, then come back to SINNOGRAM", Toast.LENGTH_LONG).show()
                    build()
                } else Toast.makeText(this, "No browser found to open ${ProviderConnect.keyUrl(p)}", Toast.LENGTH_LONG).show()
            })
            if (ProviderConnect.pending == p) {
                card.addView(UiKit.label(this,
                    "Waiting for you to copy the key. Come back here and it connects automatically.",
                    0.85f, false, UiKit.MUTED))
            }
        } else {
            if (!connected) card.addView(UiKit.button(this, "Test connection", primary = true) {
                ProviderConnect.connect(this, p, key) { ok, msg -> afterConnect(ok, msg) }
                build()
            })
            card.addView(UiKit.button(this, "Disconnect", primary = false) {
                AlertDialog.Builder(this)
                    .setTitle("Disconnect $label?")
                    .setMessage("The saved key is removed from this phone. You can connect again any time.")
                    .setPositiveButton("Disconnect") { _, _ ->
                        ProviderConnect.disconnect(this, p)
                        build()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
        }
        card.addView(UiKit.label(this,
            if (key.isBlank()) "Or paste a key yourself" else "Replace the key",
            0.85f, false, UiKit.MUTED))
        val manual = UiKit.input(this, "Paste API key", "", secret = true)
        card.addView(manual)
        card.addView(UiKit.button(this, "Connect with this key", primary = false) {
            val k = ProviderConnect.extractKey(p, manual.text.toString()) ?: manual.text.toString().trim()
            if (k.isBlank()) {
                Toast.makeText(this, "Paste the API key first", Toast.LENGTH_SHORT).show()
            } else {
                manual.setText("")
                ProviderConnect.connect(this, p, k) { ok, msg -> afterConnect(ok, msg) }
                build()
            }
        })
        card.addView(UiKit.label(this, "Model", 0.85f, false, UiKit.MUTED))
        val m = UiKit.input(this, "Model (default ${prefs.defaultModel(p)})", prefs.model(p))
        card.addView(m)
        val modelSave = SectionSave(this).watch("model", m, "model_$p")
        card.addView(modelSave.button {
            prefs.setModel(p, m.text.toString())
            true
        })
        c.addView(card)
    }

    // Back from the provider's key page: look at the clipboard (needs window focus on Android 10+)
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ProviderConnect.checkClipboard(this) { ok, msg -> afterConnect(ok, msg) }
    }

    // [P010] Send one short test question with the key/model typed on screen (not yet saved)
    private fun testProvider(p: String, key: String, model: String) {
        if (key.isBlank()) {
            Toast.makeText(this, "Type the API key first", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Testing ${AiClient.label(p)}…", Toast.LENGTH_SHORT).show()
        val useModel = model.trim().ifEmpty { prefs.defaultModel(p) }
        io.execute {
            val result = try {
                "✔ " + AiClient.askDirect(p, key.trim(), useModel, "Reply in one short friendly sentence.",
                    listOf(AiClient.Msg("user", "Habari! Are you working?")))
            } catch (e: Exception) {
                "✖ ${e.message}"
            }
            runOnUiThread { Toast.makeText(this, result, Toast.LENGTH_LONG).show() }
        }
    }

    // [P012] Look for a newer version online and offer to install it
    private fun checkForUpdate(status: TextView) {
        status.text = "Checking…"
        io.execute {
            try {
                val rel = Updater.fetchLatest()
                val mine = Updater.installedVersion(this)
                runOnUiThread {
                    if (Updater.versionNumber(rel.version) <= Updater.versionNumber(mine)) {
                        status.text = "You're on the latest version ($mine)"
                    } else {
                        status.text = "New version available: ${rel.version}"
                        AlertDialog.Builder(this)
                            .setTitle("Update to ${rel.version}?")
                            .setMessage(rel.notes.ifBlank { "A new version of SINNOGRAM is ready." })
                            .setPositiveButton("Update") { _, _ -> startUpdate(rel, status) }
                            .setNegativeButton("Later") { _, _ ->
                                UpdateCheck.later(this)
                                build()
                            }
                            .show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Could not check: ${e.message}" }
            }
        }
    }

    // A029: same Starting download… + spinner path as the update card (installLatest).
    // Unknown-apps permission is handled inside installLatest (flag, resume on return).
    private fun startUpdate(rel: Updater.Release, status: TextView) {
        UpdateProgress.installLatest(this, rel)
    }
}
