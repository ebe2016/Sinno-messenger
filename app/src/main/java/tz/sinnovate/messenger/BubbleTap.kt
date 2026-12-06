/*
 * File: BubbleTap.kt
 * Purpose: Decide whether a floating-icon touch is a short tap or a drag (A023).
 * What it does: A press that stays inside the touch slop, or a very short press
 *               (under 300 ms) with only a little jitter, is a tap. Longer or
 *               farther movement is a drag (move the icon, or drop on the close target).
 */
package tz.sinnovate.messenger

object BubbleTap {
    const val TAP_MAX_MS = 300L

    fun isTap(movedBeyondSlop: Boolean, durationMs: Long, distancePx: Float, slopPx: Int): Boolean {
        if (!movedBeyondSlop) return true
        if (durationMs <= TAP_MAX_MS && distancePx <= slopPx * 2.5f) return true
        return false
    }

    fun slopPx(systemSlop: Int, sixDp: Int): Int = maxOf(systemSlop, sixDp)
}
