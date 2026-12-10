/*
 * File: UpdatePullScrollView.kt
 * Purpose: A069 – pull down from the top to check for updates. A072 – the pull now stretches an update panel
 *          (UpdatePullPanel) directly below the fixed header, like pull-to-refresh, and you choose Install or Cancel.
 * What it does: A ScrollView that starts a pull only when the page is already at the top and the finger moves
 *               clearly downward (more down than sideways). While pulling, the panel height follows the finger with
 *               resistance; the touch is taken from the buttons underneath (they get a cancel, so nothing is tapped).
 *               On release the panel stays open (pulled far enough) or collapses. An interrupted pull always collapses.
 *               Normal scrolling, sideways swipes (swipe rows) and the floating icon are untouched.
 * Created: 2026-12-10 (A069), A072 reworked
 */
package tz.sinnovate.messenger

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ScrollView

/** Pull-to-reveal the update panel when the page is at the top. */
internal class UpdatePullScrollView(
    context: Context,
    private val canPull: () -> Boolean,
    private val panel: () -> UpdatePullPanel?
) : ScrollView(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var startX = 0f
    private var startY = 0f
    private var topAtDown = false
    private var pulling = false
    private var pullInterrupted = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            startX = ev.rawX
            startY = ev.rawY
            topAtDown = !canScrollVertically(-1)
            pulling = false
            pullInterrupted = false
        } else if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            topAtDown = false                    // require a fresh single-finger gesture
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun tryStart(ev: MotionEvent): Boolean {
        if (pulling) return true
        if (ev.actionMasked != MotionEvent.ACTION_MOVE || ev.pointerCount > 1) return false
        val p = panel() ?: return false
        val ok = PullUpdate.shouldStart(canPull(), p.isHidden, topAtDown, !canScrollVertically(-1),
            ev.rawX - startX, ev.rawY - startY, slop)
        if (ok) {
            pulling = true
            startY += slop                       // the panel starts at 0 height, without a jump
            parent?.requestDisallowInterceptTouchEvent(true)
            p.beginDrag()
        }
        return ok
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (tryStart(ev)) return true            // the child under the finger gets ACTION_CANCEL: no tap
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (pullInterrupted) return true       // consume the rest of the intercepted gesture
        if (!pulling && !tryStart(ev)) return super.onTouchEvent(ev)
        val p = panel()
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> p?.dragTo(ev.rawY - startY)
            MotionEvent.ACTION_UP -> {
                pulling = false
                p?.release()                     // open or collapse; never installs
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                pulling = false
                pullInterrupted = true
                p?.collapse()
            }
        }
        return true
    }
}
