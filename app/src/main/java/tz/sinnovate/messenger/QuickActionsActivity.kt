/*
 * File: QuickActionsActivity.kt
 * Purpose: The ⚙ editor of the Quick actions menu (A074).
 * What it does: Lists the menu rows in their order: the built-in ones (Reply with SINNO, Send course link,
 *               Create post, Select & Sender, More actions, Floating buttons) and the action buttons you added.
 *               Each row: an On switch (show / hide), ▲ ▼ to move it; your own rows also have Edit and Delete
 *               (asks first). "＋ Add an action" makes a new row of the same kinds as the floating buttons, with its
 *               own send mode. "Restore the original list" (asks first) brings back the menu as it came.
 *               "Close" always stays at the bottom of the menu. Changes show the next time the menu opens.
 *               Reply with SINNO and Send course link also follow their existing switches in Quick actions settings.
 * Created: 2026-12-11 (A074)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import java.util.UUID

class QuickActionsActivity : Activity() {

    companion object {
        fun open(ctx: Context) {
            val i = Intent(ctx, QuickActionsActivity::class.java)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (_: Exception) { }
        }
    }

    private lateinit var prefs: Prefs
    private var draft: QuickActionsConfig.Row? = null
    private var draftIsNew = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        TextScale.bind(this) { if (!isFinishing) try { build() } catch (_: Exception) { } }
        build()
    }

    private fun rows() = QuickActionsConfig.parse(prefs.qaRows)
    private fun save(r: List<QuickActionsConfig.Row>) { prefs.qaRows = QuickActionsConfig.toJson(r) }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun muted(s: String) = UiKit.label(this, s, 0.85f, false, UiKit.MUTED)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (InfoMode.consumeBack()) return
        if (draft != null) { draft = null; build(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun build() { val d = draft; if (d == null) buildList() else buildEditor(d) }

    // [P001] The rows in menu order
    private fun buildList() {
        val c = UiKit.screen(this, "Quick actions menu", onGear = null, onBack = { finish() }, showGear = false)
        val intro = UiKit.card(this)
        InfoMode.mark(intro, "qa_gear")
        intro.addView(UiKit.label(this, "Choose which rows the Quick actions menu shows and in what order, and add your own " +
            "action buttons. \"Close\" always stays at the bottom."))
        c.addView(intro)
        val list = rows()
        list.forEachIndexed { i, r ->
            val title = if (r.custom) "${r.icon} ${r.label}".trim() else QuickActionsConfig.builtinLabel(r.id)
            val card = UiKit.card(this, title)
            InfoMode.mark(card, if (r.custom) "qa_custom" else "qa_builtin")
            val sw = UiKit.switch(this, if (r.on) "Shown" else "Hidden", r.on) { on ->
                save(QuickActionsConfig.upsert(rows(), r.copy(on = on))); build()
            }
            InfoMode.mark(sw, "qa_on")
            card.addView(sw)
            if (r.custom) card.addView(muted(QuickActionsConfig.customSub(r)))
            else if ((r.id == QuickActionsConfig.REPLY || r.id == QuickActionsConfig.COURSE) && !prefs.quickAction(r.id))
                card.addView(muted("Also switched off in Quick actions settings, so it stays hidden."))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun cell(label: String, primary: Boolean, help: String, act: () -> Unit) {
                val b = UiKit.button(this, label, primary) { act() }
                InfoMode.mark(b, help)
                row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, UiKit.dp(this@QuickActionsActivity, 4), 0) })
            }
            if (r.custom) cell("Edit", true, "qa_edit") { draft = r; draftIsNew = false; build() }
            if (i > 0) cell("▲", false, "qa_order") { save(QuickActionsConfig.move(rows(), r.id, -1)); build() }
            if (i < list.size - 1) cell("▼", false, "qa_order") { save(QuickActionsConfig.move(rows(), r.id, 1)); build() }
            if (r.custom) cell("Delete", false, "qa_delete") {
                AlertDialog.Builder(this).setTitle("Delete “${r.label}”?")
                    .setMessage("It will be removed from the Quick actions menu. You can add it again.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ -> save(QuickActionsConfig.remove(rows(), r.id)); build() }
                    .show()
            }
            if (row.childCount > 0) card.addView(row)
            c.addView(card)
        }
        c.addView(UiKit.card(this, "Close").apply { addView(muted("Always the last row of the menu.")) })

        val add = UiKit.button(this, if (QuickActionsConfig.canAddCustom(list)) "＋  Add an action"
            else "Limit reached (${QuickActionsConfig.MAX_CUSTOM} added actions)") {
            draft = QuickActionsConfig.newCustom("qa" + UUID.randomUUID().toString().take(8))
            draftIsNew = true
            build()
        }
        add.isEnabled = QuickActionsConfig.canAddCustom(list)
        InfoMode.mark(add, "qa_add")
        c.addView(add)
        val restore = UiKit.button(this, "Restore the original list", primary = false) {
            AlertDialog.Builder(this).setTitle("Restore the original Quick actions menu?")
                .setMessage("Your added actions are deleted and every built-in row is shown again, in the original order.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Restore") { _, _ -> prefs.qaRows = ""; toast("Original list restored"); build() }
                .show()
        }
        InfoMode.mark(restore, "qa_restore")
        c.addView(restore)
    }

    private fun watch(e: EditText, set: (String) -> Unit) = e.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { set(s?.toString() ?: "") }
    })

    // [P002] One added action: what it does, its send mode, name and icon
    private fun buildEditor(start: QuickActionsConfig.Row) {
        val c = UiKit.screen(this, if (draftIsNew) "New action" else "Edit action", onGear = null,
            onBack = { draft = null; build() }, showGear = false)
        val what = UiKit.card(this, "What the action does")
        InfoMode.mark(what, "fb_action")
        what.addView(UiKit.dropdown(this, FloatButtons.ACTIONS.map { it to FloatButtons.actionLabel(it) }, start.action) { a ->
            val cur = draft ?: return@dropdown
            val arg = if (a == FloatButtons.A_CUSTOMER) CustomerButtons.MENU else if (a == cur.action) cur.arg else ""
            val autoLabel = cur.label == FloatButtons.defaultLabel(cur.action, cur.arg)
            val autoIcon = cur.icon == FloatButtons.defaultIcon(cur.action, cur.arg)
            draft = cur.copy(action = a, arg = arg,
                label = if (autoLabel) FloatButtons.defaultLabel(a, arg) else cur.label,
                icon = if (autoIcon) FloatButtons.defaultIcon(a, arg) else cur.icon)
            build()
        })
        if (start.action == FloatButtons.A_CUSTOMER) {
            what.addView(UiKit.dropdown(this, CustomerButtons.ALL.map { it to CustomerButtons.label(it) },
                start.arg.ifBlank { CustomerButtons.MENU }) { id ->
                val cur = draft ?: return@dropdown
                val autoLabel = cur.label == FloatButtons.defaultLabel(cur.action, cur.arg)
                draft = cur.copy(arg = id, label = if (autoLabel) FloatButtons.defaultLabel(cur.action, id) else cur.label,
                    icon = FloatButtons.defaultIcon(cur.action, id))
                build()
            })
        }
        if (start.action == FloatButtons.A_TEXT) {
            val t = UiKit.input(this, "The text this action writes into the chat", start.arg, lines = 4)
            watch(t) { v -> draft = draft?.copy(arg = v) }
            what.addView(t)
        }
        c.addView(what)
        if (FloatButtons.writesText(start.action)) {
            val sm = UiKit.card(this, "When tapped")
            InfoMode.mark(sm, "fb_send")
            sm.addView(UiKit.dropdown(this, FloatButtons.SEND_MODES.map { it to FloatButtons.sendLabel(it) }, start.send) { s ->
                draft = draft?.copy(send = s)
            })
            c.addView(sm)
        }
        val look = UiKit.card(this, "Name and icon")
        val name = UiKit.input(this, "Name shown in the menu", start.label)
        watch(name) { v -> draft = draft?.copy(label = v.take(40)) }
        look.addView(name)
        val icon = UiKit.input(this, "Icon (one emoji, optional)", start.icon)
        watch(icon) { v -> draft = draft?.copy(icon = v.trim().take(4)) }
        look.addView(icon)
        c.addView(look)
        val act = UiKit.card(this)
        act.addView(UiKit.button(this, "Save") {
            val r = draft ?: return@button
            val clean = r.copy(label = r.label.trim(), arg = r.arg.trim())
            QuickActionsConfig.problem(clean)?.let { toast(it); return@button }
            val list = rows()
            if (list.none { it.id == clean.id } && !QuickActionsConfig.canAddCustom(list)) {
                toast("You already added ${QuickActionsConfig.MAX_CUSTOM} actions"); return@button
            }
            save(QuickActionsConfig.upsert(list, clean))
            toast("Saved")
            draft = null
            build()
        })
        act.addView(UiKit.button(this, "Cancel", primary = false) { draft = null; build() })
        c.addView(act)
    }
}
