/*
 * File: SwipeRevealRow.kt
 * Purpose: Left-swipe on a Waiting or Officer row to reveal a red delete icon.
 * What it does: A horizontal drag past half the icon width snaps the row open and shows
 *               the icon; a shorter drag snaps shut. Only tapping the icon removes the row
 *               (same as Clear). A fling never deletes. Vertical scrolling still works.
 *               Disabled while Info mode is on. Only one row can be open at a time.
 * Created: 2026-12-06 (ver015)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

class SwipeRevealRow(ctx: Context) : FrameLayout(ctx) {

    companion object {
        private var openRow: SwipeRevealRow? = null
        fun closeOpen() { openRow?.close(true); openRow = null }
    }

    private val revealDp = 72
    private val revealPx = (revealDp * resources.displayMetrics.density).toInt()
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val front = FrameLayout(ctx)
    private val bin: TextView
    private var dragging = false
    private var tracking = false
    private var downX = 0f
    private var downY = 0f
    private var startTx = 0f
    private var opened = false
    var onOpenChat: (() -> Unit)? = null
    var canSwipe: () -> Boolean = { true }
    var onClosed: (() -> Unit)? = null

    init {
        val behind = FrameLayout(ctx).apply {
            setBackgroundColor(0xFFC0392B.toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        bin = TextView(ctx).apply {
            text = "Delete"
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TextScale.sp(context, 13f))
            gravity = Gravity.CENTER
            contentDescription = "Delete"
            layoutParams = LayoutParams(revealPx, LayoutParams.MATCH_PARENT, Gravity.END)
        }
        behind.addView(bin)
        addView(behind)
        front.setBackgroundColor(Color.WHITE)
        front.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        addView(front)
    }

    fun setFront(content: View) {
        front.removeAllViews()
        front.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun setOnDelete(click: () -> Unit) {
        bin.setOnClickListener {
            if (InfoMode.on) {
                InfoMode.showHelp(context, "clear", true)
                return@setOnClickListener
            }
            if (opened) click()
        }
        InfoMode.mark(bin, "clear")
    }

    fun close(animate: Boolean) {
        if (openRow === this) openRow = null
        opened = false
        snapTo(0f, animate)
    }

    private fun open() {
        if (openRow !== this) {
            openRow?.close(true)
            openRow = this
        }
        opened = true
        snapTo(-revealPx.toFloat(), true)
    }

    private fun snapTo(target: Float, animate: Boolean) {
        front.animate().cancel()
        if (!animate) {
            front.translationX = target
            return
        }
        front.animate().translationX(target).setDuration(160).start()
    }

    // Touches on the uncovered red strip go to the delete icon, not the sliding front
    private fun inReveal(ev: MotionEvent): Boolean {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val x = ev.rawX - loc[0]
        val revealed = -front.translationX
        return revealed > 0 && x >= width - revealed
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (inReveal(ev) && !InfoMode.on) {
            val ev2 = MotionEvent.obtain(ev)
            ev2.offsetLocation(-(width - revealPx).toFloat(), 0f)
            val handled = bin.dispatchTouchEvent(ev2)
            ev2.recycle()
            return handled || ev.actionMasked != MotionEvent.ACTION_UP
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (InfoMode.on || !canSwipe()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX; downY = ev.rawY; startTx = front.translationX
                dragging = false; tracking = true
                // If another row is open and this isn't it, close it (don't intercept yet)
                if (openRow != null && openRow !== this) openRow?.close(true)
                // When already open, a tap on the front closes the row (no delete)
                if (opened && !inReveal(ev)) return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (InfoMode.on || !canSwipe()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                        dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    } else return true
                }
                // Only left-swipe reveals (translationX is 0 .. -revealPx)
                val dx = ev.rawX - downX
                val tx = (startTx + dx).coerceIn(-revealPx.toFloat(), 0f)
                front.translationX = tx
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    val threshold = revealPx * 0.5f
                    if (-front.translationX >= threshold) open() else close(true)
                } else {
                    // Plain tap
                    if (opened) close(true)
                    else onOpenChat?.invoke()
                }
                dragging = false
                tracking = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    val threshold = revealPx * 0.5f
                    if (-front.translationX >= threshold) open() else close(true)
                }
                dragging = false
                tracking = false
                return true
            }
        }
        return true
    }
}
