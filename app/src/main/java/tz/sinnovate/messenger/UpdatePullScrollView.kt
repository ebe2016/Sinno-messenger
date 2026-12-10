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
import android.view.MotionEvent
import android.widget.ScrollView
import kotlin.math.abs

/** Checks for updates after a deliberate downward swipe starting at the top. */
internal class UpdatePullScrollView(
    context: Context,
    private val canCheck: () -> Boolean,
    private val check: () -> Unit
) : ScrollView(context) {
    private val pullDistance = 72f * resources.displayMetrics.density
    private var tracking = false
    private var startX = 0f
    private var startY = 0f

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = !canScrollVertically(-1) && canCheck()
                startX = event.x
                startY = event.y
            }
            MotionEvent.ACTION_MOVE -> if (canScrollVertically(-1)) tracking = false
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tracking = false
            MotionEvent.ACTION_UP -> {
                val down = event.y - startY
                val shouldCheck = tracking && down >= pullDistance &&
                    down > abs(event.x - startX) && !canScrollVertically(-1) && canCheck()
                tracking = false
                if (shouldCheck) {
                    // Cancel the original gesture so releasing over a button cannot also tap it.
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    post { if (isAttachedToWindow && canCheck()) check() }
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}
