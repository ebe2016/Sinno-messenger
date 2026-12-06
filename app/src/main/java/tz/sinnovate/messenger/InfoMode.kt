/*
 * File: InfoMode.kt
 * Purpose: Shared Info mode for the floating panel and Settings.
 * What it does: The 'i' button (in the text-size row, left of Save size) turns Info mode on.
 *               Taps then show a short HelpTexts explanation instead of running the action.
 *               Leave by tapping 'i' again, empty space, or Back.
 * Created: 2026-12-06 (ver015)
 */
package tz.sinnovate.messenger

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

object InfoMode {

    @Volatile var on = false
        private set

    private val changeListeners = mutableListOf<() -> Unit>()

    fun addOnChange(l: () -> Unit) { if (l !in changeListeners) changeListeners.add(l) }
    fun removeOnChange(l: () -> Unit) { changeListeners.remove(l) }
    private fun fire() { changeListeners.toList().forEach { runCatching { it.invoke() } } }

    fun mark(v: View, key: String) {
        v.setTag(R.id.help_key, key)
        if (on) outline(v, true)
    }

    fun keyOf(v: View): String? = v.getTag(R.id.help_key) as? String

    fun enter() { if (!on) { on = true; fire() } }
    fun exit() { if (on) { on = false; fire() } }
    fun toggle() { if (on) exit() else enter() }

    fun consumeBack(): Boolean {
        if (!on) return false
        exit()
        return true
    }

    fun showHelp(ctx: Context, key: String, overlay: Boolean) {
        val text = HelpTexts[key] ?: return
        val dlg = AlertDialog.Builder(ctx)
            .setMessage(text)
            .setPositiveButton("OK", null)
            .create()
        if (overlay) {
            dlg.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        }
        dlg.show()
    }

    // Info-mode 'i' button: 16–18dp grey circled i, highlights when active
    fun infoButton(ctx: Context, overlay: Boolean, onDark: Boolean = false, refresh: () -> Unit): TextView {
        val d = dp(ctx, 32)
        return TextView(ctx).apply {
            text = "i"
            gravity = android.view.Gravity.CENTER
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TextScale.sp(ctx, 13f))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            contentDescription = "Info"
            tag = "sinno_info_btn"
            if (onDark) setTag(R.id.info_on_dark, true)
            layoutParams = ViewGroup.MarginLayoutParams(d, d).apply {
                rightMargin = dp(ctx, 6)
            }
            setOnClickListener { toggle(); refresh() }
            paintInfoButton(this)
        }
    }

    fun paintInfoButton(v: TextView) {
        val onDark = v.getTag(R.id.info_on_dark) == true
        val stroke = when {
            onDark && on -> 0xFFFFFFFF.toInt()
            onDark -> 0x99FFFFFF.toInt()
            on -> 0xFF128C7E.toInt()
            else -> 0x9966727F.toInt()
        }
        val fill = when {
            onDark && on -> 0x33FFFFFF
            on -> 0x33128C7E
            else -> Color.TRANSPARENT
        }
        v.setTextColor(when {
            onDark -> 0xFFFFFFFF.toInt()
            on -> 0xFF075E54.toInt()
            else -> 0xFF66727F.toInt()
        })
        v.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(dp(v.context, 1), stroke)
        }
        v.alpha = if (on) 1f else 0.75f
    }

    fun outline(v: View, show: Boolean) {
        if (!show) {
            v.foreground = null
            return
        }
        if (keyOf(v) == null) return
        v.foreground = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(dp(v.context, 1), 0x55128C7E)
            cornerRadius = dp(v.context, 8).toFloat()
        }
    }

    fun outlineTree(root: View, show: Boolean) {
        if (keyOf(root) != null) outline(root, show)
        if (root is ViewGroup) for (i in 0 until root.childCount) outlineTree(root.getChildAt(i), show)
    }

    // Find a help-tagged view under a screen coordinate (deepest first)
    fun findAt(root: View, rawX: Float, rawY: Float): View? {
        if (root is ViewGroup) {
            for (i in root.childCount - 1 downTo 0) {
                findAt(root.getChildAt(i), rawX, rawY)?.let { return it }
            }
        }
        if (!root.isShown) return null
        if (keyOf(root) == null) return null
        val r = Rect()
        root.getGlobalVisibleRect(r)
        return if (r.contains(rawX.toInt(), rawY.toInt())) root else null
    }

    // Consume a tap when Info mode is on. Returns true if the event should not run the action.
    fun handleTap(root: View, ev: MotionEvent, ctx: Context, overlay: Boolean, infoBtn: View?): Boolean {
        if (!on) return false
        if (ev.action != MotionEvent.ACTION_UP) return true
        if (infoBtn != null && inView(infoBtn, ev)) return false
        val hit = findAt(root, ev.rawX, ev.rawY)
        val key = hit?.let { keyOf(it) }
        if (key != null) showHelp(ctx, key, overlay)
        else exit()
        return true
    }

    fun inView(v: View, ev: MotionEvent): Boolean {
        val r = Rect()
        v.getGlobalVisibleRect(r)
        return r.contains(ev.rawX.toInt(), ev.rawY.toInt())
    }

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
}

// Host that, while Info mode is on, shows help instead of running the control that was tapped.
class InfoHost(ctx: android.content.Context) : FrameLayout(ctx) {
    var contentRoot: View? = null
    var infoBtn: View? = null
    var overlay = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!InfoMode.on) return super.dispatchTouchEvent(ev)
        val btn = infoBtn
        if (btn != null && InfoMode.inView(btn, ev)) return super.dispatchTouchEvent(ev)
        if (ev.action == MotionEvent.ACTION_DOWN) return true
        if (ev.action == MotionEvent.ACTION_UP) {
            val root = contentRoot ?: this
            val hit = InfoMode.findAt(root, ev.rawX, ev.rawY)
            val key = hit?.let { InfoMode.keyOf(it) }
            if (key != null) InfoMode.showHelp(context, key, overlay)
            else InfoMode.exit()
        }
        return true
    }
}
