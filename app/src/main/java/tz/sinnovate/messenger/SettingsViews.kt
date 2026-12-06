/*
 * File: SettingsViews.kt
 * Purpose: The View / Sort / "Show only unattended" options of the Settings screens, and the
 *          ✔ Done / ✖ Not now footer on every section (A034).
 * What it does: After SettingsActivity has built its cards (one card per section, tagged with the
 *               section key) this class decorates them for the chosen view:
 *               - List: the long page as before.
 *               - Cards: one section at a time, like a deck. Drag the ⠿ bar at the top of the card
 *                 downwards: the card slides down and fades out, and the next one comes in from
 *                 behind (a little smaller and higher) and settles in front. Previous / Next and
 *                 "3 / 27" are in the bar above the cards.
 *               - Steps: numbered sections that open one at a time (tap a heading), with Next.
 *               Sort: Default order or Unattended first (not marked ✔ Done first, done last).
 *               Each section ends with ✔ Done (runs that section's Save if it has unsaved changes,
 *               then marks it attended) and ✖ Not now (marks it not attended); a badge on the
 *               section title shows ✔ Done / ✖ Not now / • To do. State is kept per section key in
 *               Prefs. Search keeps working in every view: while searching, all matching sections
 *               are shown (opened), whatever the view and the "only unattended" switch.
 *               A035: ✔ Done runs every unsaved Save in a section (AI setup has two).
 *               A042: one slim toolbar (View ▾ · Sort ▾ · To do toggle) with a progress bar, and
 *               Sort → "My order" with a Reorder screen (⠿ drag or ▲ ▼, Reset, Save) so any
 *               section can be moved, e.g. App updates to number 1.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class SettingsViews(
    private val act: Activity,
    private val prefs: Prefs,
    private val extra: (Any?) -> String,
    private val rebuild: () -> Unit
) {
    companion object {
        const val LIST = "list"
        const val CARDS = "cards"
        const val STEPS = "steps"
        val VIEWS = listOf(LIST to "List (all settings)", CARDS to "Cards (one at a time)", STEPS to "Steps (open one by one)")
        val SORTS = listOf("default" to "Default order", "unattended" to "To do first", "mine" to "My order")
        const val REORDER = "reorder"
        const val DONE = "done"
        const val NOT_NOW = "notnow"

        // Kept across rebuilds (coming back from another screen keeps your place)
        @Volatile var deckKey: String? = null
        @Volatile var stepKey: String? = null

        // Pure (mirrored in tools/test_settings_views.py)
        fun order(keys: List<String>, state: (String) -> String, sort: String, mine: List<String> = emptyList()): List<String> =
            when (sort) {
                "unattended" -> keys.filter { state(it) != DONE } + keys.filter { state(it) == DONE }
                // A042: saved order first (only keys on this screen), the rest in default order
                "mine" -> mine.filter { it in keys }.distinct() + keys.filter { it !in mine }
                else -> keys
            }

        fun savedOrder(raw: String): List<String> = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }

        // Saving this screen's order keeps the order of sections that live on other screens
        fun mergeOrder(screen: List<String>, old: List<String>): List<String> = screen + old.filter { it !in screen }

        fun badge(state: String): String = when (state) {
            DONE -> "✔ Done"
            NOT_NOW -> "✖ Not now"
            else -> "• To do"
        }

        fun position(index: Int, total: Int): String = if (total <= 0) "0 / 0" else "${index + 1} / $total"
    }

    private class Section(val key: String, val card: LinearLayout, val title: TextView?, val titleText: String) {
        var badge: TextView? = null
        var header: View? = null
        var body: LinearLayout? = null      // Steps view: everything under the heading
    }

    private val mode = prefs.settingsView.let { if (it == CARDS || it == STEPS) it else LIST }
    private val sections = ArrayList<Section>()
    private var content: LinearLayout? = null
    private var empty: TextView? = null
    private var nav: LinearLayout? = null
    private var posLabel: TextView? = null
    private var peek: View? = null
    private var allDone: TextView? = null
    private var counter: TextView? = null
    private var progFill: View? = null
    private var progRest: View? = null
    private var query = ""
    private var pool: List<Section> = emptyList()
    private var animating = false

    private fun dp(v: Int) = UiKit.dp(act, v)

    // ---- A042: one slim toolbar: [▤ View ▾] [⇅ Sort ▾] [☐ To do], then a progress bar ----
    fun bar(): View {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(6))
            tag = "sinno_view_bar"
        }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val viewShort = mapOf(LIST to "List", CARDS to "Cards", STEPS to "Steps")
        val viewChip = chip("▤ " + (viewShort[mode] ?: "List") + " ▾", false)
        viewChip.setOnClickListener {
            menu(viewChip, VIEWS) { id -> prefs.settingsView = id; rebuild() }
        }
        InfoMode.mark(viewChip, "settings_view")
        val sortNow = SORTS.firstOrNull { it.first == prefs.settingsSort }?.second ?: "Default order"
        val sortChip = chip("⇅ $sortNow ▾", false)
        sortChip.setOnClickListener {
            menu(sortChip, SORTS + (REORDER to "Reorder sections…")) { id ->
                if (id == REORDER) openReorder() else { prefs.settingsSort = id; rebuild() }
            }
        }
        InfoMode.mark(sortChip, "settings_sort")
        val todoChip = chip(if (prefs.settingsOnlyUnattended) "☑ To do" else "☐ To do", prefs.settingsOnlyUnattended)
        todoChip.contentDescription = "Show only unattended"
        todoChip.setOnClickListener {
            val on = !prefs.settingsOnlyUnattended
            prefs.settingsOnlyUnattended = on
            todoChip.text = if (on) "☑ To do" else "☐ To do"
            styleChip(todoChip, on)
            update(query)
        }
        InfoMode.mark(todoChip, "settings_only_unattended")
        row.addView(viewChip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) })
        row.addView(sortChip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f).apply { setMargins(0, 0, dp(6), 0) })
        row.addView(todoChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(row)

        // Progress: thin bar + "1 of 16 done"
        val line = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val track = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x1F128C7E); cornerRadius = dp(3).toFloat()
            }
            clipToOutline = true
        }
        val fill = View(act).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(UiKit.GREEN); cornerRadius = dp(3).toFloat()
            }
        }
        val rest = View(act)
        track.addView(fill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f))
        track.addView(rest, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        progFill = fill; progRest = rest
        line.addView(track, LinearLayout.LayoutParams(0, dp(6), 1f).apply { setMargins(0, 0, dp(10), 0) })
        val cnt = UiKit.label(act, "", 0.8f, false, UiKit.MUTED)
        counter = cnt
        line.addView(cnt)
        box.addView(line)
        return box
    }

    // Small rounded chip used by the toolbar
    private fun chip(label: String, on: Boolean): TextView = TextView(act).apply {
        text = label
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(act) * 0.85f)
        setPadding(dp(10), dp(7), dp(10), dp(7))
        isClickable = true
        styleChip(this, on)
    }

    private fun styleChip(t: TextView, on: Boolean) {
        t.setTextColor(if (on) android.graphics.Color.WHITE else UiKit.GREEN_DARK)
        t.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(if (on) UiKit.GREEN else android.graphics.Color.WHITE)
            setStroke(dp(1), UiKit.GREEN)
            cornerRadius = dp(18).toFloat()
        }
    }

    private fun menu(anchor: View, items: List<Pair<String, String>>, onPick: (String) -> Unit) {
        val pm = android.widget.PopupMenu(act, anchor)
        items.forEachIndexed { i, (_, label) -> pm.menu.add(0, i, i, label) }
        pm.setOnMenuItemClickListener { mi -> items.getOrNull(mi.itemId)?.let { onPick(it.first) }; true }
        pm.show()
    }

    // ---- A042: Reorder screen: ⠿ drag or ▲ ▼, Reset to default, Save ----
    private fun openReorder() {
        if (sections.isEmpty()) return
        val defaultKeys = sections.map { it.key }.let { cur ->
            // default order = how SettingsActivity built them, i.e. order() with "default"
            cur.sortedBy { k -> defaultIndex[k] ?: Int.MAX_VALUE }
        }
        val titles = sections.associate { it.key to it.titleText }
        val work = ArrayList(order(defaultKeys, { prefs.sectionAttended(it) }, "mine", savedOrder(prefs.settingsOrder)))
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        val scroll = ScrollView(act).apply { addView(list) }

        fun render() {
            list.removeAllViews()
            work.forEachIndexed { i, key ->
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6), dp(4), dp(6), dp(4))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(0xFFF7F9FA.toInt()); cornerRadius = dp(10).toFloat(); setStroke(dp(1), 0x14000000)
                    }
                }
                val handle = UiKit.label(act, "⠿", 1.3f, true, UiKit.MUTED).apply {
                    setPadding(dp(6), dp(6), dp(10), dp(6)); contentDescription = "Drag to move"
                }
                row.addView(handle)
                row.addView(UiKit.label(act, "${i + 1}. ${titles[key] ?: key}", 0.95f, true, UiKit.INK),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                fun arrow(sym: String, desc: String, enabled: Boolean, move: Int) = TextView(act).apply {
                    text = sym; contentDescription = desc; gravity = Gravity.CENTER
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(act))
                    setTextColor(if (enabled) UiKit.GREEN_DARK else 0x33000000)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    if (enabled) setOnClickListener {
                        java.util.Collections.swap(work, i, i + move); render()
                    }
                }
                row.addView(arrow("▲", "Move up", i > 0, -1))
                row.addView(arrow("▼", "Move down", i < work.size - 1, 1))
                // Drag the ⠿ handle: one row per row-height of movement
                var startY = 0f; var at = i
                handle.setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { v.parent?.requestDisallowInterceptTouchEvent(true); startY = ev.rawY; at = i; row.alpha = 0.6f; true }
                        MotionEvent.ACTION_MOVE -> {
                            val h = maxOf(row.height + dp(6), dp(40))
                            val steps = ((ev.rawY - startY) / h).toInt()
                            val target = (i + steps).coerceIn(0, work.size - 1)
                            row.translationY = ev.rawY - startY
                            at = target
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            row.alpha = 1f; row.translationY = 0f
                            if (at != i) { val k = work.removeAt(i); work.add(at, k) }
                            render(); true
                        }
                        else -> false
                    }
                }
                list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(0, dp(3), 0, dp(3)) })
            }
        }
        render()
        val d = android.app.AlertDialog.Builder(act)
            .setTitle("Reorder sections")
            .setMessage("Drag ⠿ or use ▲ ▼. Number 1 shows first.")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                prefs.settingsOrder = mergeOrder(work, savedOrder(prefs.settingsOrder)).joinToString(",")
                prefs.settingsSort = "mine"
                Toast.makeText(act, "Order saved", Toast.LENGTH_SHORT).show()
                rebuild()
            }
            .setNeutralButton("Reset") { _, _ ->
                prefs.settingsOrder = savedOrder(prefs.settingsOrder).filter { it !in defaultKeys }.joinToString(",")
                prefs.settingsSort = "default"
                Toast.makeText(act, "Default order restored", Toast.LENGTH_SHORT).show()
                rebuild()
            }
            .setNegativeButton("Cancel", null)
            .create()
        d.show()
    }

    // Default position of each section (as built), remembered before sorting
    private val defaultIndex = HashMap<String, Int>()

    // ---- decorate the built cards ----
    fun attach(content: LinearLayout, empty: TextView) {
        this.content = content
        this.empty = empty
        sections.clear()
        val seen = HashMap<String, Int>()
        for (i in 0 until content.childCount) {
            val v = content.getChildAt(i) as? LinearLayout ?: continue
            val tag = v.tag as? String ?: continue
            if (tag.startsWith("sinno_")) continue
            val n = (seen[tag] ?: 0) + 1
            seen[tag] = n
            val key = if (n == 1) tag else "${tag}_$n"
            val header = v.getChildAt(0) as? LinearLayout
            val title = if (header != null && header.orientation == LinearLayout.HORIZONTAL)
                header.getChildAt(header.childCount - 1) as? TextView else null
            val s = Section(key, v, title, title?.text?.toString() ?: "")
            s.header = if (title != null) header else null
            sections.add(s)
        }
        if (sections.isEmpty()) return
        defaultIndex.clear()
        sections.forEachIndexed { i, s -> defaultIndex[s.key] = i }

        // Sort (stable): unattended first, or your own order (A042)
        val ordered = order(sections.map { it.key }, { prefs.sectionAttended(it) }, prefs.settingsSort,
            savedOrder(prefs.settingsOrder))
            .mapNotNull { k -> sections.firstOrNull { it.key == k } }
        val first = sections.minOf { content.indexOfChild(it.card) }
        sections.forEach { content.removeView(it.card) }
        ordered.forEachIndexed { i, s -> content.addView(s.card, first + i) }
        sections.clear(); sections.addAll(ordered)

        sections.forEach { s ->
            addBadge(s)
            if (mode == STEPS) wrapBody(s)
            addFooter(s)
            if (mode == CARDS) addGrip(s)
        }

        val done = UiKit.label(act, "Nothing left to do here ✔ — every section is marked Done. Untick \"Show only unattended\" to see them all.",
            0.95f, true, UiKit.GREEN_DARK).apply {
            tag = "sinno_all_done"
            visibility = View.GONE
            setPadding(0, dp(24), 0, dp(12))
        }
        allDone = done
        content.addView(done, first)

        if (mode == CARDS) {
            val n = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                tag = "sinno_deck_nav"
            }
            val prev = UiKit.button(act, "◀ Previous", primary = false) { prev() }
            val next = UiKit.button(act, "Next ▶", primary = false) { next() }
            val pos = UiKit.label(act, "", 1f, true, UiKit.GREEN_DARK).apply { gravity = Gravity.CENTER }
            posLabel = pos
            n.addView(prev, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            n.addView(pos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f))
            n.addView(next, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            InfoMode.mark(n, "deck_nav")
            nav = n
            content.addView(n, first)
            // A thin card edge under the front card: the next card waiting behind it
            peek = View(act).apply {
                tag = "sinno_deck_peek"
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(android.graphics.Color.WHITE)
                    setStroke(dp(1), 0x33128C7E)
                    cornerRadius = dp(14).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(14)).apply {
                    setMargins(dp(18), -dp(16), dp(18), dp(12))
                }
                elevation = 0f
            }
        }
    }

    private fun addBadge(s: Section) {
        val h = s.header as? LinearLayout ?: return
        val b = UiKit.label(act, "", 0.8f, true, UiKit.MUTED).apply { setPadding(dp(6), 0, 0, 0) }
        s.badge = b
        h.addView(b)
        paintBadge(s)
    }

    private fun paintBadge(s: Section) {
        val st = prefs.sectionAttended(s.key)
        s.badge?.text = badge(st)
        s.badge?.setTextColor(when (st) { DONE -> UiKit.GREEN; NOT_NOW -> UiKit.RED; else -> UiKit.MUTED })
    }

    private fun wrapBody(s: Section) {
        val card = s.card
        if (s.header == null || card.childCount < 2) return
        val body = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val kids = (1 until card.childCount).map { card.getChildAt(it) }
        kids.forEach { card.removeView(it); body.addView(it) }
        card.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        s.body = body
        s.header?.isClickable = true
        s.header?.setOnClickListener {
            stepKey = if (stepKey == s.key && query.isBlank()) "" else s.key
            update(query)
        }
    }

    private fun addFooter(s: Section) {
        val host = s.body ?: s.card
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            tag = "sinno_section_footer"
            setPadding(0, dp(10), 0, 0)
        }
        val done = UiKit.button(act, "✔ Done", primary = true) { markDone(s) }
        val notNow = UiKit.button(act, "✖ Not now", primary = false) { mark(s, NOT_NOW) }
        InfoMode.mark(done, "section_done")
        InfoMode.mark(notNow, "section_done")
        row.addView(done, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(4), 0) })
        row.addView(notNow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, 0, 0) })
        host.addView(UiKit.divider(act).apply { (layoutParams as? LinearLayout.LayoutParams)?.setMargins(0, dp(14), 0, 0) })
        host.addView(row)
        if (mode == STEPS) host.addView(UiKit.button(act, "Next ▶", primary = false) { advance(s, mark = false) })
    }

    private fun addGrip(s: Section) {
        val grip = UiKit.label(act, "⠿  Drag this card down for the next one", 0.85f, false, UiKit.MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(10))
            tag = "sinno_deck_grip"
        }
        s.card.addView(grip, 0)
        var y0 = 0f
        var dy = 0f
        grip.setOnTouchListener { v, e ->
            if (animating) return@setOnTouchListener true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    y0 = e.rawY; dy = 0f
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    dy = (e.rawY - y0).coerceAtLeast(0f)
                    s.card.translationY = dy
                    val h = s.card.height.coerceAtLeast(1)
                    s.card.alpha = (1f - dy / (h * 0.9f)).coerceIn(0.15f, 1f)
                    s.card.rotation = (dy / h * 3f).coerceAtMost(3f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (dy > dp(90)) next()
                    else s.card.animate().translationY(0f).alpha(1f).rotation(0f).setDuration(160).start()
                }
            }
            true
        }
    }

    // ---- Done / Not now ----
    private fun markDone(s: Section) {
        // A035: a section can hold more than one Save (AI setup + its instructions); run each dirty one.
        // A038: Save stays enabled when it is grey (so a tap can say "No changes to save").
        // Dirty is the tag SectionSave puts on the button, not isEnabled.
        for (save in findSaves(s.card)) {
            val dirty = save.getTag(R.id.section_save_dirty) as? Boolean ?: false
            if (!dirty) continue
            save.performClick()
            val still = save.getTag(R.id.section_save_dirty) as? Boolean ?: false
            if (still) {   // the section's own Save refused (e.g. a value is missing, or the prompt did not stick)
                Toast.makeText(act, "Fix this section first, then tap ✔ Done", Toast.LENGTH_LONG).show()
                return
            }
        }
        mark(s, DONE)
    }

    private fun mark(s: Section, state: String) {
        prefs.setSectionAttended(s.key, state)
        paintBadge(s)
        advance(s, mark = true)
    }

    private fun advance(s: Section, mark: Boolean) {
        when (mode) {
            CARDS -> next()
            STEPS -> {
                val i = pool.indexOf(s)
                val nxt = pool.getOrNull(i + 1) ?: if (mark) null else pool.firstOrNull()
                stepKey = nxt?.key ?: ""
                update(query)
                nxt?.let { n -> scroll().post { scroll().smoothScrollTo(0, n.card.top) } }
            }
            else -> update(query)
        }
    }

    private fun findSaves(v: View, out: MutableList<Button> = mutableListOf()): List<Button> {
        if (v is Button && InfoMode.keyOf(v) == "section_save") out.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) findSaves(v.getChildAt(i), out)
        return out
    }

    private fun scroll(): ScrollView = act.window.decorView.findViewWithTag<ScrollView>("sinno_scroll") ?: ScrollView(act)

    // ---- what is visible ----
    fun update(q: String) {
        query = q
        val c = content ?: return
        val searching = q.isNotBlank()
        val only = prefs.settingsOnlyUnattended
        val match = HashMap<Section, Boolean>()
        sections.forEach { s ->
            match[s] = !searching || SettingsQuery.matches(q, SettingsQuery.haystack(s.card, extra(s.card.tag)))
        }
        pool = sections.filter { s -> match[s] == true && (searching || !only || prefs.sectionAttended(s.key) != DONE) }

        // Other rows (update banner, links at the end) follow the search as before
        val special = setOf("sinno_search_empty", "sinno_all_done", "sinno_deck_nav", "sinno_deck_peek")
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i)
            if (sections.any { it.card === v }) continue
            if ((v.tag as? String) in special) continue
            val ok = !searching || SettingsQuery.matches(q, SettingsQuery.haystack(v, extra(v.tag)))
            v.visibility = if (ok) View.VISIBLE else View.GONE
        }

        val deck = mode == CARDS && !searching
        var current: Section? = null
        if (deck) {
            current = pool.firstOrNull { it.key == deckKey } ?: pool.firstOrNull()
            deckKey = current?.key
        }
        var openStep: Section? = null
        if (mode == STEPS && !searching) {
            openStep = if (stepKey == "") null else pool.firstOrNull { it.key == stepKey } ?: pool.firstOrNull()
            if (stepKey != "") stepKey = openStep?.key
        }
        sections.forEach { s ->
            val inPool = s in pool
            s.card.visibility = when {
                !inPool -> View.GONE
                deck -> if (s === current) View.VISIBLE else View.GONE
                else -> View.VISIBLE
            }
            if (s.card.visibility == View.VISIBLE && !animating) { s.card.translationY = 0f; s.card.alpha = 1f; s.card.rotation = 0f }
            if (mode == STEPS) {
                val open = searching || s === openStep
                s.body?.visibility = if (open) View.VISIBLE else View.GONE
                val n = pool.indexOf(s) + 1
                s.title?.text = (if (n > 0) "$n. " else "") + s.titleText + if (open) "  ▾" else "  ▸"
            }
        }
        nav?.visibility = if (deck && pool.isNotEmpty()) View.VISIBLE else View.GONE
        posLabel?.text = position(current?.let { pool.indexOf(it) } ?: -1, pool.size)
        placePeek(if (deck && pool.size > 1) current else null)
        empty?.visibility = if (searching && pool.isEmpty() && sections.isNotEmpty()) View.VISIBLE else View.GONE
        allDone?.visibility = if (!searching && only && pool.isEmpty() && sections.isNotEmpty()) View.VISIBLE else View.GONE
        val doneN = sections.count { prefs.sectionAttended(it.key) == DONE }
        counter?.text = if (sections.isEmpty()) "" else "$doneN of ${sections.size} done"
        (progFill?.layoutParams as? LinearLayout.LayoutParams)?.let { it.weight = doneN.toFloat(); progFill?.layoutParams = it }
        (progRest?.layoutParams as? LinearLayout.LayoutParams)?.let { it.weight = (sections.size - doneN).toFloat().coerceAtLeast(0f); progRest?.layoutParams = it }
    }

    private fun placePeek(after: Section?) {
        val p = peek ?: return
        val c = content ?: return
        (p.parent as? ViewGroup)?.removeView(p)
        if (after == null) return
        c.addView(p, c.indexOfChild(after.card) + 1)
    }

    // Search or "Open" buttons asked for a section: bring it to the front / open it
    fun reveal(tag: String) {
        val s = sections.firstOrNull { it.key == tag } ?: sections.firstOrNull { it.card.tag == tag } ?: return
        when (mode) {
            CARDS -> deckKey = s.key
            STEPS -> stepKey = s.key
        }
        update(query)
    }

    // ---- Cards: next / previous with the deck animation ----
    fun next() = move(+1)
    fun prev() = move(-1)

    private fun move(dir: Int) {
        if (mode != CARDS || animating || query.isNotBlank()) return
        val cur = pool.firstOrNull { it.key == deckKey } ?: return
        if (pool.size < 2) {
            cur.card.animate().translationY(0f).alpha(1f).rotation(0f).setDuration(160).start()
            Toast.makeText(act, "This is the only card", Toast.LENGTH_SHORT).show()
            return
        }
        val i = pool.indexOf(cur)
        val target = pool[(i + dir + pool.size) % pool.size]
        animating = true
        val out = cur.card
        val h = out.height.toFloat().coerceAtLeast(dp(200).toFloat())
        val anim = out.animate().setDuration(220).setInterpolator(DecelerateInterpolator())
        if (dir > 0) anim.translationY(h * 0.7f).alpha(0f).rotation(4f)        // the front card falls away
        else anim.translationY(-dp(28).toFloat()).scaleX(0.92f).scaleY(0.92f).alpha(0f)   // goes back into the deck
        anim.withEndAction {
            out.translationY = 0f; out.alpha = 1f; out.rotation = 0f; out.scaleX = 1f; out.scaleY = 1f
            deckKey = target.key
            animating = false
            update(query)
            scroll().scrollTo(0, 0)
            val v = target.card
            if (dir > 0) {   // the next card comes from behind: smaller and a little higher, then settles in front
                v.alpha = 0f; v.scaleX = 0.92f; v.scaleY = 0.92f; v.translationY = -dp(28).toFloat()
            } else {
                v.alpha = 0f; v.translationY = dp(60).toFloat()
            }
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(280)
                .setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }
}
