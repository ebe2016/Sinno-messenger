/*
 * File: SectionSave.kt
 * Purpose: A Save button that stays grey until that section's values change.
 * What it does: Tracks a section's fields against the last saved values. After a successful
 *               save it shows "Saved" briefly, then goes back to a grey "Save" until the user
 *               edits a field in this section again. A038: the grey button still receives taps
 *               and says "No changes to save" (or a custom line) instead of ignoring them;
 *               unsaved text in watched fields is kept in memory (and in savedInstanceState)
 *               so a rebuild of the screen, a rotation or a process restart does not throw
 *               the edits away, and Save stays green. SettingsViews.markDone uses the dirty
 *               tag on the button, not isEnabled, so ✔ Done still runs a real Save.
 * Created: 2026-12-06 (A020; A026: tappable when dirty, Saved feedback; A038: drafts + always tappable)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import android.view.inputmethod.InputMethodManager

class SectionSave(private val ctx: Context) {
    private val saved = linkedMapOf<String, String>()
    private val current = linkedMapOf<String, String>()
    private val draftIds = linkedMapOf<String, String>()
    private var btn: Button? = null
    private var status: TextView? = null
    private val inputs = linkedMapOf<String, EditText>()
    private var flashSaved = false
    // A061: the "Saved ✓" confirmation stays on screen (button text + line under it) until the next edit

    companion object {
        const val ALREADY = "No changes to save"
        const val ALREADY_PROMPT = "This is already the saved text"
        private const val STATE_KEYS = "section_save_draft_keys"
        private const val STATE_VALS = "section_save_draft_vals"

        // Unsaved text of watched fields, kept across Settings rebuilds in this process.
        private val drafts = linkedMapOf<String, String>()

        // Pure (mirrored in tools/test_persona_save.py): keep a draft only while it differs
        fun draftAfterEdit(committed: String, typed: String): String? =
            if (typed == committed) null else typed

        fun writeState(out: Bundle) {
            out.putStringArrayList(STATE_KEYS, ArrayList(drafts.keys))
            out.putStringArrayList(STATE_VALS, ArrayList(drafts.values))
        }

        // Merge bundle drafts in (process death). A null bundle leaves in-memory drafts alone.
        fun readState(state: Bundle?) {
            if (state == null) return
            val keys = state.getStringArrayList(STATE_KEYS) ?: return
            val vals = state.getStringArrayList(STATE_VALS) ?: return
            keys.forEachIndexed { i, k ->
                val v = vals.getOrNull(i) ?: return@forEachIndexed
                drafts[k] = v
            }
        }

        // Test hook
        fun peekDraft(id: String): String? = drafts[id]
        internal fun updateDraft(id: String, transform: (String) -> String) {
            drafts[id]?.let { drafts[id] = transform(it) }
        }
        fun clearDraftsForTest() { drafts.clear() }
    }

    fun track(key: String, value: String): SectionSave {
        saved[key] = value
        current[key] = value
        return this
    }

    fun set(key: String, value: String) {
        current[key] = value
        rememberDraft(key, value)
        paint()
    }

    fun get(key: String): String = current[key] ?: ""

    fun isDirty(): Boolean {
        if (current.size != saved.size) return true
        return saved.any { it.value != (current[it.key] ?: "") }
    }

    // Watch an input. saved starts as the text already in the box (the value from Prefs).
    // If a draft exists for draftId, that text is put back and Save stays green.
    fun watch(key: String, input: EditText, draftId: String = key): SectionSave {
        draftIds[key] = draftId
        inputs[key] = input
        val committed = input.text.toString()
        track(key, committed)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { set(key, s?.toString() ?: "") }
        })
        val draft = drafts[draftId]
        if (draft != null && draft != committed) input.setText(draft)
        paint()
        return this
    }

    // Returns the Save button. Grey when nothing has changed, green when dirty.
    // A038: always tappable. onSave must return true when the write succeeded (the button
    // then greys and says Saved). Return false to leave it enabled (validation error,
    // a confirm dialog that will call markSaved() itself, or a custom toast already shown).
    fun button(alreadySaved: String = ALREADY, onSave: () -> Boolean): Button {
        val b = Button(ctx).apply {
            text = "Save"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(ctx))
            minHeight = UiKit.space(ctx, 44)
            isFocusable = true
            isClickable = true
            isEnabled = true
            // Stay above any leftover info-mode layer so Save always receives the tap
            elevation = UiKit.dp(ctx, 2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, UiKit.dp(ctx, 10), 0, 0) }
            setOnClickListener { saveNow(alreadySaved, onSave) }
        }
        InfoMode.mark(b, "section_save")
        btn = b
        b.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { placeStatus() }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        status = TextView(ctx).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(ctx) * 0.95f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, UiKit.dp(ctx, 6), 0, 0)
        }
        paint()
        return b
    }

    // Put the status line right under the Save button (all views: list, cards, steps, search, gear panels)
    private fun placeStatus() {
        val b = btn ?: return
        val st = status ?: return
        val parent = b.parent as? LinearLayout ?: return
        if (parent.orientation != LinearLayout.VERTICAL) return
        if (st.parent === parent) return
        (st.parent as? ViewGroup)?.removeView(st)
        parent.addView(st, parent.indexOfChild(b) + 1)
    }

    // [A061] One path for the Save button and for ✔ Done. The watched boxes are read again first, so the
    // decision uses what is really in the box (not only what the text watcher last reported).
    private fun saveNow(alreadySaved: String, onSave: () -> Boolean) {
        syncFromInputs()
        hideKeyboard()
        if (!isDirty()) {
            // Nothing to write. If the box holds exactly the stored text, say so as a confirmation.
            showStatus(alreadySaved, ok = true)
            Toast.makeText(ctx, alreadySaved, Toast.LENGTH_SHORT).show()
            paint()
            return
        }
        if (onSave()) markSaved()
    }

    private fun syncFromInputs() {
        for ((k, e) in inputs) {
            val v = e.text?.toString() ?: ""
            current[k] = v
            rememberDraft(k, v)
        }
    }

    private fun hideKeyboard() {
        try {
            val b = btn ?: return
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(b.windowToken, 0)
        } catch (_: Exception) { }
    }

    // The line under the Save button: "Saved ✓" after a save, kept until the text is edited again
    private fun showStatus(text: String, ok: Boolean) {
        val st = status ?: return
        st.text = text
        st.setTextColor(if (ok) UiKit.GREEN_DARK else UiKit.RED)
        st.visibility = View.VISIBLE
    }

    // [A062] A save that cannot be done says why, in red under the button (and as a toast), instead of silently
    // staying green. Call it from onSave right before returning false.
    fun fail(why: String) {
        showStatus(why, ok = false)
        Toast.makeText(ctx, why, Toast.LENGTH_LONG).show()
    }

    private fun hideStatus() {
        status?.visibility = View.GONE
    }

    fun markSaved(toast: Boolean = true) {
        saved.clear()
        saved.putAll(current)
        draftIds.values.forEach { drafts.remove(it) }
        flashSaved = true
        paint()
        showStatus("Saved ✓", ok = true)
        if (toast) Toast.makeText(ctx, "Saved ✓", Toast.LENGTH_SHORT).show()
    }

    private fun rememberDraft(key: String, value: String) {
        val id = draftIds[key] ?: return
        val keep = draftAfterEdit(saved[key] ?: "", value)
        if (keep == null) drafts.remove(id) else drafts[id] = keep
    }

    private fun paint() {
        val b = btn ?: return
        val dirty = isDirty()
        // A038: stay enabled so a tap on the grey button can say "No changes to save",
        // and so ✔ Done can tell dirty from a failed save via the tag, not isEnabled.
        b.isEnabled = true
        b.isClickable = true
        b.isFocusable = true
        b.setTag(R.id.section_save_dirty, dirty)
        if (dirty) { flashSaved = false; hideStatus() }
        b.text = if (flashSaved && !dirty) "Saved ✓" else "Save"
        val bg = if (dirty) UiKit.GREEN else 0xFFB0B7B8.toInt()
        val fg = if (dirty) Color.WHITE else 0xFF5E6A6B.toInt()
        b.setTextColor(fg)
        b.alpha = 1f
        // A061: no theme tint / state animator may recolour the button, so grey really looks grey
        b.backgroundTintList = null
        b.stateListAnimator = null
        b.background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = UiKit.dp(ctx, 10).toFloat()
        }
    }
}
