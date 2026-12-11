/*
 * File: FloatButtonsOverlay.kt
 * Purpose: Draws the extra floating buttons (A073) as small overlay windows, and the small long-press menus
 *          of those buttons and of the main floating button (MFB).
 * What it does: FloatingBubble calls sync() on every tick with the area tags of what is on screen (one-to-one chat,
 *               group chat, chat list, home screen, other app …) and where the MFB is. Each button that is switched
 *               on and set to show in one of those areas gets its own little round window, placed by
 *               FloatButtons.place (left / right / top / bottom edge, floating on its own, or attached to the MFB);
 *               the others are removed. A tap runs the button (onRun); a long press (half a second, no movement)
 *               opens its menu (onLongPress). Only "floating on its own" buttons can be dragged; where you drop one
 *               is saved. Buttons attached to the MFB follow it while it is dragged. menu() shows a small list
 *               window near a point that closes when you pick a row, touch outside it, or after 10 seconds.
 *               Nothing here sends anything by itself.
 * Created: 2026-12-11 (A073)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class FloatButtonsOverlay(
    private val ctx: Context,
    private val wm: WindowManager,
    private val prefs: Prefs,
    private val onRun: (FloatButtons.Btn) -> Unit,
    private val onLongPress: (FloatButtons.Btn, Int, Int) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private class Shown(val view: View, val lp: WindowManager.LayoutParams, val look: String)
    private val shown = LinkedHashMap<String, Shown>()
    private var raw: String? = null
    private var list: List<FloatButtons.Btn> = emptyList()
    private var lastTags: Set<String> = emptySet()
    private var mfbX = 0
    private var mfbY = 0
    private var mfbSize = 0
    private var dragging: String? = null
    private var menuView: View? = null
    private val menuTimeout = Runnable { closeMenu() }

    var tags: Set<String> = emptySet()
        private set

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun buttons(): List<FloatButtons.Btn> {
        val now = prefs.fbButtons
        if (now != raw) { raw = now; list = FloatButtons.parse(now) }
        return list
    }

    fun save(newList: List<FloatButtons.Btn>) {
        prefs.fbButtons = FloatButtons.toJson(newList)
    }

    // [P001] Show the buttons that belong on this screen; remove the rest
    fun sync(screenTags: Set<String>, show: Boolean, mfbX: Int, mfbY: Int, mfbSize: Int) {
        tags = screenTags
        this.mfbX = mfbX; this.mfbY = mfbY; this.mfbSize = mfbSize
        val all = buttons()
        val want = if (show) all.filter { FloatButtons.visible(it, screenTags) } else emptyList()
        val wantIds = want.map { it.id }.toSet()
        shown.keys.filter { it !in wantIds && it != dragging }.forEach { remove(it) }
        if (want.isEmpty()) { lastTags = screenTags; return }
        lastTags = screenTags
        layout(want)
    }

    // [P002] Place every wanted button; slots count per position so buttons in the same place line up
    private fun layout(want: List<FloatButtons.Btn>) {
        val dm = ctx.resources.displayMetrics
        val g = FloatButtons.Geo(dm.widthPixels, dm.heightPixels, dp(52), dp(6), dp(96), dp(140), mfbX, mfbY, mfbSize)
        val slots = HashMap<String, Int>()
        for (b in want) {
            val k = FloatButtons.slotKey(b)
            val slot = slots[k] ?: 0
            slots[k] = slot + 1
            if (b.id == dragging) continue
            val (x, y) = FloatButtons.place(b.pos, b.side, slot, b.x, b.y, g)
            val look = lookOf(b)
            val cur = shown[b.id]
            if (cur != null && cur.look != look) remove(b.id)
            val s = shown[b.id] ?: add(b, x, y) ?: continue
            if (s.lp.x != x || s.lp.y != y) {
                s.lp.x = x; s.lp.y = y
                try { wm.updateViewLayout(s.view, s.lp) } catch (_: Exception) { }
            }
        }
    }

    // The MFB was dragged: attached buttons follow at once
    fun mfbMoved(x: Int, y: Int) {
        if (shown.isEmpty()) return
        mfbX = x; mfbY = y
        val want = buttons().filter { it.id in shown.keys }
        layout(want)
    }

    // Everything that changes how the button looks or what a tap does (a drag-saved spot does not)
    private fun lookOf(b: FloatButtons.Btn): String = b.copy(x = -1, y = -1).toString()

    fun hideAll() {
        shown.keys.toList().forEach { remove(it) }
        closeMenu()
    }

    private fun remove(id: String) {
        val s = shown.remove(id) ?: return
        try { wm.removeView(s.view) } catch (_: Exception) { }
    }

    private fun params(x: Int, y: Int) = WindowManager.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START; this.x = x; this.y = y }

    // [P003] One round button: the icon in a white circle with a green ring, its label under it
    private fun add(b: FloatButtons.Btn, x: Int, y: Int): Shown? {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val circle = TextView(ctx).apply {
            text = b.icon.ifBlank { b.label.take(1) }
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(0xFF075E54.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(2), 0xFF128C7E.toInt())
            }
            elevation = dp(5).toFloat()
        }
        box.addView(circle, LinearLayout.LayoutParams(dp(40), dp(40)))
        if (b.label.isNotBlank()) {
            box.addView(TextView(ctx).apply {
                text = b.label
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(64)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(5), dp(1), dp(5), dp(1))
                background = GradientDrawable().apply { setColor(0xCC075E54.toInt()); cornerRadius = dp(8).toFloat() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(2) })
        }
        box.contentDescription = "${b.label.ifBlank { FloatButtons.actionLabel(b.action) }} – tap to run, long-press for options"
        val lp = params(x, y)
        touch(box, lp, b)
        return try {
            wm.addView(box, lp)
            Shown(box, lp, lookOf(b)).also { shown[b.id] = it }
        } catch (_: Exception) { null }
    }

    // [P004] Tap = run; long press (500 ms, still) = its menu; drag only when "floating on its own"
    private fun touch(v: View, lp: WindowManager.LayoutParams, b: FloatButtons.Btn) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        var moved = false; var longDone = false
        val slop = dp(8)
        val long = Runnable {
            if (!moved) {
                longDone = true
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongPress(b, lp.x, lp.y)
            }
        }
        v.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = ev.rawX; sy = ev.rawY; ox = lp.x; oy = lp.y
                    moved = false; longDone = false
                    main.postDelayed(long, 500L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - sx; val dy = ev.rawY - sy
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) {
                        moved = true
                        main.removeCallbacks(long)
                        if (b.pos == FloatButtons.P_FREE) dragging = b.id
                    }
                    if (moved && dragging == b.id) {
                        lp.x = ox + dx.toInt(); lp.y = (oy + dy.toInt()).coerceAtLeast(0)
                        try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(long)
                    val isUp = ev.actionMasked == MotionEvent.ACTION_UP
                    if (dragging == b.id) {
                        dragging = null
                        val cur = buttons().firstOrNull { it.id == b.id }
                        if (cur != null) save(FloatButtons.upsert(buttons(), cur.copy(x = lp.x, y = lp.y)))
                    } else if (isUp && !moved && !longDone) {
                        onRun(b)
                    }
                    true
                }
                else -> false
            }
        }
    }

    // [P005] A small list of choices near (x, y); closes on a pick, a touch outside, or after 10 s
    fun menu(title: String, x: Int, y: Int, rows: List<Pair<String, () -> Unit>>) {
        closeMenu()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0x33128C7E)
            }
            elevation = dp(10).toFloat()
        }
        box.addView(TextView(ctx).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF66727F.toInt())
            setPadding(dp(10), dp(4), dp(10), dp(6))
        })
        rows.forEach { (label, act) ->
            box.addView(TextView(ctx).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(0xFF1F2933.toInt())
                minHeight = dp(44)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(6), dp(16), dp(6))
                setOnClickListener { closeMenu(); act() }
            })
        }
        val dm = ctx.resources.displayMetrics
        val w = dp(260)
        val lp = WindowManager.LayoutParams(
            w, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = (x - w / 2).coerceIn(dp(8), maxOf(dp(8), dm.widthPixels - w - dp(8)))
            this.y = (y + dp(56)).coerceIn(dp(24), maxOf(dp(24), dm.heightPixels - dp(60) - rows.size * dp(48)))
        }
        box.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) { closeMenu(); true } else false
        }
        try {
            wm.addView(box, lp)
            menuView = box
            main.postDelayed(menuTimeout, 10_000L)
        } catch (_: Exception) { menuView = null }
    }

    fun closeMenu() {
        main.removeCallbacks(menuTimeout)
        menuView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        menuView = null
    }
}
