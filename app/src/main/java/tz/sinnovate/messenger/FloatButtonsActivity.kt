/*
 * File: FloatButtonsActivity.kt
 * Purpose: The "Floating buttons" settings screen (A073): the list of extra floating buttons and the editor for one.
 * What it does: List: the main floating button (always kept) and up to 6 extra buttons, each with an On switch
 *               (activate / deactivate), Edit, ▲ ▼ to change the order, and Delete (asks first); "＋ New floating
 *               button". Editor: label, icon, what it does (SINNO reply, course link, group invite, a customer
 *               button, a saved text, Inbox, open SINNOGRAM), its own send mode for buttons that write text (follow
 *               SINNOGRAM's setting / write only / write and send), the areas where it shows up (one-to-one chats,
 *               group chats, the chat list, other apps, and the suggested home screen, unsaved numbers and chats
 *               waiting for a reply), and its place (left, right, top or bottom edge, floating on its own, or attached
 *               to the main floating button on a side you choose). Save checks the button can run.
 *               Opened from Settings → Floating icon, the Actions menu, the small floating card, or a long press on a
 *               floating button (which can open the editor straight away for a new button "here" or for that button).
 * Created: 2026-12-11 (A073)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import java.util.UUID

class FloatButtonsActivity : Activity() {

    companion object {
        private const val EXTRA_EDIT = "fb_edit"
        private const val EXTRA_NEW = "fb_new"
        private const val EXTRA_AREA = "fb_area"
        private const val EXTRA_POS = "fb_pos"
        private const val EXTRA_SIDE = "fb_side"

        // The list
        fun open(ctx: Context) = start(ctx, Intent(ctx, FloatButtonsActivity::class.java))

        // The editor for one button
        fun edit(ctx: Context, id: String) =
            start(ctx, Intent(ctx, FloatButtonsActivity::class.java).putExtra(EXTRA_EDIT, id))

        // A new button, set to show in this area and in this place
        fun newHere(ctx: Context, area: String?, pos: String, side: String) =
            start(ctx, Intent(ctx, FloatButtonsActivity::class.java).putExtra(EXTRA_NEW, true)
                .putExtra(EXTRA_AREA, area ?: "").putExtra(EXTRA_POS, pos).putExtra(EXTRA_SIDE, side))

        private fun start(ctx: Context, i: Intent) {
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (_: Exception) { }
        }
    }

    private lateinit var prefs: Prefs
    private var draft: FloatButtons.Btn? = null      // the button being edited (null = the list)
    private var draftIsNew = false
    private var openedOnEditor = false                // Back from an editor opened from a floating button closes

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        TextScale.bind(this) { if (!isFinishing) try { build() } catch (_: Exception) { } }
        readIntent(intent)
        build()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) { setIntent(intent); readIntent(intent); build() }
    }

    private fun readIntent(i: Intent) {
        draft = null; draftIsNew = false; openedOnEditor = false
        val list = all()
        i.getStringExtra(EXTRA_EDIT)?.let { id ->
            list.firstOrNull { it.id == id }?.let { draft = it; openedOnEditor = true }
        }
        if (i.getBooleanExtra(EXTRA_NEW, false)) {
            if (!FloatButtons.canAdd(list.size)) {
                toast("You already have ${FloatButtons.MAX} floating buttons. Delete one first.")
            } else {
                val area = i.getStringExtra(EXTRA_AREA)?.takeIf { it in FloatButtons.AREAS }
                draft = FloatButtons.newButton(newId(), FloatButtons.A_COURSE,
                    areas = area?.let { setOf(it) },
                    pos = i.getStringExtra(EXTRA_POS)?.takeIf { it in FloatButtons.POSITIONS } ?: FloatButtons.P_MFB,
                    side = i.getStringExtra(EXTRA_SIDE)?.takeIf { it in FloatButtons.SIDES } ?: FloatButtons.SIDE_ABOVE)
                draftIsNew = true; openedOnEditor = true
            }
        }
    }

    private fun all() = FloatButtons.parse(prefs.fbButtons)
    private fun save(list: List<FloatButtons.Btn>) { prefs.fbButtons = FloatButtons.toJson(list) }
    private fun newId() = "fb" + UUID.randomUUID().toString().take(8)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun muted(s: String) = UiKit.label(this, s, 0.85f, false, UiKit.MUTED)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (InfoMode.consumeBack()) return
        if (draft != null && !openedOnEditor) { draft = null; build(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun build() {
        val d = draft
        if (d == null) buildList() else buildEditor(d)
    }

    // ---------------- the list ----------------

    // [P001] Main button card, one card per extra button, and "＋ New floating button"
    private fun buildList() {
        val c = UiKit.screen(this, "Floating buttons", onGear = null, onBack = { finish() }, showGear = false)
        val intro = UiKit.card(this)
        InfoMode.mark(intro, "fb_intro")
        intro.addView(UiKit.label(this, "Extra round buttons that appear on the screens you choose, for example inside a " +
            "WhatsApp chat. Tap one to run it; long-press it for its options. You can have up to ${FloatButtons.MAX}."))
        if (prefs.bubbleMode == "whatsapp") {
            intro.addView(UiKit.label(this, "The floating icon is set to WhatsApp only, so buttons set for the home screen or " +
                "other apps stay hidden. Change it in Settings → Floating icon.", 0.85f, true, UiKit.RED))
        }
        c.addView(intro)

        val mfb = UiKit.card(this, "Main floating button", "◉")
        InfoMode.mark(mfb, "fb_main")
        mfb.addView(muted("Always kept, and works as before (tap: full screen / back to the icon). Long-press it for: " +
            "＋ New button here · ＋ Show an existing button here · ⚙ All floating buttons."))
        c.addView(mfb)

        val list = all()
        if (list.isEmpty()) c.addView(muted("No extra buttons yet."))
        list.forEachIndexed { i, b ->
            val card = UiKit.card(this, "${b.icon} ${b.label}".trim())
            InfoMode.mark(card, "fb_item")
            val sw = UiKit.switch(this, if (b.on) "On" else "Off", b.on) { on ->
                save(FloatButtons.upsert(all(), b.copy(on = on))); build()
            }
            InfoMode.mark(sw, "fb_on")
            card.addView(sw)
            card.addView(muted(FloatButtons.summary(b)))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun cell(label: String, primary: Boolean, help: String, act: () -> Unit) {
                val btn = UiKit.button(this, label, primary) { act() }
                InfoMode.mark(btn, help)
                row.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, UiKit.dp(this@FloatButtonsActivity, 4), 0) })
            }
            cell("Edit", true, "fb_edit") { draft = b; draftIsNew = false; build() }
            if (i > 0) cell("▲", false, "fb_order") { save(FloatButtons.move(all(), b.id, -1)); build() }
            if (i < list.size - 1) cell("▼", false, "fb_order") { save(FloatButtons.move(all(), b.id, 1)); build() }
            cell("Delete", false, "fb_delete") { confirmDelete(b, back = false) }
            card.addView(row)
            c.addView(card)
        }

        val add = UiKit.button(this, if (FloatButtons.canAdd(list.size)) "＋ New floating button"
            else "Limit reached (${FloatButtons.MAX} buttons)") {
            if (!FloatButtons.canAdd(all().size)) { toast("Delete a button first (up to ${FloatButtons.MAX})"); return@button }
            draft = FloatButtons.newButton(newId(), FloatButtons.A_COURSE)
            draftIsNew = true
            build()
        }
        add.isEnabled = FloatButtons.canAdd(list.size)
        InfoMode.mark(add, "fb_new")
        c.addView(add)
    }

    private fun confirmDelete(b: FloatButtons.Btn, back: Boolean) {
        AlertDialog.Builder(this)
            .setTitle("Delete this floating button?")
            .setMessage("“${b.label.ifBlank { FloatButtons.actionLabel(b.action) }}” will be removed from every screen. " +
                "This cannot be undone, but you can make it again.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                save(FloatButtons.remove(all(), b.id))
                toast("Deleted")
                if (back && openedOnEditor) { finish(); return@setPositiveButton }
                draft = null
                build()
            }.show()
    }

    // ---------------- the editor ----------------

    private fun watch(e: EditText, set: (String) -> Unit) = e.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { set(s?.toString() ?: "") }
    })

    // [P002] Every field changes the draft; nothing is stored until Save
    private fun buildEditor(start: FloatButtons.Btn) {
        val c = UiKit.screen(this, if (draftIsNew) "New floating button" else "Edit floating button",
            onGear = null, onBack = { onBackPressedCompat() }, showGear = false)

        // What it does
        val what = UiKit.card(this, "What the button does")
        InfoMode.mark(what, "fb_action")
        what.addView(UiKit.dropdown(this, FloatButtons.ACTIONS.map { it to FloatButtons.actionLabel(it) }, start.action) { a ->
            val cur = draft ?: return@dropdown
            val arg = if (a == FloatButtons.A_CUSTOMER) CustomerButtons.MENU else if (a == FloatButtons.A_TEXT) cur.arg.takeIf { cur.action == a } ?: "" else ""
            // a new label / icon follows the action until you type your own
            val autoLabel = cur.label == FloatButtons.defaultLabel(cur.action, cur.arg)
            val autoIcon = cur.icon == FloatButtons.defaultIcon(cur.action, cur.arg)
            draft = cur.copy(action = a, arg = arg,
                label = if (autoLabel) FloatButtons.defaultLabel(a, arg) else cur.label,
                icon = if (autoIcon) FloatButtons.defaultIcon(a, arg) else cur.icon)
            build()
        })
        if (start.action == FloatButtons.A_CUSTOMER) {
            what.addView(muted("Which customer button (its message is made for the open chat, as on the Customer buttons screen)"))
            what.addView(UiKit.dropdown(this, CustomerButtons.ALL.map { it to CustomerButtons.label(it) },
                start.arg.ifBlank { CustomerButtons.MENU }) { id ->
                val cur = draft ?: return@dropdown
                val autoLabel = cur.label == FloatButtons.defaultLabel(cur.action, cur.arg)
                val autoIcon = cur.icon == FloatButtons.defaultIcon(cur.action, cur.arg)
                draft = cur.copy(arg = id,
                    label = if (autoLabel) FloatButtons.defaultLabel(cur.action, id) else cur.label,
                    icon = if (autoIcon) FloatButtons.defaultIcon(cur.action, id) else cur.icon)
                build()
            })
        }
        if (start.action == FloatButtons.A_TEXT) {
            what.addView(muted("The text this button writes into the chat"))
            val t = UiKit.input(this, "For example: our office hours are 8:00–17:00, Monday to Friday", start.arg, lines = 4)
            watch(t) { v -> draft = draft?.copy(arg = v) }
            what.addView(t)
        }
        if (start.action == FloatButtons.A_INVITE) {
            what.addView(muted("Uses the groups and invite links you set in Settings → group invite, in one-to-one chats only."))
        }
        c.addView(what)

        // Send mode (each button chooses its own)
        if (FloatButtons.writesText(start.action)) {
            val sm = UiKit.card(this, "When tapped")
            InfoMode.mark(sm, "fb_send")
            sm.addView(UiKit.dropdown(this, FloatButtons.SEND_MODES.map { it to FloatButtons.sendLabel(it) }, start.send) { s ->
                draft = draft?.copy(send = s)
            })
            sm.addView(muted("SINNOGRAM's setting now: " + if (prefs.autoSendScreen) "write and press Send" else "write only"))
            c.addView(sm)
        }

        // Label and icon
        val look = UiKit.card(this, "Label and icon")
        InfoMode.mark(look, "fb_look")
        val label = UiKit.input(this, "Label (short, shown under the button)", start.label)
        watch(label) { v -> draft = draft?.copy(label = v.take(20)) }
        look.addView(label)
        val icon = UiKit.input(this, "Icon (one emoji or a letter)", start.icon)
        watch(icon) { v -> draft = draft?.copy(icon = v.trim().take(4)) }
        look.addView(icon)
        c.addView(look)

        // Where it shows up
        val where = UiKit.card(this, "Where it shows up")
        InfoMode.mark(where, "fb_areas")
        FloatButtons.AREAS.forEach { a ->
            where.addView(CheckBox(this).apply {
                text = FloatButtons.areaLabel(a)
                isChecked = a in start.areas
                setTextColor(UiKit.INK)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, UiKit.textSize(this@FloatButtonsActivity))
                setOnCheckedChangeListener { _, on ->
                    val cur = draft ?: return@setOnCheckedChangeListener
                    draft = cur.copy(areas = if (on) cur.areas + a else cur.areas - a)
                }
            })
        }
        where.addView(muted("Unsaved numbers and chats waiting for a reply are one-to-one chats: tick only those to show the " +
            "button just there. Buttons never show over the lock screen, installers or permission screens, or while SINNOGRAM is open."))
        c.addView(where)

        // Place
        val place = UiKit.card(this, "Place on the screen")
        InfoMode.mark(place, "fb_place")
        place.addView(UiKit.dropdown(this, FloatButtons.POSITIONS.map { it to FloatButtons.positionLabel(it) }, start.pos) { p ->
            draft = draft?.copy(pos = p)
            build()
        })
        if (start.pos == FloatButtons.P_MFB) {
            place.addView(muted("Which side of the main floating button (it moves with it)"))
            place.addView(UiKit.dropdown(this, FloatButtons.SIDES.map { it to FloatButtons.sideLabel(it) }, start.side) { s ->
                draft = draft?.copy(side = s)
            })
        }
        if (start.pos == FloatButtons.P_FREE) place.addView(muted("Drag the button where you want it; it stays there."))
        if (start.pos == FloatButtons.P_LEFT || start.pos == FloatButtons.P_RIGHT || start.pos == FloatButtons.P_TOP ||
            start.pos == FloatButtons.P_BOTTOM) place.addView(muted("Buttons in the same place line up one after another."))
        c.addView(place)

        // On / Save / Delete
        val act = UiKit.card(this)
        val on = UiKit.switch(this, "Button is on", start.on) { v -> draft = draft?.copy(on = v) }
        InfoMode.mark(on, "fb_on")
        act.addView(on)
        val saveBtn = UiKit.button(this, "Save") {
            val b = draft ?: return@button
            val clean = b.copy(label = b.label.trim(), icon = b.icon.trim(), arg = b.arg.trim())
            FloatButtons.problem(clean)?.let { toast(it); return@button }
            val list = all()
            if (list.none { it.id == clean.id } && !FloatButtons.canAdd(list.size)) {
                toast("You already have ${FloatButtons.MAX} floating buttons. Delete one first."); return@button
            }
            save(FloatButtons.upsert(list, clean))
            toast("Saved")
            if (openedOnEditor) { finish(); return@button }
            draft = null
            build()
        }
        InfoMode.mark(saveBtn, "fb_save")
        act.addView(saveBtn)
        if (!draftIsNew) {
            val del = UiKit.button(this, "Delete this button", primary = false) { confirmDelete(start, back = true) }
            InfoMode.mark(del, "fb_delete")
            act.addView(del)
        }
        act.addView(UiKit.button(this, "Cancel", primary = false) { onBackPressedCompat() })
        c.addView(act)
    }

    private fun onBackPressedCompat() {
        if (draft != null && !openedOnEditor) { draft = null; build() } else finish()
    }
}
