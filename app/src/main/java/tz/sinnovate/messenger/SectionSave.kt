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
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.Toast

class SectionSave(private val ctx: Context) {
    private val saved = linkedMapOf<String, String>()
    private val current = linkedMapOf<String, String>()
    private val draftIds = linkedMapOf<String, String>()
    private var btn: Button? = null
    private var flashSaved = false
    private val main = Handler(Looper.getMainLooper())
    private val clearFlash = Runnable {
        flashSaved = false
        paint()
    }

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
            setOnClickListener {
                if (!isDirty()) {
                    Toast.makeText(ctx, alreadySaved, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (onSave()) markSaved()
            }
        }
        InfoMode.mark(b, "section_save")
        btn = b
        paint()
        return b
    }

    fun markSaved(toast: Boolean = true) {
        saved.clear()
        saved.putAll(current)
        draftIds.values.forEach { drafts.remove(it) }
        flashSaved = true
        paint()
        if (toast) Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show()
        main.removeCallbacks(clearFlash)
        main.postDelayed(clearFlash, 1200)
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
        b.text = if (flashSaved && !dirty) "Saved" else "Save"
        val bg = if (dirty) UiKit.GREEN else 0xFFB0B7B8.toInt()
        val fg = if (dirty) Color.WHITE else 0xFF5E6A6B.toInt()
        b.setTextColor(fg)
        b.alpha = 1f
        b.background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = UiKit.dp(ctx, 10).toFloat()
        }
    }
}
