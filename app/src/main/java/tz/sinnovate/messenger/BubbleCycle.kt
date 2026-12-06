/*
 * File: BubbleCycle.kt
 * Purpose: Decide what a tap on the floating icon should do (A026).
 * What it does: Pure rules, mirrored by tools/test_bubble_cycle.py (which also reads the
 *               debounce number from this file). The cycle is read from the real state each
 *               time, not a stored counter: a resumed SINNOGRAM activity means full screen;
 *               the half-screen overlay panel showing means half; otherwise the icon only.
 *               A037: a tap goes icon → full, and full (or half) → icon. Half screen has its own
 *               button in the title bar. Taps closer than
 *               300 ms, or a tap while the full-screen activity is still mid-launch, are
 *               ignored so the cycle cannot skip a step.
 */
package tz.sinnovate.messenger

object BubbleCycle {
    const val DEBOUNCE_MS = 300L

    enum class State { ICON, FULL, HALF }
    enum class Action { NONE, OPEN_FULL, TO_HALF, TO_ICON }

    fun state(activityResumed: Boolean, overlayPanelShown: Boolean): State = when {
        activityResumed -> State.FULL
        overlayPanelShown -> State.HALF
        else -> State.ICON
    }

    fun actionFor(state: State): Action = when (state) {
        State.ICON -> Action.OPEN_FULL
        State.FULL -> Action.TO_ICON
        State.HALF -> Action.TO_ICON
    }

    fun onTap(
        activityResumed: Boolean,
        overlayPanelShown: Boolean,
        launching: Boolean,
        nowMs: Long,
        lastTapMs: Long
    ): Action {
        if (lastTapMs > 0L && nowMs - lastTapMs < DEBOUNCE_MS) return Action.NONE
        if (launching && !activityResumed) return Action.NONE
        return actionFor(state(activityResumed, overlayPanelShown))
    }
}
