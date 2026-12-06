/*
 * File: SectionSave.kt
 * Purpose: A Save button that stays grey until that section's values change.
 * What it does: Tracks a section's fields against the last saved values. The button is
 *               disabled and grey until something differs (dirty), so a tap is not swallowed
 *               by a no-op. After a successful save it shows "Saved" briefly, then goes
 *               back to a grey "Save" until the user edits a field in this section again.
 * Created: 2026-12-06 (A020; A026: tappable when dirty, Saved feedback)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
    private var btn: Button? = null
    private var flashSaved = false
    private val main = Handler(Looper.getMainLooper())
    private val clearFlash = Runnable {
        flashSaved = false
        paint()
    }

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
            minHeight = UiKit.space(ctx, 44)
            isFocusable = true
            // Stay above any leftover info-mode layer so a dirty Save always receives the tap
            elevation = UiKit.dp(ctx, 2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, UiKit.dp(ctx, 10), 0, 0) }
            setOnClickListener {
                if (!isEnabled) return@setOnClickListener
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
        flashSaved = true
        paint()
        if (toast) Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show()
        main.removeCallbacks(clearFlash)
        main.postDelayed(clearFlash, 1200)
    }

    private fun paint() {
        val b = btn ?: return
        val dirty = isDirty()
        b.isEnabled = dirty
        b.isClickable = dirty
        b.isFocusable = dirty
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
