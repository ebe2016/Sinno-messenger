/*
 * File: ReplyStatus.kt
 * Purpose: The compact title-bar badge that shows why SINNO is not auto-replying.
 * What it does: Picks the most important state — Sleeping (schedule or Sleep now), then
 *               Quiet hours, then Auto-reply off — and paints a small pill in the title bar.
 *               When none of those apply the badge is hidden, so the bar stays uncluttered.
 *               It updates itself when the window starts or ends, and when a setting changes.
 * Created: 2026-12-06 (A019)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar
import java.util.WeakHashMap

object ReplyStatus {

    enum class Kind { SLEEPING, QUIET, AUTO_OFF, AWAKE }

    data class State(val kind: Kind, val label: String, val help: String)

    private val main = Handler(Looper.getMainLooper())
    private val listeners = WeakHashMap<View, () -> Unit>()
    private val tick = object : Runnable {
        override fun run() {
            val rows: List<Pair<View, () -> Unit>>
            synchronized(listeners) { rows = listeners.entries.map { it.toPair() } }
            if (rows.isEmpty()) return
            var wait = 60_000L
            for ((v, fn) in rows) {
                if (!v.isAttachedToWindow) continue
                try { fn() } catch (_: Exception) { }
                val d = nextChangeAt(Prefs(v.context)) - System.currentTimeMillis()
                if (d in 1 until wait) wait = d
            }
            main.removeCallbacks(this)
            main.postDelayed(this, (wait + 250L).coerceIn(400L, 60_000L))
        }
    }

    // The one reason auto-replies are blocked right now, or AWAKE if they may run
    fun of(prefs: Prefs, now: Calendar = Calendar.getInstance()): State =
        when {
            SleepSchedule.isSleeping(prefs, now) ->
                State(Kind.SLEEPING, "Sleeping", "status_sleeping")
            SleepSchedule.inQuietHours(prefs, now) ->
                State(Kind.QUIET, "Quiet hours", "status_quiet")
            !prefs.enabled ->
                State(Kind.AUTO_OFF, "Auto off", "status_auto_off")
            else ->
                State(Kind.AWAKE, "", "")
        }

    // When the badge should next change (sleep start/end, Sleep now end, or a quiet-hours hour)
    fun nextChangeAt(prefs: Prefs, now: Long = System.currentTimeMillis()): Long {
        var soonest = now + 60_000L
        fun consider(t: Long?) {
            if (t != null && t > now && t < soonest) soonest = t
        }
        consider(SleepSchedule.silentUntil(prefs, now))
        if (prefs.sleepEnabled) {
            val start = SleepSchedule.minutes(prefs.sleepStart)
            val end = SleepSchedule.minutes(prefs.sleepEnd)
            if (start != end && !SleepSchedule.asleep(prefs)) {
                consider(SleepSchedule.todayOrTomorrow(prefs.sleepStart, now))
            }
        }
        consider(nextQuietChange(prefs, now))
        return soonest
    }

    fun nextQuietChange(prefs: Prefs, now: Long = System.currentTimeMillis()): Long? {
        if (!prefs.quietOn) return null
        val s = prefs.quietStart
        val e = prefs.quietEnd
        if (s == e) return null
        val cal = Calendar.getInstance().also { it.timeInMillis = now }
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val inQ = if (s < e) h in s until e else (h >= s || h < e)
        val target = if (inQ) e else s
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.set(Calendar.HOUR_OF_DAY, target)
        if (cal.timeInMillis <= now) cal.add(Calendar.DATE, 1)
        return cal.timeInMillis
    }

    fun notifyChanged() {
        main.post {
            main.removeCallbacks(tick)
            tick.run()
        }
    }

    // A compact pill for a title bar. Hidden while awake. Tapping opens the matching setting.
    fun badge(ctx: Context, compact: Boolean, onTap: (Kind) -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(6), px(3), px(7), px(3))
        }
        val icon = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        val lab = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 10f else 11f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }
        box.addView(icon, LinearLayout.LayoutParams(px(13), px(13)).apply { rightMargin = px(3) })
        box.addView(lab)
        fun paint() {
            val st = of(Prefs(ctx))
            if (st.kind == Kind.AWAKE) {
                box.visibility = View.GONE
                box.contentDescription = "Awake"
                return
            }
            box.visibility = View.VISIBLE
            val label = when {
                compact && st.kind == Kind.QUIET -> "Quiet"
                else -> st.label
            }
            lab.text = label
            val (bg, fg, res) = when (st.kind) {
                Kind.SLEEPING -> Triple(0xFFFFE082.toInt(), 0xFF4A3500.toInt(), R.drawable.ic_moon)
                Kind.QUIET -> Triple(0xFFBBDEFB.toInt(), 0xFF0D47A1.toInt(), R.drawable.ic_quiet)
                else -> Triple(0xFFFFCDD2.toInt(), 0xFF8B0000.toInt(), 0)
            }
            box.background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = px(10).toFloat()
            }
            lab.setTextColor(fg)
            if (res != 0) {
                icon.visibility = View.VISIBLE
                icon.setImageResource(res)
                icon.setColorFilter(fg)
            } else {
                icon.visibility = View.GONE
                icon.setImageDrawable(null)
            }
            box.contentDescription = st.label
            InfoMode.mark(box, st.help)
        }
        box.setOnClickListener {
            val k = of(Prefs(ctx)).kind
            if (k != Kind.AWAKE) onTap(k)
        }
        watch(box) { paint() }
        return box
    }

    fun openSetting(ctx: Context, kind: Kind) {
        when (kind) {
            Kind.SLEEPING -> SettingsActivity.open(ctx, "sleep")
            Kind.QUIET -> SettingsActivity.open(ctx, "quiet")
            Kind.AUTO_OFF -> {
                val i = Intent(ctx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP)
                ctx.startActivity(i)
            }
            Kind.AWAKE -> { }
        }
    }

    fun refresh(view: View?) {
        if (view == null) return
        val fn = synchronized(listeners) { listeners[view] } ?: return
        main.post {
            try { fn() } catch (_: Exception) { }
        }
    }

    private fun watch(view: View, paint: () -> Unit) {
        synchronized(listeners) { listeners[view] = paint }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { notifyChanged() }
            override fun onViewDetachedFromWindow(v: View) { }
        })
        paint()
        if (view.isAttachedToWindow) notifyChanged()
    }
}
