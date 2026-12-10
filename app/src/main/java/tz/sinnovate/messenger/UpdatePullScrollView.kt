/*
 * File: UpdatePullScrollView.kt
 * Purpose: A069 – lets you check for a new SINNOGRAM version by pulling the panel down from the top.
 * What it does: A ScrollView that watches for a deliberate downward swipe (at least 72 dp, more down than
 *               sideways) that starts while the list is already at the top. When you let go it cancels the
 *               touch (so no button underneath gets tapped) and runs the update check.
 * Created: 2026-12-10 (A069)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ScrollView
import kotlin.math.abs

/** Checks for updates after a deliberate downward swipe starting at the top. */
internal class UpdatePullScrollView(
    context: Context,
    private val installedLabel: String,
    private val canCheck: () -> Boolean,
    private val check: (() -> Unit) -> Unit
) : ScrollView(context) {
    private val density = resources.displayMetrics.density
    private val pullDistance = 72f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var pullOffset = 0f
    private var ready = false
    private var checking = false
    private val indicator = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF075E54.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 14f * resources.displayMetrics.scaledDensity
    }
    private var tracking = false
    private var startX = 0f
    private var startY = 0f

    override fun dispatchDraw(canvas: Canvas) {
        val offset = if (checking) 42f * density else pullOffset
        if (offset <= 0f) {
            super.dispatchDraw(canvas)
            return
        }
        val saved = canvas.save()
        canvas.translate(0f, offset)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(saved)

        val top = scrollY.toFloat()
        val clipped = canvas.save()
        canvas.clipRect(0f, top, width.toFloat(), top + offset)
        val baseline = top + offset / 2f - (indicator.ascent() + indicator.descent()) / 2f
        val label = when {
            checking -> "Checking for updates…"
            ready -> "Release to check for updates"
            else -> installedLabel
        }
        if (ready && !checking) {
            val spacing = 9f * density
            drawLabel(canvas, installedLabel, baseline - spacing)
            drawLabel(canvas, label, baseline + spacing)
        } else {
            drawLabel(canvas, label, baseline)
        }
        canvas.restoreToCount(clipped)
    }

    private fun drawLabel(canvas: Canvas, label: String, baseline: Float) {
        val scale = ((width - 16f * density) / indicator.measureText(label)).coerceIn(0f, 1f)
        val saved = canvas.save()
        canvas.scale(scale, 1f, width / 2f, baseline)
        canvas.drawText(label, width / 2f, baseline, indicator)
        canvas.restoreToCount(saved)
    }

    private fun showPull(distance: Float) {
        pullOffset = (distance * 0.65f).coerceIn(0f, 64f * density)
        ready = distance >= pullDistance
        invalidate()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = !canScrollVertically(-1) && canCheck()
                showPull(0f)
                startX = event.x
                startY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (canScrollVertically(-1) || !canCheck()) tracking = false
                val down = event.y - startY
                showPull(if (tracking && down > touchSlop && down > abs(event.x - startX)) down else 0f)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                showPull(0f)
            }
            MotionEvent.ACTION_UP -> {
                val down = event.y - startY
                val shouldCheck = tracking && down >= pullDistance &&
                    down > abs(event.x - startX) && !canScrollVertically(-1) && canCheck()
                tracking = false
                showPull(0f)
                if (shouldCheck) {
                    // Cancel the original gesture so releasing over a button cannot also tap it.
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    post {
                        if (isAttachedToWindow && canCheck()) {
                            checking = true
                            invalidate()
                            check {
                                checking = false
                                invalidate()
                            }
                        }
                    }
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}
