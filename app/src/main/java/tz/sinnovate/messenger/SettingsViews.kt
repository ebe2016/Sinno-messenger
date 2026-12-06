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
        val SORTS = listOf("default" to "Default order", "unattended" to "Unattended first")
        const val DONE = "done"
        const val NOT_NOW = "notnow"

        // Kept across rebuilds (coming back from another screen keeps your place)
        @Volatile var deckKey: String? = null
        @Volatile var stepKey: String? = null

        // Pure (mirrored in tools/test_settings_views.py)
        fun order(keys: List<String>, state: (String) -> String, sort: String): List<String> =
            if (sort == "unattended") keys.filter { state(it) != DONE } + keys.filter { state(it) == DONE } else keys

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
    private var query = ""
    private var pool: List<Section> = emptyList()
    private var animating = false

    private fun dp(v: Int) = UiKit.dp(act, v)

    // ---- the View / Sort bar (shown above the scrolling settings, next to search) ----
    fun bar(): View {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(4))
            tag = "sinno_view_bar"
        }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val viewDd = UiKit.dropdown(act, VIEWS, mode) { id ->
            prefs.settingsView = id
            rebuild()
        }
        InfoMode.mark(viewDd, "settings_view")
        val sortDd = UiKit.dropdown(act, SORTS, prefs.settingsSort) { id ->
            prefs.settingsSort = id
            rebuild()
        }
        InfoMode.mark(sortDd, "settings_sort")
        row.addView(viewDd, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(4), 0) })
        row.addView(sortDd, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, 0, 0) })
        box.addView(row)
        val line = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val only = CheckBox(act).apply {
            text = "Show only unattended"
            isChecked = prefs.settingsOnlyUnattended
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(act) * 0.9f)
            setOnCheckedChangeListener { _, on ->
                prefs.settingsOnlyUnattended = on
                update(query)
            }
        }
        InfoMode.mark(only, "settings_only_unattended")
        line.addView(only, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val cnt = UiKit.label(act, "", 0.85f, false, UiKit.MUTED)
        counter = cnt
        line.addView(cnt)
        box.addView(line)
        return box
    }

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

        // Sort (stable): unattended first when chosen
        val ordered = order(sections.map { it.key }, { prefs.sectionAttended(it) }, prefs.settingsSort)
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
