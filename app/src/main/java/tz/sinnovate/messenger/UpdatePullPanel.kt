/*
 * File: UpdatePullPanel.kt
 * Purpose: The update panel revealed by pulling down from the top of a main page (A072). It sits directly below the
 *          fixed green header and pushes the page down as it opens.
 * What it does: Shows "Check for updates?" with Install and Cancel, centred. Install (only the button) checks GitHub
 *               with Updater.fetchLatest(); if a newer version exists it hands over to the existing install path
 *               (UpdateProgress.installLatest: download with percentage, verify, Android's installer). Progress, errors
 *               (with Retry) and "You're up to date." appear inside the panel; up to date collapses by itself after
 *               2.5 s, Cancel collapses it. Releasing the pull never installs (PullUpdate.Release has no such outcome).
 *               A075 (2026-12-12): a "🔍 Search settings, chats, messages, courses…" box at the top of the panel opens
 *               Search SINNOGRAM.
 * Created: 2026-12-10 (A072)
 */
package tz.sinnovate.messenger

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.util.concurrent.Executors

internal class UpdatePullPanel(
    context: Context,
    private val installCtx: () -> Context,      // the Activity when there is one (installer prompts need it)
    private val textSize: () -> Float
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private val threshold = PullUpdate.THRESHOLD_DP * density
    private val maxH = PullUpdate.MAX_DP * density
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private var anim: ValueAnimator? = null
    private var open = false
    private var checking = false
    private var upToDate = false
    private var checkError: String? = null
    private var installStarted = false
    private val collapseLater = Runnable { collapse() }

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val p = dp(12)
        setPadding(p, p, p, p)
    }
    private val title = label("Check for updates?", true)
    private val status = label("", false)
    private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
    private val spin = ProgressBar(context).apply { isIndeterminate = true }
    private val buttons = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private val installBtn = button("Install", true) { onInstall() }
    private val cancelBtn = button("Cancel", false) { collapse() }
    private val retryBtn = button("Retry", true) { onInstall() }
    private val settingBtn = button("Open setting", true) { UpdateProgress.askInstallPermission(installCtx()) }
    private val listener: () -> Unit = { main.post { paint() } }

    val isHidden: Boolean get() = !open && height == 0 && (layoutParams?.height ?: 0) == 0

    // A075 (2026-12-12): pulling down also shows a search box at the top; tapping it opens 🔍 Search SINNOGRAM
    private val searchBox = TextView(context).apply {
        text = "🔍  Search settings, chats, messages, courses…"
        setTextColor(0xFF5F6B7A.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize())
        minHeight = dp(46)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.WHITE); cornerRadius = dp(23).toFloat(); setStroke(dp(2), 0xFF128C7E.toInt())
        }
        isClickable = true; isFocusable = true
        contentDescription = "Search SINNOGRAM"
        setOnClickListener { if (!InfoMode.on) { collapse(); SearchActivity.open(installCtx()) } }
        InfoMode.mark(this, "search_open")
    }

    init {
        setBackgroundColor(0xFFDDF3EC.toInt())          // mint, under the teal header
        clipChildren = true
        contentDescription = "Update panel"
        content.addView(searchBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(10) })
        content.addView(title)
        content.addView(status)
        content.addView(bar, LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        content.addView(spin, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(6) })
        listOf(installBtn, retryBtn, settingBtn, cancelBtn).forEach {
            buttons.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(dp(6), dp(8), dp(6), 0) })
        }
        content.addView(buttons)
        addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        InfoMode.mark(this, "pull_update")
        paint()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); UpdateProgress.addListener(listener) }
    override fun onDetachedFromWindow() { UpdateProgress.removeListener(listener); main.removeCallbacks(collapseLater); super.onDetachedFromWindow() }

    private fun dp(v: Int) = (v * density).toInt()

    private fun label(s: String, bold: Boolean) = TextView(context).apply {
        text = s
        gravity = Gravity.CENTER
        setTextColor(UiKit.INK)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (bold) textSize() + 1f else textSize() - 1f)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun button(s: String, primary: Boolean, onClick: () -> Unit) = Button(context).apply {
        text = s
        isAllCaps = false
        minHeight = dp(44); minWidth = dp(110)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize())
        setTextColor(if (primary) Color.WHITE else UiKit.GREEN_DARK)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(if (primary) UiKit.GREEN_DARK else Color.WHITE)
            setStroke(dp(1), UiKit.GREEN_DARK)
            cornerRadius = dp(10).toFloat()
        }
        setOnClickListener { if (!InfoMode.on) onClick() }
    }

    private fun setH(h: Int) {
        val lp = layoutParams ?: return
        lp.height = h
        layoutParams = lp
    }

    // ---------------- gesture ----------------

    fun beginDrag() {
        anim?.cancel()
        main.removeCallbacks(collapseLater)
        resetState()
        paint()
    }

    fun dragTo(fingerPx: Float) {
        val h = PullUpdate.damp(fingerPx, threshold, maxH)
        content.alpha = PullUpdate.reveal(h, threshold)
        setH(h.toInt())
    }

    // Finger lifted: open or collapse only. Install is never started from here.
    fun release() {
        when (PullUpdate.onRelease(height.toFloat(), threshold)) {
            PullUpdate.Release.OPEN -> openNow()
            PullUpdate.Release.COLLAPSE -> collapse()
        }
    }

    private fun animateTo(target: Int, end: () -> Unit) {
        anim?.cancel()
        val from = height
        anim = ValueAnimator.ofInt(from, target).apply {
            duration = PullUpdate.ANIM_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { setH(it.animatedValue as Int) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) end() }
            })
            start()
        }
    }

    private fun naturalHeight(): Int {
        content.measure(MeasureSpec.makeMeasureSpec(maxOf(width, dp(300)), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return maxOf(content.measuredHeight, threshold.toInt())
    }

    private fun openNow() {
        open = true
        content.alpha = 1f
        paint()
        animateTo(naturalHeight()) { setH(ViewGroup.LayoutParams.WRAP_CONTENT) }   // then grows with the progress
    }

    fun collapse() {
        main.removeCallbacks(collapseLater)
        if (height == 0 && !open) { setH(0); return }
        if (height > 0 && (layoutParams?.height ?: 0) < 0) setH(height)            // from WRAP_CONTENT to a number
        open = false
        animateTo(0) { setH(0); resetState(); paint() }
    }

    private fun resetState() {
        if (UpdateProgress.isBusy) return             // an install already running keeps showing its progress
        checking = false; upToDate = false; checkError = null; installStarted = false
    }

    // ---------------- Install (button only) ----------------

    private fun onInstall() {
        if (checking || UpdateProgress.isBusy) return
        checking = true; upToDate = false; checkError = null; installStarted = false
        paint()
        val ctx = installCtx()
        io.execute {
            try {
                val rel = Updater.fetchLatest()
                val newer = PullUpdate.isNewer(Updater.versionNumber(rel.version), AppVersion.installedCode(ctx))
                main.post {
                    checking = false
                    if (!newer) {
                        upToDate = true
                        paint()
                        main.postDelayed(collapseLater, PullUpdate.UP_TO_DATE_MS)
                    } else {
                        installStarted = true
                        UpdateProgress.requestNotifications(ctx)
                        UpdateProgress.installLatest(ctx, rel)      // the existing download / verify / installer path
                        paint()
                    }
                }
            } catch (e: Exception) {
                main.post {
                    checking = false
                    checkError = AutoReplyLog.scrub(e.message ?: "could not check")
                    paint()
                }
            }
        }
    }

    // ---------------- painting ----------------

    private fun paint() {
        val st = UpdateProgress.state
        if (UpdateProgress.isBusy) installStarted = true
        val show = PullUpdate.show(checking, upToDate, checkError, installStarted, st.phase.name)
        fun vis(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        title.text = when (show) {
            PullUpdate.Show.PROMPT -> "Check for updates?"
            PullUpdate.Show.CHECKING -> "Checking for updates…"
            PullUpdate.Show.UP_TO_DATE -> "You're up to date."
            PullUpdate.Show.INSTALLED -> "Updated"
            PullUpdate.Show.ERROR -> "Update did not finish"
            PullUpdate.Show.NEED_PERMISSION -> "Allow SINNOGRAM to install updates"
            PullUpdate.Show.PROGRESS -> "Updating SINNOGRAM"
        }
        status.text = when (show) {
            PullUpdate.Show.UP_TO_DATE -> "SINNOGRAM ${Updater.installedVersion(context)} is the latest version."
            PullUpdate.Show.ERROR -> checkError?.let { "Could not check: $it" } ?: UpdateProgress.line(st)
            PullUpdate.Show.PROGRESS, PullUpdate.Show.INSTALLED, PullUpdate.Show.NEED_PERMISSION -> UpdateProgress.line(st)
            else -> ""
        }
        status.setTextColor(if (show == PullUpdate.Show.ERROR) UiKit.RED else UiKit.INK)
        vis(status, status.text.isNotEmpty())
        val downloading = show == PullUpdate.Show.PROGRESS && st.phase == UpdateProgress.Phase.DOWNLOADING
        vis(bar, downloading)
        if (downloading) {
            bar.isIndeterminate = st.total <= 0
            if (st.total > 0) bar.progress = (st.done * 100 / st.total).toInt().coerceIn(0, 100)
        }
        vis(spin, show == PullUpdate.Show.CHECKING || (show == PullUpdate.Show.PROGRESS && !downloading))
        vis(installBtn, show == PullUpdate.Show.PROMPT)
        vis(retryBtn, show == PullUpdate.Show.ERROR)
        vis(settingBtn, show == PullUpdate.Show.NEED_PERMISSION)
        vis(cancelBtn, show != PullUpdate.Show.CHECKING && show != PullUpdate.Show.PROGRESS)
        cancelBtn.text = if (show == PullUpdate.Show.PROMPT || show == PullUpdate.Show.ERROR) "Cancel" else "Close"
    }
}
