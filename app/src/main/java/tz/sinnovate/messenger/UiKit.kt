/*
 * File: UiKit.kt
 * Purpose: Shared look and building blocks for the app's screens.
 * What it does: Builds the green title bar (with the gear button). The gear opens the complete
 *               Settings panel in one tap (A020). Text size and Save size live in that panel.
 *               and updates), a title-bar Info 'i', white cards, labels, inputs, switches and buttons, all sized
 *               from the chosen text size.
 *               A019/A032: a compact Sleeping / Quiet hours / Auto-reply emoji (😴 off, 😊 on) badge in the title bar, live-updated.
 * Created: 2026-12-05
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

object UiKit {

    private val infoListeners = java.util.WeakHashMap<Activity, () -> Unit>()

    const val GREEN = 0xFF128C7E.toInt()
    const val GREEN_DARK = 0xFF075E54.toInt()
    const val BG = 0xFFF0F2F5.toInt()
    const val INK = 0xFF1F2933.toInt()
    const val MUTED = 0xFF5F6B7A.toInt()
    const val RED = 0xFFC0392B.toInt()
    // A026: Waiting-row reason lines — dark, high-contrast (WCAG AA+) on white / tinted rows
    const val REASON_UNANSWERED = 0xFF7A1A12.toInt()
    const val REASON_REPLIED = 0xFF075E54.toInt()
    fun reasonColor(unanswered: Boolean): Int = if (unanswered) REASON_UNANSWERED else REASON_REPLIED
    fun reasonTypeface(): android.graphics.Typeface =
        if (android.os.Build.VERSION.SDK_INT >= 28)
            android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, 600, false)
        else android.graphics.Typeface.DEFAULT_BOLD


    // Size used in this run when "Save size" is not ticked (A023: backed by TextScale)
    var sessionTextSize: Float?
        get() = TextScale.session
        set(v) { TextScale.session = v?.let { TextScale.clamp(it) } }

    fun textSize(ctx: Context): Float = TextScale.size(ctx)

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun space(ctx: Context, v: Int): Int = TextScale.space(ctx, v)

    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    // A022: host a full-screen panel in an activity (PIN cover on top; the panel draws its own title bar)
    fun attachRoot(act: Activity, content: View) {
        val wrap = FrameLayout(act)
        wrap.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addPinGate(act, wrap)
        act.setContentView(wrap)
    }

    // [P001] Whole screen: title bar + text-size bar + scrolling content; returns the content column
    fun screen(act: Activity, title: String, onGear: (() -> Unit)?, onBack: (() -> Unit)?,
               extraTop: View? = null, showGear: Boolean = true): LinearLayout {
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }

        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(GREEN_DARK)
            setPadding(dp(act, 12), dp(act, 12), dp(act, 8), dp(act, 12))
        }
        val goBack = onBack
        val backClick: (() -> Unit)? = if (goBack == null) null else ({
            if (!InfoMode.consumeBack()) goBack()
        })
        if (backClick != null) {
            bar.addView(iconButton(act, R.drawable.ic_back, "Back", backClick))
        }
        bar.addView(TextView(act).apply {
            text = title
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(act) * 1.25f)
            setPadding(dp(act, 6), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // A019/A032: Sleeping / Quiet hours text, or 😴 / 😊 for Auto-reply off / on (always visible, live)
        val status = ReplyStatus.badge(act, compact = false) { kind -> ReplyStatus.openSetting(act, kind) }
        bar.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { rightMargin = dp(act, 4); leftMargin = dp(act, 4) })
        // A034: 🔔 AI problems (hidden when there are none)
        bar.addView(AiAlertsUi.bell(act, compact = false) { AiAlertsUi.show(act) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { rightMargin = dp(act, 4) })
        val iBtn = InfoMode.infoButton(act, false, onDark = true) { applyInfoChrome(act, root) }
        InfoMode.mark(iBtn, "info")
        bar.addView(iBtn)
        if (showGear) {
            val gear = iconButton(act, R.drawable.ic_gear, "Settings") {
                SettingsActivity.open(act)
            }
            InfoMode.mark(gear, "header_gear")
            bar.addView(gear)
        }
        val ver = TextView(act).apply {
            text = AppVersion.installedLabel(act)
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TextScale.sp(act, 10f))
            setPadding(dp(act, 2), 0, dp(act, 2), 0)
        }
        InfoMode.mark(ver, "version")
        bar.addView(ver)
        root.addView(bar, full())
        val banner = TextView(act).apply {
            tag = "sinno_info_banner"
            text = "Info mode: a short walkthrough of this screen. Next, Back or Exit, or choose Browse to tap any button."
            setTextColor(GREEN_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(act) * 0.85f)
            setBackgroundColor(0x33128C7E)
            setPadding(dp(act, 12), dp(act, 6), dp(act, 12), dp(act, 6))
            visibility = if (InfoMode.on) View.VISIBLE else View.GONE
        }
        root.addView(banner, full())
        if (extraTop != null) root.addView(extraTop, full())

        val scroll = ScrollView(act).apply {
            tag = "sinno_scroll"
            setOnScrollChangeListener { _, _, y, _, oldY -> if (y != oldY) SwipeRevealRow.closeOpen() }
        }
        val content = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 24))
            tag = "sinno_content"
        }
        scroll.addView(content, full())
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val host = InfoHost(act)
        host.contentRoot = root
        host.overlay = false
        host.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addPinGate(act, host)
        act.setContentView(host)
        bindInfoChrome(act) { applyInfoChrome(act, root) }
        return content
    }

    private fun bindInfoChrome(act: Activity, chrome: () -> Unit) {
        infoListeners.remove(act)?.let { InfoMode.removeOnChange(it) }
        infoListeners[act] = chrome
        InfoMode.addOnChange(chrome)
        chrome()
    }

    private fun applyInfoChrome(act: Activity, root: View) {
        val btn = root.findViewWithTag<TextView>("sinno_info_btn")
        (root.parent as? InfoHost)?.infoBtn = btn
        btn?.let { InfoMode.paintInfoButton(it) }
        root.findViewWithTag<View>("sinno_info_banner")?.visibility =
            if (InfoMode.on) View.VISIBLE else View.GONE
        InfoMode.outlineTree(root, InfoMode.on)
    }

    private fun iconButton(ctx: Context, icon: Int, desc: String, onClick: () -> Unit): ImageButton =
        ImageButton(ctx).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = desc
            val p = dp(ctx, 8)
            setPadding(p, p, p, p)
            setOnClickListener { onClick() }
        }

    // A018: "Check for updates: Automatic / Manual" (same pref as the floating panel's gear)
    fun updateModeRows(ctx: Context, parent: LinearLayout) {
        val prefs = Prefs(ctx)
        val title = sectionHeading(ctx, "Check for updates")
        InfoMode.mark(title, "update_mode")
        parent.addView(title)
        parent.addView(label(ctx,
            "Automatic looks for a newer SINNO when the app or the floating icon starts and shows an Install prompt. Manual only checks when you tap Check for update.",
            0.85f, false, MUTED))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        fun fill() {
            row.removeAllViews()
            listOf("auto" to "Automatic", "manual" to "Manual").forEach { (id, text) ->
                val b = button(ctx, text, primary = prefs.updateCheck == id) {
                    prefs.updateCheck = id
                    fill()
                }
                b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, dp(ctx, 6), dp(ctx, 4), 0) }
                InfoMode.mark(b, if (id == "auto") "update_auto" else "update_manual")
                row.addView(b)
            }
        }
        fill()
        parent.addView(row)
    }

    // A018: reply delay (seconds): one random wait per reply, between Shortest and Longest.
    // The same two prefs are edited from the reply gear and every title-bar gear.
    fun replyDelayRows(ctx: Context, parent: LinearLayout) {
        val prefs = Prefs(ctx)
        val title = sectionHeading(ctx, "Reply delay")
        InfoMode.mark(title, "reply_delay")
        parent.addView(title)
        val note = label(ctx, "", 0.85f, false, MUTED)
        val minV = label(ctx, "", 1.05f, true, INK)
        val maxV = label(ctx, "", 1.05f, true, INK)
        fun refresh() {
            minV.text = "${prefs.replyDelayMin} s"
            maxV.text = "${prefs.replyDelayMax} s"
            note.text = "Each automatic reply waits a random time between ${prefs.replyDelayMin} and ${prefs.replyDelayMax} seconds " +
                "(a new random time every reply). Reading, writing and typing all happen inside that wait. " +
                "SINNO cannot show WhatsApp's \"typing…\" to the customer while it waits."
        }
        fun line(name: String, v: TextView, step: (Int) -> Unit): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label(ctx, name, 0.95f, false, INK), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(smallButton(ctx, "▼") { step(-5) })
            v.gravity = Gravity.CENTER
            v.minWidth = dp(ctx, 56)
            addView(v)
            addView(smallButton(ctx, "▲") { step(5) })
        }
        parent.addView(line("Shortest", minV) { d ->
            prefs.replyDelayMin = (prefs.replyDelayMin + d).coerceIn(0, prefs.replyDelayMax)
            refresh()
        })
        parent.addView(line("Longest", maxV) { d ->
            prefs.replyDelayMax = (prefs.replyDelayMax + d).coerceIn(prefs.replyDelayMin, 600)
            refresh()
        })
        parent.addView(note)
        parent.addView(button(ctx, "Reset to 10 s – 1 min", primary = false) {
            prefs.setReplyDelay(10, 60)
            refresh()
        })
        refresh()
    }

    // A018: when the PIN lock is on, a cover asks for the PIN before any SINNO screen can be used
    private fun addPinGate(act: Activity, host: FrameLayout) {
        val prefs = Prefs(act)
        if (!prefs.locked) return
        val cover = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(BG)
            isClickable = true
            val p = dp(act, 28)
            setPadding(p, p, p, p)
        }
        cover.addView(label(act, "🔒  SINNOGRAM is locked", 1.3f, true, GREEN_DARK))
        cover.addView(label(act, "Enter your PIN to sign in on this phone.", 1f, false, MUTED).apply {
            setPadding(0, dp(act, 6), 0, dp(act, 12))
        })
        val pin = EditText(act).apply {
            hint = "PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(act) * 1.3f)
            gravity = Gravity.CENTER
            filters = arrayOf(android.text.InputFilter.LengthFilter(8))
        }
        cover.addView(pin)
        val msg = label(act, "", 0.9f, false, RED)
        cover.addView(msg)
        fun unlock() {
            val wait = Profile.lockoutSeconds(prefs)
            if (wait > 0) {
                msg.text = "Too many wrong tries. Wait $wait s."
            } else if (Profile.checkPin(prefs, pin.text.toString())) {
                prefs.locked = false
                (act.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(pin.windowToken, 0)
                host.removeView(cover)
                android.widget.Toast.makeText(act, "Unlocked", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                val w2 = Profile.lockoutSeconds(prefs)
                msg.text = if (w2 > 0) "Wrong PIN. Wait $w2 s before trying again." else "Wrong PIN"
                pin.setText("")
            }
        }
        cover.addView(button(act, "Unlock") { unlock() })
        cover.addView(button(act, "Forgot PIN?", primary = false) {
            android.app.AlertDialog.Builder(act)
                .setTitle("Reset the PIN?")
                .setMessage("This removes the PIN and also erases the AI keys saved on this phone, so nobody else can use them. Your other settings stay. You can set a new PIN and enter the keys again.")
                .setPositiveButton("Reset") { _, _ ->
                    Profile.resetForgotten(prefs)
                    host.removeView(cover)
                    android.widget.Toast.makeText(act, "PIN removed and AI keys erased", android.widget.Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        host.addView(cover, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun smallButton(ctx: Context, s: String, onClick: () -> Unit): Button =
        Button(ctx, null, android.R.attr.borderlessButtonStyle).apply {
            text = s
            setTextColor(GREEN_DARK)
            minWidth = dp(ctx, 40)
            minimumWidth = dp(ctx, 40)
            setOnClickListener { onClick() }
        }


    // ver009: compact unobtrusive gear used beside controls that have options
    fun gear(ctx: Context, desc: String = "Options", onClick: () -> Unit): ImageView {
        val d = dp(ctx, 36)
        val p = dp(ctx, 7)
        return ImageView(ctx).apply {
            setImageResource(R.drawable.ic_gear)
            setColorFilter(GREEN_DARK)
            contentDescription = desc
            setPadding(p, p, p, p)
            alpha = 0.85f
            layoutParams = LinearLayout.LayoutParams(d, d)
            setOnClickListener { onClick() }
        }
    }

    // Puts a gear to the right of an existing control
    fun withGear(ctx: Context, child: View, desc: String = "Options", onGear: () -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = full()
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, dp(ctx, 4), 0) }
            addView(child, lp)
            addView(gear(ctx, desc, onGear))
        }

    fun scrollToSection(act: Activity, tag: String) {
        (act as? SettingsActivity)?.revealSection(tag)   // A034: Cards / Steps views bring it forward first
        val scroll = act.window.decorView.findViewWithTag<ScrollView>("sinno_scroll") ?: return
        val target = act.window.decorView.findViewWithTag<View>(tag) ?: return
        scroll.post { scroll.smoothScrollTo(0, target.top) }
    }

    // A075 (2026-12-12): after a 🔍 Search result scrolls to a section, it blinks twice so you can see it
    fun flashSection(act: Activity, tag: String) {
        val target = act.window.decorView.findViewWithTag<View>(tag) ?: return
        target.postDelayed({
            target.animate().alpha(0.3f).setDuration(220).withEndAction {
                target.animate().alpha(1f).setDuration(220).withEndAction {
                    target.animate().alpha(0.3f).setDuration(220).withEndAction {
                        target.animate().alpha(1f).setDuration(260).start()
                    }.start()
                }.start()
            }.start()
        }, 500L)
    }

    // [P003] Basic pieces
    fun label(ctx: Context, s: String, scale: Float = 1f, bold: Boolean = false, color: Int = INK): TextView =
        TextView(ctx).apply {
            text = s
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(ctx) * scale)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    fun card(ctx: Context, title: String? = null, icon: String? = null): LinearLayout {
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = space(ctx, 14)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(ctx, 14).toFloat()
                setStroke(dp(ctx, 1), 0x33128C7E)
            }
        }
        c.layoutParams = full().apply { setMargins(0, dp(ctx, 6), 0, dp(ctx, 18)) }
        if (title != null) {
            c.addView(sectionHeader(ctx, title, icon))
            c.addView(divider(ctx))
        }
        return c
    }

    // Strong section title used on Settings cards and (in spirit) the main gear sheet
    fun sectionHeader(ctx: Context, title: String, icon: String? = null): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(ctx, 8))
        }
        if (!icon.isNullOrBlank()) {
            row.addView(TextView(ctx).apply {
                text = icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(ctx) * 1.15f)
                setPadding(0, 0, dp(ctx, 8), 0)
            })
        }
        row.addView(TextView(ctx).apply {
            text = title
            setTextColor(GREEN)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(ctx) * 1.15f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    // A033: bold heading for ONE setting or group of settings inside a card: a thin line and spacing
    // above (skipped with first = true for the heading right under the card title) and the heading text
    // in the app text size (TextScale), so "Default group to add to" and "Send mode" never run together.
    fun sectionHeading(ctx: Context, text: String, first: Boolean = false): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = full()
            if (!first) addView(View(ctx).apply {
                layoutParams = full().apply { height = dp(ctx, 1); setMargins(0, space(ctx, 14), 0, 0) }
                setBackgroundColor(0x33128C7E)
            })
            addView(label(ctx, text, 1f, true, GREEN_DARK).apply {
                setPadding(0, space(ctx, if (first) 2 else 10), 0, space(ctx, 4))
            })
        }

    fun divider(ctx: Context): View = View(ctx).apply {
        layoutParams = full().apply {
            height = dp(ctx, 1)
            setMargins(0, 0, 0, dp(ctx, 10))
        }
        setBackgroundColor(0x33128C7E)
    }

    // A search field with a clear ✕. onChange is called on every edit, including clear.
    fun searchBox(ctx: Context, hint: String, initial: String = "", onChange: (String) -> Unit): LinearLayout {
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = dp(ctx, 8)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(ctx, 12).toFloat()
                setStroke(dp(ctx, 1), 0x55128C7E)
            }
            layoutParams = full().apply { setMargins(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 4)) }
        }
        val input = EditText(ctx).apply {
            this.hint = hint
            setText(initial)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(ctx))
            setBackgroundColor(Color.TRANSPARENT)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            isSingleLine = true
            tag = "sinno_search_input"
        }
        val clear = TextView(ctx).apply {
            text = "✕"
            setTextColor(GREEN_DARK)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(ctx) * 1.1f)
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6))
            contentDescription = "Clear search"
            visibility = if (initial.isBlank()) View.GONE else View.VISIBLE
            tag = "sinno_search_clear"
        }
        InfoMode.mark(input, "settings_search")
        InfoMode.mark(clear, "search_clear")
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString() ?: ""
                clear.visibility = if (q.isBlank()) View.GONE else View.VISIBLE
                onChange(q)
            }
        })
        clear.setOnClickListener { input.setText("") ; input.requestFocus() }
        wrap.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        wrap.addView(clear)
        return wrap
    }

    fun button(ctx: Context, s: String, primary: Boolean = true, onClick: () -> Unit): Button =
        Button(ctx).apply {
            text = s
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(ctx))
            setTextColor(if (primary) Color.WHITE else GREEN_DARK)
            val pv = space(ctx, 8); val ph = space(ctx, 12)
            setPadding(ph, pv, ph, pv)
            minHeight = space(ctx, 40)
            background = GradientDrawable().apply {
                setColor(if (primary) GREEN else Color.WHITE)
                setStroke(dp(ctx, 1), GREEN)
                cornerRadius = dp(ctx, 10).toFloat()
            }
            layoutParams = full().apply { setMargins(0, space(ctx, 6), 0, 0) }
            setOnClickListener { onClick() }
        }

    // A034: a single-choice dropdown (replaces big radio-button lists, so a stray tap cannot change a
    // setting). options = id to label. onPick runs only when the user picks a DIFFERENT value;
    // setDropdown() changes the shown value without calling onPick (used to undo a cancelled pick).
    // The option labels are also in contentDescription so Settings search still finds them.
    fun dropdown(ctx: Context, options: List<Pair<String, String>>, selected: String,
                 onPick: (String) -> Unit): Spinner {
        val labels = options.map { it.second }
        val sp = Spinner(ctx, Spinner.MODE_DROPDOWN)
        val size = textSize(ctx)
        val pad = space(ctx, 10)
        sp.adapter = object : android.widget.ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(INK); setPadding(pad, pad, pad, pad)
                }
            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getDropDownView(position, convertView, parent) as TextView).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(INK); setPadding(pad, pad, pad, pad)
                }
        }.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val idx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        sp.setSelection(idx, false)
        sp.setTag(R.id.dropdown_value, options.getOrNull(idx)?.first ?: "")
        sp.contentDescription = labels.joinToString(", ")
        sp.background = GradientDrawable().apply {
            setColor(Color.WHITE)
            setStroke(dp(ctx, 1), GREEN)
            cornerRadius = dp(ctx, 10).toFloat()
        }
        sp.layoutParams = full().apply { setMargins(0, space(ctx, 6), 0, 0) }
        sp.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val picked = options.getOrNull(pos)?.first ?: return
                if (picked == sp.getTag(R.id.dropdown_value)) return
                sp.setTag(R.id.dropdown_value, picked)
                onPick(picked)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        return sp
    }

    fun setDropdown(sp: Spinner, options: List<Pair<String, String>>, id: String) {
        val i = options.indexOfFirst { it.first == id }
        if (i < 0) return
        sp.setTag(R.id.dropdown_value, id)
        sp.setSelection(i, false)
    }

    fun switch(ctx: Context, s: String, on: Boolean, onChange: (Boolean) -> Unit): Switch =
        Switch(ctx).apply {
            text = s
            isChecked = on
            setTextColor(INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(ctx))
            setPadding(0, dp(ctx, 6), 0, dp(ctx, 6))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }

    fun input(ctx: Context, hint: String, value: String, number: Boolean = false,
              secret: Boolean = false, lines: Int = 1): EditText =
        EditText(ctx).apply {
            this.hint = hint
            setText(value)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize(ctx))
            inputType = when {
                number -> InputType.TYPE_CLASS_NUMBER
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                lines > 1 -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (lines > 1) {
                minLines = lines
                gravity = Gravity.TOP or Gravity.START
            } else {
                maxLines = 1
            }
        }
}
