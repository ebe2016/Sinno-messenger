/*
 * File: SearchNav.kt
 * Purpose: Takes you to a search result (A075) and shows the "‹ Back to results" chip.
 * What it does: go() opens the place a result points to:
 *               - a Settings section: the full Settings, scrolled to that section, which then blinks twice;
 *               - an app tab (Home, Inbox › Waiting / Officer / Handled, Actions, Posts, Select & Sender, Audience):
 *                 the SINNOGRAM screen on that tab;
 *               - a screen (Customer buttons, Floating buttons, Suggest a feature, Profile, Import chats);
 *               - a chat: WhatsApp on that chat (by number; a saved contact without a number is opened by name with
 *                 SINNO accessibility, or WhatsApp's chat list when that is off);
 *               - a course: its page on svt.ac.tz.
 *               Then a small "‹ Back to results" chip stays at the top of the screen (over any app) for 3 minutes:
 *               tap it to return to the same search and results, or ✕ to close it. It needs "Display over other
 *               apps", which the floating icon already uses; without it a toast says how to search again.
 * Created: 2026-12-12 (A075)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

object SearchNav {
    private val main = Handler(Looper.getMainLooper())
    private var chip: View? = null
    private val hideLater = Runnable { hideChip() }
    const val CHIP_MS = 180_000L

    // [P001] Open the place a result points to
    fun go(ctx: Context, hit: SearchIndex.Hit) {
        val c = ctx.applicationContext
        val prefs = Prefs(c)
        val kind = hit.target.substringBefore(':')
        val arg = hit.target.substringAfter(':')
        when (kind) {
            "settings" -> {
                val i = Intent(c, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(SettingsActivity.EXTRA_SECTION, arg)
                    .putExtra(SettingsActivity.EXTRA_FILTER, "")
                    .putExtra(SettingsActivity.EXTRA_HIGHLIGHT, true)
                start(c, i)
            }
            "tab" -> {
                prefs.panelTab = arg
                HomeLaunch.open(c)
            }
            "screen" -> when (arg) {
                "customer_buttons" -> start(c, Intent(c, CustomerButtonsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "floating_buttons" -> FloatButtonsActivity.open(c)
                "feature" -> FeatureRequestActivity.open(c)
                "profile" -> ProfileActivity.open(c)
                "import" -> start(c, Intent(c, ImportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            "chat" -> openChat(c, arg)
            "url" -> start(c, Intent(Intent.ACTION_VIEW, Uri.parse(arg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun start(c: Context, i: Intent) {
        try { c.startActivity(i) } catch (_: Exception) { Toast.makeText(c, "Could not open it", Toast.LENGTH_LONG).show() }
    }

    private fun openChat(c: Context, key: String) {
        val ch = ChatStore(c).chat(key) ?: run { Toast.makeText(c, "That chat is no longer in SINNOGRAM", Toast.LENGTH_LONG).show(); return }
        val number = ch.number?.takeIf { SearchIndex.digits(it).length >= 7 } ?: WaOpen.numberFromName(ch.name)
        if (number != null) { WaOpen.open(c, number, ch.pkg, null); return }
        val a = WaAccessibilityService.instance
        if (a == null) {
            WaOpen.open(c, null, ch.pkg, null)
            Toast.makeText(c, "Open “${ch.name}” in WhatsApp (turn on SINNO accessibility to open it for you)", Toast.LENGTH_LONG).show()
            return
        }
        Thread { ChatOpener.open(c, a, ch.name, ch.pkg) { false } }.start()
    }

    // [P002] "‹ Back to results" over the screen you landed on
    fun showChip(ctx: Context, query: String) {
        val c = ctx.applicationContext
        hideChip()
        if (!Settings.canDrawOverlays(c)) {
            Toast.makeText(c, "To go back to the results: long-press the floating icon → 🔍 Search", Toast.LENGTH_LONG).show()
            return
        }
        val wm = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val d = c.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply { setColor(0xF2075E54.toInt()); cornerRadius = dp(22).toFloat() }
            elevation = dp(8).toFloat()
        }
        val back = TextView(c).apply {
            text = "‹  Back to results: “" + query.take(24) + "”"
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(260)
            minHeight = dp(40)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
            contentDescription = "Back to the search results for $query"
            setOnClickListener { hideChip(); SearchActivity.open(c, query) }
        }
        val close = TextView(c).apply {
            text = "✕"
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            minWidth = dp(40); minHeight = dp(40)
            contentDescription = "Close"
            setOnClickListener { hideChip() }
        }
        box.addView(back)
        box.addView(close)
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(64) }
        try {
            wm.addView(box, lp)
            chip = box
            main.postDelayed(hideLater, CHIP_MS)
        } catch (_: Exception) { chip = null }
    }

    fun hideChip() {
        main.removeCallbacks(hideLater)
        val v = chip ?: return
        chip = null
        try { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Exception) { }
    }
}
