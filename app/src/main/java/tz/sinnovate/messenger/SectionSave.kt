/*
 * File: SectionSave.kt
 * Purpose: A Save button that stays grey until that section's values change.
 * What it does: Tracks a section's fields against the last saved values. The button is
 *               disabled and grey until something differs (dirty). Reverting the edit
 *               greys it again. After a successful save it goes back to grey. Instant
 *               toggles do not use this — they write the preference immediately.
 * Created: 2026-12-06 (A020)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
    private var btn: Button? = null

    fun track(key: String, value: String): SectionSave {
        saved[key] = value
        current[key] = value
        return this
    }

    fun set(key: String, value: String) {
        current[key] = value
        paint()
    }

    fun get(key: String): String = current[key] ?: ""

    fun isDirty(): Boolean {
        if (current.size != saved.size) return true
        return saved.any { it.value != (current[it.key] ?: "") }
    }

    fun watch(key: String, input: EditText): SectionSave {
        track(key, input.text.toString())
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { set(key, s?.toString() ?: "") }
        })
        return this
    }

    // Returns the grey-until-edited Save button. onSave must return true when the write
    // succeeded (the button then greys). Return false to leave it enabled (validation error,
    // or a confirm dialog that will call markSaved() itself).
    fun button(onSave: () -> Boolean): Button {
        val b = Button(ctx).apply {
            text = "Save"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(ctx))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, UiKit.dp(ctx, 10), 0, 0) }
            setOnClickListener {
                if (!isDirty()) return@setOnClickListener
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
        paint()
        if (toast) Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show()
    }

    private fun paint() {
        val b = btn ?: return
        val dirty = isDirty()
        b.isEnabled = dirty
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
