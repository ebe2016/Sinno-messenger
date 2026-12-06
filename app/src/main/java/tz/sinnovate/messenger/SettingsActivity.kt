/*
 * File: SettingsActivity.kt
 * Purpose: Settings screen (opened with the gear icon).
 * What it does: Lets you set the AI provider and fallback, the API key and model for ChatGPT,
 *               Claude and Gemini (with a Test button each), the persona prompt, groups on/off,
 *               which WhatsApp apps to watch, backup mode for the Cloud API bot, human-like
 *               timing, quiet hours, pause and hourly limits, and ignore / reply-only lists.
 *               Nothing is stored until you tap Save. Also holds "Check for update", which
 *               installs new versions from the public GitHub releases repo.
 *               ver003: "Photos" card (live-photo switch and photo permission).
 *               ver004: "Course information" (live svt.ac.tz list + notes) and "Floating icon" cards.
 *               ver008: can be opened with EXTRA_CHECK_UPDATE so the floating panel's
 *               "Check for updates" reuses this screen's Update / permission dialogs.
 *               A019: a keyword search at the top; stronger section headers; the same
 *               search can be opened from the title-bar gear or the floating panel drawer.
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

class SettingsActivity : Activity() {

    companion object {
        const val EXTRA_CHECK_UPDATE = "check_update"

        const val EXTRA_SECTION = "section"
        const val EXTRA_SEARCH = "focus_search"

        // Open Settings and run the existing update check (used by the floating panel gear)
        fun launchCheck(ctx: Context) {
            ctx.startActivity(
                Intent(ctx, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_CHECK_UPDATE, true)
            )
        }

        // Open Settings, optionally scrolled to a section tag (updates, ai, persona, chats,
        // photos, knowledge, floating, timing, sleep, quiet)
        fun open(ctx: Context, section: String? = null) {
            val i = Intent(ctx, SettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (!section.isNullOrBlank()) i.putExtra(EXTRA_SECTION, section)
            ctx.startActivity(i)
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
    private var pendingCheck = false
    private var pendingSection: String? = null
    private var pendingSearch = false
    private var searchQuery = ""

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!InfoMode.consumeBack()) super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        build()
        showInstallStatus(intent)
        if (intent?.getBooleanExtra(EXTRA_CHECK_UPDATE, false) == true) pendingCheck = true
        pendingSection = intent?.getStringExtra(EXTRA_SECTION)
        if (intent?.getBooleanExtra(EXTRA_SEARCH, false) == true) pendingSearch = true
    }

    // Coming back from Android's permission screens: redraw so the ✔ / ✖ marks are current
    private var firstResume = true
    override fun onResume() {
        super.onResume()
        if (firstResume) firstResume = false else build()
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
        showInstallStatus(intent)
        if (intent?.getBooleanExtra(EXTRA_CHECK_UPDATE, false) == true) pendingCheck = true
        intent?.getStringExtra(EXTRA_SECTION)?.let { pendingSection = it }
        if (intent?.getBooleanExtra(EXTRA_SEARCH, false) == true) {
            pendingSearch = true
            focusSearch()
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
        if (requestCode == 7) Toast.makeText(this,
            if (ImageUtil.canReadPhotos(this)) "Photo access allowed" else
                "Photo access not allowed (choose \"Allow all\" if Android asks)", Toast.LENGTH_LONG).show()
    }

    private fun showInstallStatus(i: Intent?) {
        Updater.handleStatus(this, i)?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
    }

    private fun num(e: EditText, d: Int): Int = e.text.toString().trim().toIntOrNull() ?: d

    // [P001] Build the screen
    private fun build() {
        val empty = UiKit.label(this, "No settings match. Clear the search (✕) or try another word.",
            0.95f, true, UiKit.MUTED).apply {
            tag = "sinno_search_empty"
            visibility = android.view.View.GONE
            setPadding(0, UiKit.dp(this@SettingsActivity, 24), 0, UiKit.dp(this@SettingsActivity, 12))
        }
        InfoMode.mark(empty, "search_empty")
        val panelHits = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            tag = "sinno_panel_hits"
        }
        val searchBar = UiKit.searchBox(this, "Search settings", searchQuery) { q ->
            searchQuery = q
            filterSettings(q, empty, panelHits)
        }
        val c = UiKit.screen(this, "Settings", onGear = null, onBack = { finish() }, extraTop = searchBar)

        c.addView(empty)
        c.addView(panelHits)

        // [P011] App updates from the public releases repo
        val upd = UiKit.card(this, "App updates", "⬆")
        upd.tag = "updates"
        InfoMode.mark(upd, "updates")
        upd.addView(UiKit.label(this, "Installed: SINNO MESSENGER " + Updater.installedVersion(this), 0.9f))
        val status = UiKit.label(this, "", 0.85f, false, UiKit.MUTED)
        updateStatusView = status
        upd.addView(status)
        upd.addView(UiKit.button(this, "Check for update") { checkForUpdate(status) })
        UiKit.updateModeRows(this, upd)
        c.addView(upd)

        // A018: profile, PIN lock, backup and export
        val profCard = UiKit.card(this, "Profile & security", "👤")
        profCard.tag = "profile"
        InfoMode.mark(profCard, "profile_setup")
        profCard.addView(UiKit.label(this, Profile.summary(prefs), 0.9f, false, UiKit.MUTED))
        profCard.addView(UiKit.button(this, "Open profile, PIN lock and backup", primary = false) {
            ProfileActivity.open(this)
        })
        c.addView(profCard)

        // [P002] AI choice
        val ai = UiKit.card(this, "AI", "🤖")
        ai.tag = "ai"
        InfoMode.mark(ai, "settings_ai")
        ai.addView(UiKit.label(this, "Main AI", 0.9f, true))
        val provider = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                AiClient.PROVIDERS.map { AiClient.label(it) })
            setSelection(AiClient.PROVIDERS.indexOf(prefs.provider).coerceAtLeast(0))
        }
        ai.addView(provider)
        val fallback = UiKit.switch(this, "If it fails, try the other AIs (that have keys)", prefs.fallback) {}
        ai.addView(fallback)
        c.addView(ai)

        // [P003] One card per provider: key, model, test
        val keys = HashMap<String, EditText>()
        val models = HashMap<String, EditText>()
        for (p in AiClient.PROVIDERS) {
            val card = UiKit.card(this, AiClient.label(p))
            val k = UiKit.input(this, "API key", prefs.apiKey(p), secret = true)
            val m = UiKit.input(this, "Model (default ${prefs.defaultModel(p)})", prefs.model(p))
            keys[p] = k
            models[p] = m
            card.addView(UiKit.label(this, "API key", 0.85f, false, UiKit.MUTED))
            card.addView(k)
            card.addView(UiKit.label(this, "Model", 0.85f, false, UiKit.MUTED))
            card.addView(m)
            card.addView(UiKit.button(this, "Test ${AiClient.label(p)}", primary = false) {
                testProvider(p, k.text.toString(), m.text.toString())
            })
            c.addView(card)
        }

        // [P004] Persona prompt
        val persona = UiKit.card(this, "How the AI should reply", "✍")
        persona.tag = "persona"
        val prompt = UiKit.input(this, "Instructions for the AI", prefs.systemPrompt, lines = 6)
        persona.addView(prompt)
        persona.addView(UiKit.button(this, "Reset to default text", primary = false) {
            prompt.setText(Prefs.DEFAULT_PROMPT)
        })
        c.addView(persona)

        // [P005] Which chats
        val chats = UiKit.card(this, "Which chats", "💬")
        chats.tag = "chats"
        InfoMode.mark(chats, "settings_chats")
        val groups = UiKit.switch(this, "Reply in group chats", prefs.groups) {}
        val wa = UiKit.switch(this, "Watch WhatsApp", prefs.watchWhatsApp) {}
        val wab = UiKit.switch(this, "Watch WhatsApp Business", prefs.watchBusiness) {}
        val ignore = UiKit.input(this, "e.g. Mama, +255712…", prefs.ignoreList)
        val only = UiKit.input(this, "leave empty to answer everyone", prefs.onlyList)
        chats.addView(groups)
        chats.addView(wa)
        chats.addView(wab)
        chats.addView(UiKit.label(this, "Never reply to (comma-separated names/numbers)", 0.85f, false, UiKit.MUTED))
        chats.addView(ignore)
        chats.addView(UiKit.label(this, "Reply ONLY to (comma-separated, optional)", 0.85f, false, UiKit.MUTED))
        chats.addView(only)
        c.addView(chats)

        val lists = UiKit.card(this, "Waiting and Officer lists", "📑")
        lists.tag = "lists"
        val confirmSw = UiKit.switch(this, "Confirm before clearing", prefs.confirmClear) { on ->
            prefs.confirmClear = on
        }
        InfoMode.mark(confirmSw, "confirm_clear")
        lists.addView(confirmSw)
        lists.addView(UiKit.label(this,
            "When this is on, Clear and the swipe delete icon ask for a second tap. When it is off, one tap removes the row.",
            0.85f, false, UiKit.MUTED))
        lists.addView(UiKit.label(this, "Keep answered chats", 0.85f, false, UiKit.MUTED).apply {
            setPadding(0, UiKit.dp(this@SettingsActivity, 8), 0, 0)
        })
        var keepH = prefs.keepAnsweredHours
        val keep24 = UiKit.button(this, "24 hours" + if (keepH == 24) "  ●" else "", primary = keepH == 24) {}
        val keepUntil = UiKit.button(this, "Until cleared" + if (keepH == 0) "  ●" else "", primary = keepH == 0) {}
        fun refreshKeep() {
            keep24.text = "24 hours" + if (keepH == 24) "  ●" else ""
            keepUntil.text = "Until cleared" + if (keepH == 0) "  ●" else ""
        }
        keep24.setOnClickListener { keepH = 24; prefs.keepAnsweredHours = 24; refreshKeep() }
        keepUntil.setOnClickListener { keepH = 0; prefs.keepAnsweredHours = 0; refreshKeep() }
        InfoMode.mark(keep24, "keep_answered")
        InfoMode.mark(keepUntil, "keep_answered")
        lists.addView(keep24)
        lists.addView(keepUntil)
        lists.addView(UiKit.label(this,
            "A green ✓ chat stays on the Waiting list until you clear it, or for 24 hours if you chose that. A new message from the customer turns it red and moves it to the top. The Waiting count only includes unanswered (red) chats.",
            0.85f, false, UiKit.MUTED))
        c.addView(lists)

        // [P006] Backup mode for the Cloud API bot on the same number
        val backup = UiKit.card(this, "Backup mode (Cloud API bot)", "☁")
        backup.tag = "backup"
        InfoMode.mark(backup, "settings_backup")
        backup.addView(UiKit.label(this,
            "Turn this ON while coexistence is active and the Cloud API bot is answering this " +
            "number. The app then stays silent and only logs. Turn it OFF to let the app reply.",
            0.85f, false, UiKit.MUTED))
        val coexist = UiKit.switch(this, "Cloud API bot is active on this number", prefs.coexistActive) {}
        backup.addView(coexist)
        c.addView(backup)

        // [P014] Photos (ver003): let the AI look at photos customers send
        val photosCard = UiKit.card(this, "Photos", "📷")
        photosCard.tag = "photos"
        InfoMode.mark(photosCard, "settings_photos")
        photosCard.addView(UiKit.label(this,
            "Imported chats: the AI sees the photos when you export with \"Include media\".\n" +
            "Live messages: the app takes the photo WhatsApp auto-downloads, so turn on photo " +
            "auto-download in WhatsApp (Settings → Storage and data). If two chats send photos at the " +
            "same moment, the photo is skipped to avoid mixing them up.", 0.85f, false, UiKit.MUTED))
        val livePhotos = UiKit.switch(this, "Let the AI see photos in live messages", prefs.livePhotos) {}
        photosCard.addView(livePhotos)
        val canRead = ImageUtil.canReadPhotos(this)
        photosCard.addView(UiKit.label(this,
            if (canRead) "✔ Photo access allowed" else "✖ Photo access not allowed yet",
            0.9f, true, if (canRead) UiKit.GREEN else UiKit.RED))
        if (!canRead) photosCard.addView(UiKit.button(this, "Allow photo access") {
            requestPermissions(arrayOf(ImageUtil.photoPermission()), 7)
        })
        c.addView(photosCard)

        // [P015] Course information (ver004): live list from svt.ac.tz + your own notes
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
        courses.addView(UiKit.withGear(this, refreshBtn, "Knowledge refresh interval") {
            val choices = listOf(15, 30, 60, 180)
            val labels = choices.map { m ->
                val name = when (m) { 15 -> "Every 15 minutes"; 30 -> "Every 30 minutes"; 60 -> "Every hour"; else -> "Every 3 hours" }
                if (prefs.knowRefreshMinutes == m) "$name (selected)" else name
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Auto-refresh knowledge")
                .setItems(labels) { _, which ->
                    prefs.knowRefreshMinutes = choices[which]
                    Toast.makeText(this, "Knowledge will refresh ${labels[which].substringAfter("Every ").substringBefore(" (")}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Close", null)
                .show()
        })
        val notes = UiKit.input(this, "Extra course information (optional)", prefs.courseNotes, lines = 4)
        courses.addView(notes)
        c.addView(courses)

        // [P016] Floating SINNO-MSG icon over WhatsApp (ver004)
        val fl = UiKit.card(this, "Floating icon over WhatsApp", "◉")
        fl.tag = "floating"
        InfoMode.mark(fl, "floating")
        val bubbleOn = UiKit.switch(this, "Show the SINNO-MSG floating icon", prefs.bubbleOn) {}
        fl.addView(bubbleOn)
        fl.addView(UiKit.label(this, "Floating icon: Show on all apps / WhatsApp only", 0.85f, false, UiKit.MUTED))
        val modeAll = UiKit.button(this, "Show on all apps" + if (prefs.bubbleMode != "whatsapp") "  ●" else "",
            primary = prefs.bubbleMode != "whatsapp") {}
        val modeWa = UiKit.button(this, "WhatsApp only" + if (prefs.bubbleMode == "whatsapp") "  ●" else "",
            primary = prefs.bubbleMode == "whatsapp") {}
        var chosenMode = prefs.bubbleMode
        fun refreshModes() {
            modeAll.text = "Show on all apps" + if (chosenMode != "whatsapp") "  ●" else ""
            modeWa.text = "WhatsApp only" + if (chosenMode == "whatsapp") "  ●" else ""
        }
        modeAll.setOnClickListener { chosenMode = "all"; refreshModes() }
        modeWa.setOnClickListener { chosenMode = "whatsapp"; refreshModes() }
        fl.addView(modeAll)
        fl.addView(modeWa)
        fl.addView(UiKit.label(this,
            "On all apps the icon stays on the home screen and over other apps. WhatsApp only hides it when you leave WhatsApp.",
            0.85f, false, UiKit.MUTED))
        val lockSw = UiKit.switch(this, "Also on lock screen", prefs.bubbleLockScreen) { on ->
            prefs.bubbleLockScreen = on
            if (on && !LockNotify.canNotify(this)) {
                Toast.makeText(this, "Allow notifications so the lock-screen controls can appear", Toast.LENGTH_LONG).show()
                LockNotify.openNotificationSettings(this)
            }
            LockNotify.sync(this)
        }
        InfoMode.mark(lockSw, "lock_screen")
        fl.addView(lockSw)
        fl.addView(UiKit.label(this,
            "Android will not draw the floating icon over the lock screen on this phone. When this is on, a notification on the lock screen opens a SINNO panel there (status, pause, sleep, auto-reply). Anyone holding the phone could pause or wake the AI. Customer messages are never shown on the lock screen.",
            0.85f, false, UiKit.MUTED))
        if (prefs.bubbleLockScreen && !LockNotify.canNotify(this)) {
            fl.addView(UiKit.label(this, "✖ Notifications are off — the lock-screen controls cannot appear.",
                0.9f, true, UiKit.RED))
            fl.addView(UiKit.button(this, "Allow notifications") { LockNotify.openNotificationSettings(this) })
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

        // [P007] Human-like timing and limits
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
            "Pause a chat after you reply/open it (min)" to pause,
            "Most replies per chat per hour" to perHour,
            "Messages of history sent to the AI" to history
        ).forEach { (t, e) ->
            timing.addView(UiKit.label(this, t, 0.85f, false, UiKit.MUTED))
            timing.addView(e)
        }
        c.addView(timing)

        // [P017] Overnight sleep schedule (ver010)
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
        val sleepOn = UiKit.switch(this, "Sleep schedule on", prefs.sleepEnabled) {}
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
        val sleepTimes = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        sleepTimes.addView(sleepStartBtn)
        sleepTimes.addView(sleepEndBtn)
        val timeGearRow = UiKit.withGear(this, sleepTimes, "Time format") {
            SleepSchedule.showFormatChooser(this, prefs) { build() }
        }
        InfoMode.mark(timeGearRow.getChildAt(1), "time_format")
        sleep.addView(timeGearRow)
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

        // [P008] Quiet hours
        val quiet = UiKit.card(this, "Quiet hours", "🌙")
        quiet.tag = "quiet"
        InfoMode.mark(quiet, "settings_quiet")
        val quietOn: Switch = UiKit.switch(this, "No replies during quiet hours", prefs.quietOn) {}
        val qs = UiKit.input(this, "0–23", prefs.quietStart.toString(), number = true)
        val qe = UiKit.input(this, "0–23", prefs.quietEnd.toString(), number = true)
        quiet.addView(quietOn)
        quiet.addView(UiKit.label(this, "Start hour (24h)", 0.85f, false, UiKit.MUTED))
        quiet.addView(qs)
        quiet.addView(UiKit.label(this, "End hour (24h)", 0.85f, false, UiKit.MUTED))
        quiet.addView(qe)
        c.addView(quiet)

        // [P009] Save everything
        fun commitSettings() {
            prefs.provider = AiClient.PROVIDERS[provider.selectedItemPosition]
            prefs.fallback = fallback.isChecked
            for (p in AiClient.PROVIDERS) {
                prefs.setApiKey(p, keys[p]!!.text.toString())
                prefs.setModel(p, models[p]!!.text.toString())
            }
            prefs.systemPrompt = prompt.text.toString()
            prefs.groups = groups.isChecked
            prefs.watchWhatsApp = wa.isChecked
            prefs.watchBusiness = wab.isChecked
            prefs.ignoreList = ignore.text.toString()
            prefs.onlyList = only.text.toString()
            prefs.coexistActive = coexist.isChecked
            prefs.livePhotos = livePhotos.isChecked
            prefs.courseNotes = notes.text.toString()
            prefs.bubbleOn = bubbleOn.isChecked
            prefs.bubbleMode = chosenMode
            prefs.bubbleLockScreen = lockSw.isChecked
            prefs.confirmClear = confirmSw.isChecked
            prefs.keepAnsweredHours = keepH
            LockNotify.sync(this)
            prefs.setReplyDelay(num(readMin, 10), num(readMax, 60))
            prefs.pauseMinutes = num(pause, 60)
            prefs.maxPerHour = num(perHour, 6)
            prefs.historySize = num(history, 10)
            prefs.sleepEnabled = sleepOn.isChecked
            prefs.sleepStart = SleepSchedule.format(sleepStartAt)
            prefs.sleepEnd = SleepSchedule.format(sleepEndAt)
            prefs.sleepUserSet = true
            prefs.quietOn = quietOn.isChecked
            prefs.quietStart = num(qs, 22)
            prefs.quietEnd = num(qe, 7)
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            finish()
        }
        c.addView(UiKit.button(this, "Save") {
            SleepSchedule.confirmLongWindow(this, prefs, sleepStartAt, sleepEndAt) { commitSettings() }
        })
        if (searchQuery.isNotBlank()) filterSettings(searchQuery, empty, panelHits)
    }

    private fun filterSettings(q: String, empty: android.widget.TextView, panelHits: android.widget.LinearLayout) {
        val content = empty.parent as? android.widget.LinearLayout ?: return
        var any = false
        for (i in 0 until content.childCount) {
            val v = content.getChildAt(i)
            if (v === empty || v === panelHits) continue
            // Keep the Save button visible; it is a Button, not a card
            if (v is android.widget.Button) { v.visibility = android.view.View.VISIBLE; continue }
            val ok = SettingsQuery.matches(q, SettingsQuery.haystack(v, extraKeywords(v.tag)))
            v.visibility = if (ok || q.isBlank()) android.view.View.VISIBLE else android.view.View.GONE
            if (ok || q.isBlank()) any = true
        }
        fillPanelHits(q, panelHits)
        val panelAny = panelHits.childCount > 0
        empty.visibility = if (!any && !panelAny && q.isNotBlank()) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun extraKeywords(tag: Any?): String = when (tag?.toString()) {
        "updates" -> "update version automatic manual check for update"
        "profile" -> "profile pin lock backup restore export signature photo security"
        "ai" -> "ai provider chatgpt claude gemini api key model fallback"
        "persona" -> "prompt persona instructions knowledge"
        "chats" -> "chats groups ignore reply-only whatsapp business auto-reply"
        "lists" -> "waiting officer lists clear confirm answered tabs"
        "backup" -> "backup mode cloud api bot coexistence silent"
        "photos" -> "photos picture image live photos"
        "knowledge" -> "knowledge website course timetable extra notes"
        "floating" -> "floating bubble overlay icon lock screen"
        "timing" -> "timing reply delay pause hourly limit history"
        "sleep" -> "sleep sleeping night schedule bedtime wake"
        "quiet" -> "quiet hours night silent mute dnd"
        else -> ""
    }

    private fun fillPanelHits(q: String, host: android.widget.LinearLayout) {
        host.removeAllViews()
        if (q.isBlank()) return
        data class Hit(val title: String, val sub: String, val section: String, val keys: String)
        val hits = listOf(
            Hit("Send mode", "In the floating panel gear — Manual or Automatic when you tap reply.", "send",
                "send mode automatic send manual send draft tap send course link"),
            Hit("Pause length", "In the floating panel gear — how long Pause AI lasts.", "pause",
                "pause pause ai pause length"),
            Hit("Group check options", "In the floating panel gear — default group, invite link and delays.", "group",
                "group check whatsapp group invite joined add to groups"),
            Hit("Quick actions & list options", "In the floating panel gear — which buttons to show, confirm before clearing.", "lists",
                "quick actions tabs lists confirm answered")
        )
        for (h in hits) {
            if (!SettingsQuery.matches(q, h.title + " " + h.sub + " " + h.keys)) continue
            val card = UiKit.card(this, h.title, "▣")
            InfoMode.mark(card, "search_panel_jump")
            card.addView(UiKit.label(this, h.sub, 0.9f, false, UiKit.MUTED))
            card.addView(UiKit.button(this, "Open in the floating panel", primary = false) {
                val svc = WaListenerService.instance
                if (svc != null) {
                    finish()
                    svc.openGear(h.section)
                } else {
                    android.widget.Toast.makeText(this,
                        "Open the SINNO icon, then the title-bar gear, to change this.",
                        android.widget.Toast.LENGTH_LONG).show()
                }
            })
            host.addView(card)
        }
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
                            .setMessage(rel.notes.ifBlank { "A new version of SINNO MESSENGER is ready." })
                            .setPositiveButton("Update") { _, _ -> startUpdate(rel, status) }
                            .setNegativeButton("Later", null)
                            .show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Could not check: ${e.message}" }
            }
        }
    }

    // [P013] First time only: send the user to the one switch that allows installing updates
    private fun startUpdate(rel: Updater.Release, status: TextView) {
        if (!Updater.canInstall(this)) {
            AlertDialog.Builder(this)
                .setTitle("Allow updates")
                .setMessage("Android needs your OK once. On the next screen turn on " +
                    "\"Allow from this source\", come back, and tap Update again.")
                .setPositiveButton("Open setting") { _, _ -> Updater.openInstallPermission(this) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        status.text = "Downloading ${rel.version}… 0%"
        io.execute {
            try {
                Updater.downloadAndInstall(this, rel.apkUrl) { pct ->
                    runOnUiThread { status.text = "Downloading ${rel.version}… $pct%" }
                }
                runOnUiThread { status.text = "Downloaded – confirm Install when Android asks." }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Update failed: ${e.message}" }
            }
        }
    }
}
