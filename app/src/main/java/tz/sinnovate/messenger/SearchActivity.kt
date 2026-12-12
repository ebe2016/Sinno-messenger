/*
 * File: SearchActivity.kt
 * Purpose: 🔍 Search SINNOGRAM (A075), opened from the floating button's long-press menu or the box that appears
 *          when you pull down the app.
 * What it does: A search box with the keyboard ready. While you type (a short pause after each key), results appear
 *               live under category headers: Places (Settings sections, tabs, screens), Chats and contacts, Messages
 *               and Courses, best match first, with the path to each ("Settings › Floating icon over WhatsApp").
 *               Tap a result to go there (SearchNav.go); a "‹ Back to results" chip then brings you back to the same
 *               search. With an empty box it shows your last 10 searches (tap to search again, Clear to forget them).
 *               The search runs in the background, so typing never waits for it.
 * Created: 2026-12-12 (A075)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

class SearchActivity : Activity() {

    companion object {
        private const val EX_QUERY = "q"
        @Volatile var lastQuery = ""

        fun open(ctx: Context, query: String = "") {
            val i = Intent(ctx, SearchActivity::class.java).putExtra(EX_QUERY, query)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (_: Exception) { }
        }
    }

    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var box: EditText
    private lateinit var list: LinearLayout
    private var seq = 0
    private val runSearch = Runnable { search() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        SearchNav.hideChip()
        build(intent?.getStringExtra(EX_QUERY) ?: lastQuery)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        SearchNav.hideChip()
        val q = intent?.getStringExtra(EX_QUERY) ?: ""
        if (::box.isInitialized) { box.setText(q); box.setSelection(q.length) }
    }

    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }

    private fun dp(v: Int) = UiKit.dp(this, v)
    private fun ts() = UiKit.textSize(this)

    // [P001] Header with the box, then the results
    private fun build(start: String) {
        val c = UiKit.screen(this, "Search SINNOGRAM", onGear = null, onBack = { finish() }, showGear = false)
        box = EditText(this).apply {
            hint = "🔍  Search settings, chats, messages, courses…"
            setText(start)
            setSelection(start.length)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ts() + 1f)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(22).toFloat(); setStroke(dp(2), 0xFF128C7E.toInt())
            }
            contentDescription = "Search box"
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { main.removeCallbacks(runSearch); main.postDelayed(runSearch, 220) }
            })
            setOnEditorActionListener { _, _, _ -> main.removeCallbacks(runSearch); search(); hideKeyboard(); true }
        }
        InfoMode.mark(box, "search_box")
        c.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(8) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        InfoMode.mark(list, "search_results")
        c.addView(list)
        box.requestFocus()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        search()
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(box.windowToken, 0)
    }

    // [P002] Search in the background; only the newest answer is shown
    private fun search() {
        val q = box.text.toString()
        lastQuery = q
        val my = ++seq
        if (SearchIndex.norm(q).length < 2 && SearchIndex.digits(q).length < 3) { showRecent(); return }
        io.execute {
            val groups = try { SearchIndex.search(applicationContext, prefs, q) } catch (_: Exception) { emptyList() }
            main.post { if (my == seq && !isFinishing) showResults(q, groups) }
        }
    }

    private fun header(s: String) = TextView(this).apply {
        text = s
        setTextColor(UiKit.GREEN_DARK)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, ts() - 1f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(4), dp(14), dp(4), dp(4))
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun showRecent() {
        list.removeAllViews()
        val recent = prefs.searchRecent
        if (recent.isEmpty()) {
            list.addView(UiKit.label(this, "Type at least 2 letters (or 3 digits of a phone number). Results appear as you type.",
                0.9f, false, UiKit.MUTED))
            return
        }
        list.addView(header("Recent searches"))
        recent.forEach { r ->
            list.addView(resultRow("🕘", r, "", "search_recent") { box.setText(r); box.setSelection(r.length) })
        }
        list.addView(UiKit.button(this, "Clear recent searches", primary = false) { prefs.searchRecent = emptyList(); showRecent() })
    }

    private fun showResults(q: String, groups: List<Pair<String, List<SearchIndex.Hit>>>) {
        list.removeAllViews()
        if (groups.isEmpty()) {
            list.addView(UiKit.label(this, "Nothing found for “$q”. Try another word, e.g. “sleep”, “invite”, a name or a course.",
                0.9f, false, UiKit.MUTED))
            return
        }
        groups.forEach { (g, hits) ->
            list.addView(header("$g (${hits.size})"))
            hits.forEach { h ->
                list.addView(resultRow(h.icon, h.title, h.path, "search_results") {
                    prefs.searchRecent = SearchRecent.add(prefs.searchRecent, q)
                    SearchNav.go(this, h)
                    SearchNav.showChip(this, q)
                    finish()
                })
            }
        }
    }

    private fun resultRow(icon: String, title: String, path: String, help: String, onTap: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0x22128C7E)
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(0, dp(3), 0, dp(3)) }
            addView(TextView(context).apply {
                text = icon; setTextSize(TypedValue.COMPLEX_UNIT_SP, ts() + 2f); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT))
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(context).apply {
                text = title; setTextColor(UiKit.INK); setTextSize(TypedValue.COMPLEX_UNIT_SP, ts())
                typeface = Typeface.DEFAULT_BOLD; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
            if (path.isNotBlank()) col.addView(TextView(context).apply {
                text = path; setTextColor(UiKit.MUTED); setTextSize(TypedValue.COMPLEX_UNIT_SP, ts() - 2f)
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            isClickable = true; isFocusable = true
            contentDescription = "$title. $path"
            InfoMode.mark(this, help)
            setOnClickListener { if (!InfoMode.on) onTap() }
        }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (InfoMode.consumeBack()) return
        @Suppress("DEPRECATION") super.onBackPressed()
    }
}

// Last 10 searches, newest first, no repeats (pure; mirrored by tools/test_search_a075.py)
object SearchRecent {
    const val MAX = 10
    fun add(list: List<String>, q: String): List<String> {
        val t = q.trim()
        if (t.isEmpty()) return list
        return (listOf(t) + list.filterNot { it.equals(t, ignoreCase = true) }).take(MAX)
    }
}
