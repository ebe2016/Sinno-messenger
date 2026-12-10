/*
 * File: PullUpdate.kt
 * Purpose: Rules for the pull-down update panel (A072): how far the panel follows your finger, when a pull starts,
 *          what releasing does, and what the panel shows.
 * What it does: Pure functions only (mirrored in tools/test_pull_update_a072.py). Releasing a pull can only OPEN the
 *               panel (pulled far enough) or COLLAPSE it; there is no release outcome that installs anything.
 *               Install runs only from the panel's Install button.
 * Created: 2026-12-10 (A072)
 */
package tz.sinnovate.messenger

import kotlin.math.abs

object PullUpdate {

    const val THRESHOLD_DP = 96f        // panel height needed for it to stay open on release
    const val MAX_DP = 160f             // the panel never stretches further than this while dragging
    const val RESISTANCE = 0.5f         // the panel moves half as far as the finger
    const val PAST_THRESHOLD = 0.4f     // and even less once past the threshold
    const val UP_TO_DATE_MS = 2500L     // "You're up to date." collapses after this
    const val ANIM_MS = 220L

    // The only two things a release can do
    enum class Release { OPEN, COLLAPSE }

    // What the panel shows
    enum class Show { PROMPT, CHECKING, UP_TO_DATE, PROGRESS, INSTALLED, ERROR, NEED_PERMISSION }

    // Panel height for a finger drag of dragPx (resistance, then extra damping past the threshold, then a cap)
    fun damp(dragPx: Float, thresholdPx: Float, maxPx: Float): Float {
        if (dragPx <= 0f) return 0f
        val raw = dragPx * RESISTANCE
        val h = if (raw <= thresholdPx) raw else thresholdPx + (raw - thresholdPx) * PAST_THRESHOLD
        return minOf(h, maxPx)
    }

    // Released: stay open only when pulled far enough
    fun onRelease(heightPx: Float, thresholdPx: Float): Release =
        if (heightPx >= thresholdPx) Release.OPEN else Release.COLLAPSE

    // How visible the prompt is while dragging (0..1)
    fun reveal(heightPx: Float, thresholdPx: Float): Float =
        if (thresholdPx <= 0f) 1f else (heightPx / thresholdPx).coerceIn(0f, 1f)

    // A pull starts only from the top of the page, clearly downward (more down than sideways), when allowed
    fun shouldStart(enabled: Boolean, panelHidden: Boolean, topAtDown: Boolean, topNow: Boolean,
                    dx: Float, dy: Float, slopPx: Float): Boolean =
        enabled && panelHidden && topAtDown && topNow && dy > slopPx && dy > abs(dx) * 1.5f

    // Newer release available?
    fun isNewer(latestCode: Int, installedCode: Int): Boolean = latestCode > installedCode

    // What to show: our own check first, then the shared install progress (UpdateProgress phase name)
    fun show(checking: Boolean, upToDate: Boolean, checkError: String?, installStarted: Boolean, phase: String): Show = when {
        checking -> Show.CHECKING
        checkError != null -> Show.ERROR
        upToDate -> Show.UP_TO_DATE
        !installStarted -> Show.PROMPT
        phase == "FAILED" || phase == "CANCELLED" -> Show.ERROR
        phase == "NEED_PERMISSION" -> Show.NEED_PERMISSION
        phase == "INSTALLED" -> Show.INSTALLED
        else -> Show.PROGRESS
    }
}
