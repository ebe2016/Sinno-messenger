/*
 * File: TextScale.kt
 * Purpose: One text size for every SINNOGRAM screen (A023).
 * What it does: Keeps a single numeric size in sp (10–24, default 16). Every helper
 *               multiplies its base size by scale = size / 16. Session size is used for a
 *               live preview and when Save size is off. Open screens re-render through
 *               listeners; the floating panel rebuilds the same way.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.widget.TextView
import java.util.WeakHashMap

object TextScale {
    const val DEFAULT = 16f
    const val MIN = 10f
    const val MAX = 24f
    const val PRESET_SMALL = 12f
    const val PRESET_MEDIUM = 16f
    const val PRESET_LARGE = 20f
    const val PRESET_XL = 24f

    data class Preset(val label: String, val size: Float)
    val PRESETS = listOf(
        Preset("Small", PRESET_SMALL),
        Preset("Medium", PRESET_MEDIUM),
        Preset("Large", PRESET_LARGE),
        Preset("Extra large", PRESET_XL)
    )

    @Volatile var session: Float? = null
    @Volatile private var committed: Float? = null

    fun clamp(v: Float): Float = v.coerceIn(MIN, MAX)

    fun stored(ctx: Context): Float {
        val prefs = Prefs(ctx)
        val v = if (prefs.hasTextSize()) prefs.textSize
            else if (prefs.hasPanelTextSize()) prefs.panelTextSize
            else DEFAULT
        return clamp(v)
    }

    fun size(ctx: Context): Float = clamp(session ?: stored(ctx))

    fun scale(ctx: Context): Float = size(ctx) / DEFAULT

    fun sp(ctx: Context, base: Float = DEFAULT): Float = base * scale(ctx)

    // Paddings and hit targets grow more slowly than the type, so Extra large does not clip
    fun pad(ctx: Context): Float = 1f + (scale(ctx) - 1f) * 0.45f

    fun space(ctx: Context, dp: Int): Int {
        val px = dp * ctx.resources.displayMetrics.density * pad(ctx)
        return px.toInt().coerceAtLeast(1)
    }

    fun apply(tv: TextView, baseSp: Float = DEFAULT) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(tv.context, baseSp))
    }

    fun preview(ctx: Context, value: Float) {
        session = clamp(value)
        notifyChanged()
    }

    fun commit(ctx: Context, value: Float, persist: Boolean) {
        val v = clamp(value)
        session = v
        committed = v
        val prefs = Prefs(ctx)
        prefs.saveTextSize = persist
        prefs.savePanelSize = persist
        if (persist) {
            prefs.textSize = v
            prefs.panelTextSize = v
        }
        notifyChanged()
    }

    fun revertToStored(ctx: Context) {
        session = committed
        notifyChanged()
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = WeakHashMap<Any, () -> Unit>()

    @Synchronized fun addListener(owner: Any, fn: () -> Unit) {
        listeners[owner] = fn
    }

    @Synchronized fun removeListener(owner: Any) {
        listeners.remove(owner)
    }

    fun bind(act: Activity, rebuild: () -> Unit) {
        addListener(act) {
            if (act.isFinishing) return@addListener
            act.runOnUiThread { if (!act.isFinishing) try { rebuild() } catch (_: Exception) { } }
        }
    }

    fun notifyChanged() {
        val fns = synchronized(this) { listeners.values.toList() }
        val run = {
            fns.forEach { try { it() } catch (_: Exception) { } }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run)
    }
}
