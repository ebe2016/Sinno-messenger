/*
 * File: CustomerButtonsActivity.kt
 * Purpose: The Customer buttons screen (A070), opened from Actions: the admin side of the customer quick-action
 *          buttons. Separate from the operator "Quick actions" (qa_* settings), which are unchanged.
 * What it does: Turns answering on or off (off by default), the first-contact menu (off by default), ticks which of
 *               the 8 buttons are available and the default sets for new and existing customers, edits the English
 *               menu text and the payment / portal link templates, sends a button to one chat or a paced batch of
 *               selected customers (30–90 s apart, at most 30, both editable, with a ban-risk warning), sets a
 *               per-customer set of buttons, and lists the registrations made in chat with the NIDA / passport number
 *               masked and the SVT match status an officer sets.
 * Created: 2026-12-10 (A070)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class CustomerButtonsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var store: ChatStore
    private val main = Handler(Looper.getMainLooper())
    private val picked = LinkedHashSet<String>()           // chat keys ticked for sending
    private var sendButton = CustomerButtons.MENU
    private var query = ""
    private var statusLine: TextView? = null
    private var listBox: LinearLayout? = null

    private val ticker = object : Runnable {
        override fun run() {
            statusLine?.text = CustomerSender.status.ifBlank { "Nothing is being sent." }
            if (CustomerSender.running) main.postDelayed(this, 1500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TextScale.bind(this) { if (!isFinishing) try { build() } catch (_: Exception) { } }
        prefs = Prefs(this)
        store = ChatStore(this)
        build()
    }

    override fun onDestroy() {
        main.removeCallbacks(ticker)
        super.onDestroy()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun muted(s: String) = UiKit.label(this, s, 0.85f, false, UiKit.MUTED)

    private fun build() {
        val c = UiKit.screen(this, "Customer buttons", onGear = null, onBack = { finish() })

        // ---- On / off ----
        val top = UiKit.card(this, "Customer buttons")
        top.addView(muted("Buttons your customers can use by replying with a number or a word, for example 1 for List of courses. " +
            "SINNOGRAM sends them as a numbered text menu and answers the number. Separate from your own Quick actions."))
        val on = UiKit.switch(this, "Answer customer buttons (menu numbers and keywords)", prefs.cbOn) { v ->
            prefs.cbOn = v
            toast(if (v) "Customer buttons on" else "Customer buttons off: the AI answers as before")
        }
        InfoMode.mark(on, "cb_on")
        top.addView(on)
        val auto = UiKit.switch(this, "Send the menu to a new customer's first message", prefs.cbAutoMenu) { v -> prefs.cbAutoMenu = v }
        InfoMode.mark(auto, "cb_auto_menu")
        top.addView(auto)
        top.addView(muted("A number counts as a menu choice only within ${prefs.cbWindowMin} minutes of a menu or list sent to that chat. " +
            "Keywords: MENU, COURSES, SESSIONS, CONTENT, PAY, REGISTER, LOGIN, OFFICER (also in Swahili, e.g. KOZI, RATIBA, LIPA, JISAJILI, AFISA)."))
        c.addView(top)

        // ---- Buttons and default sets ----
        val sets = UiKit.card(this, "Buttons")
        InfoMode.mark(sets, "cb_available")
        sets.addView(UiKit.label(this, "Available buttons", 0.95f, true))
        ticks(sets, { prefs.cbAvailable }, { prefs.cbAvailable = it })
        val defaults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        InfoMode.mark(defaults, "cb_sets")
        defaults.addView(UiKit.label(this, "New customers get", 0.95f, true))
        ticks(defaults, { prefs.cbSetNew }, { prefs.cbSetNew = it })
        defaults.addView(UiKit.label(this, "Existing customers get", 0.95f, true))
        ticks(defaults, { prefs.cbSetExisting }, { prefs.cbSetExisting = it })
        defaults.addView(muted("A customer is \"new\" when their first message arrived after this update; everyone before is existing. " +
            "A customer's own set (Buttons… next to their name below) wins over these. Login is only offered to registered customers " +
            "marked Matched."))
        sets.addView(defaults)
        c.addView(sets)

        // ---- Menu text ----
        val mt = UiKit.card(this, "Menu text (English)")
        InfoMode.mark(mt, "cb_menu_text")
        val head = UiKit.input(this, "First line", prefs.cbMenuHeader, lines = 2)
        val foot = UiKit.input(this, "Last line", prefs.cbMenuFooter, lines = 2)
        val preview = UiKit.label(this, "", 0.9f, false, UiKit.INK)
        fun refreshPreview() {
            val items = CustomerButtons.menuItems(CustomerButtons.setFor(CustomerButtons.SEG_NEW, null,
                CustomerButtons.parseList(prefs.cbSetNew), CustomerButtons.parseList(prefs.cbSetExisting),
                CustomerButtons.parseList(prefs.cbAvailable)), false)
            preview.text = "Preview (new customer):\n" + CustomerButtons.menuText(head.text.toString(), items, foot.text.toString())
        }
        val w = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) { refreshPreview() }
        }
        head.addTextChangedListener(w); foot.addTextChangedListener(w)
        mt.addView(muted("First line")); mt.addView(head)
        mt.addView(muted("Last line")); mt.addView(foot)
        refreshPreview()
        mt.addView(preview)
        mt.addView(UiKit.button(this, "Save menu text") {
            prefs.cbMenuHeader = head.text.toString().trim().ifBlank { CustomerButtons.DEFAULT_HEADER }
            prefs.cbMenuFooter = foot.text.toString().trim()
            toast("Menu text saved")
        })
        mt.addView(UiKit.button(this, "Back to the default text", primary = false) {
            head.setText(CustomerButtons.DEFAULT_HEADER); foot.setText(CustomerButtons.DEFAULT_FOOTER)
        })
        c.addView(mt)

        // ---- Links ----
        val lk = UiKit.card(this, "Payment and login links")
        InfoMode.mark(lk, "cb_links")
        lk.addView(muted("How to pay: the customer picks a course, then gets this link straight away (no extra confirmation). " +
            "{course} and {phone} are filled in. Empty = the course page on svt.ac.tz. SINNOGRAM never asks for a PIN or password."))
        val pay = UiKit.input(this, "https://…/pay?course={course}&phone={phone}", prefs.cbPayTemplate)
        lk.addView(pay)
        lk.addView(muted("Login: your portal link; {svt_id} is the SVT id you enter for a matched registration below. " +
            "Sent only to registered customers marked Matched. Empty = Login is not offered."))
        val login = UiKit.input(this, "https://…/portal/{svt_id}", prefs.cbLoginTemplate)
        lk.addView(login)
        lk.addView(UiKit.button(this, "Save links") {
            val p = pay.text.toString().trim(); val l = login.text.toString().trim()
            if ((p.isNotEmpty() && !p.startsWith("https://")) || (l.isNotEmpty() && !l.startsWith("https://"))) {
                toast("Links must start with https://"); return@button
            }
            prefs.cbPayTemplate = p; prefs.cbLoginTemplate = l
            toast("Links saved")
        })
        c.addView(lk)

        // ---- Send ----
        val sd = UiKit.card(this, "Send to customers")
        InfoMode.mark(sd, "cb_send")
        sd.addView(muted("Pick a button, tick customers, then Send. SINNOGRAM opens each chat in WhatsApp and taps Send, one chat at a time. " +
            "How to pay, Register and Login go to one chat only; a batch never carries a payment or login link."))
        val opts = CustomerButtons.ALL.filter { it in CustomerButtons.ONE_CHAT_OK }.map { it to CustomerButtons.label(it) }
        sd.addView(UiKit.dropdown(this, opts, sendButton) { sendButton = it })
        sd.addView(UiKit.searchBox(this, "Search customers by name or number", query) { q -> query = q; fillList() })
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listBox = box
        sd.addView(box)
        fillList()
        sd.addView(UiKit.button(this, "Clear ticks", primary = false) { picked.clear(); fillList() })
        val warn = UiKit.label(this, "⚠ Sending the same message to many chats can get a WhatsApp number restricted or banned. " +
            "Keep batches small, send only to people who wrote to you, and keep the wait between chats.", 0.85f, true, 0xFF8A5200.toInt())
        warn.setBackgroundColor(0xFFFFF4E0.toInt())
        val pad = UiKit.dp(this, 8); warn.setPadding(pad, pad, pad, pad)
        sd.addView(warn)
        sd.addView(UiKit.button(this, "Send") { confirmSend() })
        val st = UiKit.label(this, CustomerSender.status.ifBlank { "Nothing is being sent." }, 0.9f, false, UiKit.MUTED)
        statusLine = st
        sd.addView(st)
        sd.addView(UiKit.button(this, "⏹ Stop sending", primary = false) { CustomerSender.stopNow(); main.post(ticker) })
        c.addView(sd)
        if (CustomerSender.running) main.post(ticker)

        // ---- Pacing ----
        val pc = UiKit.card(this, "Batch pacing")
        InfoMode.mark(pc, "cb_pacing")
        val dMin = UiKit.input(this, "Shortest wait (seconds)", prefs.cbDelayMin.toString(), number = true)
        val dMax = UiKit.input(this, "Longest wait (seconds)", prefs.cbDelayMax.toString(), number = true)
        val cap = UiKit.input(this, "Most chats per batch", prefs.cbBatchCap.toString(), number = true)
        pc.addView(muted("Random wait between two chats (seconds): shortest")); pc.addView(dMin)
        pc.addView(muted("longest")); pc.addView(dMax)
        pc.addView(muted("Most chats in one batch (extra ticks are left out)")); pc.addView(cap)
        pc.addView(UiKit.button(this, "Save pacing") {
            val a = CustomerButtons.clampDelay(dMin.text.toString().toIntOrNull() ?: CustomerButtons.DELAY_MIN_DEFAULT)
            val b = CustomerButtons.clampDelay(dMax.text.toString().toIntOrNull() ?: CustomerButtons.DELAY_MAX_DEFAULT)
            prefs.cbDelayMin = minOf(a, b); prefs.cbDelayMax = maxOf(a, b)
            prefs.cbBatchCap = CustomerButtons.clampCap(cap.text.toString().toIntOrNull() ?: CustomerButtons.CAP_DEFAULT)
            toast("Saved: ${prefs.cbDelayMin}–${prefs.cbDelayMax} s, at most ${prefs.cbBatchCap} chats")
            build()
        })
        c.addView(pc)

        // ---- Registrations ----
        val rg = UiKit.card(this, "Registrations")
        InfoMode.mark(rg, "cb_registrations")
        rg.addView(muted("Made in chat with the Register button. Kept only on this phone and left out of backups. " +
            "NIDA / passport numbers are masked here and never sent back in WhatsApp. Set the SVT match after checking SVT yourself."))
        val regs = CustomerFlow.registrations(this)
        if (regs.isEmpty()) rg.addView(UiKit.label(this, "No registrations yet.", 0.9f, false, UiKit.MUTED))
        regs.forEach { r -> rg.addView(regRow(r)) }
        val hook = UiKit.switch(this, "Send registrations to an SVT matching service (not available yet)", prefs.cbSvtHookOn) { }
        hook.isEnabled = false
        InfoMode.mark(hook, "cb_svt_hook")
        rg.addView(hook)
        rg.addView(muted("No SVT connection exists yet, so nothing is sent to SVT; matching is done by an officer."))
        c.addView(rg)
    }

    // Tick boxes for the 8 buttons, saved as soon as they change
    private fun ticks(parent: LinearLayout, get: () -> String, save: (String) -> Unit) {
        CustomerButtons.ALL.forEach { id ->
            val cb = CheckBox(this).apply {
                text = CustomerButtons.label(id)
                isChecked = id in CustomerButtons.parseList(get())
                setTextColor(UiKit.INK)
                minHeight = UiKit.dp(this@CustomerButtonsActivity, 44)
                setOnCheckedChangeListener { _, v ->
                    val now = CustomerButtons.parseList(get()).toMutableSet()
                    if (v) now.add(id) else now.remove(id)
                    save(CustomerButtons.toCsv(now))
                }
            }
            parent.addView(cb)
        }
    }

    private fun fillList() {
        val box = listBox ?: return
        box.removeAllViews()
        val q = query.trim().lowercase()
        val people = store.allPeople().filter { !it.number.isNullOrBlank() }
            .filter { q.isEmpty() || it.name.lowercase().contains(q) || (it.number ?: "").contains(q.filter { ch -> ch.isDigit() }.ifEmpty { "\u0000" }) }
            .take(60)
        if (people.isEmpty()) { box.addView(muted("No customers with a phone number found.")); return }
        box.addView(muted("${picked.size} ticked · showing ${people.size}"))
        people.forEach { p ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val own = prefs.cbOverrideFor(p.key) != null
            val seg = if (p.segment == CustomerButtons.SEG_NEW) "New" else "Existing"
            val cb = CheckBox(this).apply {
                text = "${p.name} · $seg" + (if (own) " · own buttons" else "")
                isChecked = p.key in picked
                setTextColor(UiKit.INK)
                minHeight = UiKit.dp(this@CustomerButtonsActivity, 44)
                setOnCheckedChangeListener { _, v -> if (v) picked.add(p.key) else picked.remove(p.key) }
            }
            row.addView(cb, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val ob = UiKit.button(this, "Buttons…", primary = false) { overrideDialog(p) }
            ob.contentDescription = "Buttons for ${p.name}"
            InfoMode.mark(ob, "cb_override")
            row.addView(ob, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            box.addView(row)
        }
    }

    // Per-customer set of buttons (wins over the default set)
    private fun overrideDialog(p: ChatStore.Chat) {
        val cur = prefs.cbOverrideFor(p.key) ?: CustomerFlow.buttonsFor(this, prefs, p)
        val ids = CustomerButtons.ALL
        val checked = BooleanArray(ids.size) { ids[it] in cur }
        AlertDialog.Builder(this)
            .setTitle("Buttons for ${p.name}")
            .setMultiChoiceItems(ids.map { CustomerButtons.label(it) }.toTypedArray(), checked) { _, i, v -> checked[i] = v }
            .setPositiveButton("Save") { _, _ ->
                prefs.cbSetOverride(p.key, ids.filterIndexed { i, _ -> checked[i] }); toast("Saved for ${p.name}"); fillList()
            }
            .setNeutralButton("Use the default set") { _, _ -> prefs.cbSetOverride(p.key, null); toast("${p.name} uses the default set"); fillList() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmSend() {
        val keys = picked.toList()
        if (keys.size <= 1) { start(keys); return }
        if (!CustomerButtons.batchAllowed(sendButton)) {
            toast("${CustomerButtons.label(sendButton)} can only be sent to one chat at a time."); return
        }
        val n = CustomerButtons.batchTargets(keys, prefs.cbBatchCap).size
        AlertDialog.Builder(this)
            .setTitle("Send to $n customers?")
            .setMessage("\"${CustomerButtons.label(sendButton)}\" goes to $n chats, one at a time, ${prefs.cbDelayMin}–${prefs.cbDelayMax} s apart." +
                (if (n < keys.size) " ${keys.size - n} ticked customers are left out (limit ${prefs.cbBatchCap})." else "") +
                "\n\nWarning: sending the same message to many chats can get your WhatsApp number restricted or banned. " +
                "Keep your phone unlocked with WhatsApp free while it runs; Stop ends it at once.")
            .setPositiveButton("Send") { _, _ -> start(keys) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun start(keys: List<String>) {
        val err = CustomerSender.start(this, sendButton, keys)
        if (err != null) { toast(err); return }
        toast("Sending started")
        main.post(ticker)
    }

    private fun regRow(r: CustomerFlow.Registration): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, UiKit.dp(this@CustomerButtonsActivity, 8), 0, UiKit.dp(this@CustomerButtonsActivity, 8)) }
        box.addView(UiKit.label(this, r.name, 1f, true))
        box.addView(muted("${r.course}\n${r.phone} · ${r.email}\n" +
            (if (r.idType == "nida") "NIDA " else "Passport ") + CustomerButtons.maskId(r.idNumber) +
            " · " + SleepSchedule.dateTime(r.at, prefs)))
        val opts = CustomerButtons.MATCH_STATUSES.map { it to CustomerButtons.matchLabel(it) }
        var status = r.matchStatus
        box.addView(UiKit.dropdown(this, opts, status) { status = it })
        val svt = UiKit.input(this, "SVT id (for the Login link)", r.svtId)
        box.addView(svt)
        box.addView(UiKit.button(this, "Save match", primary = false) {
            CustomerFlow.setMatch(this, r.key, status, svt.text.toString())
            toast("Saved: ${CustomerButtons.matchLabel(status)}")
        })
        box.addView(UiKit.divider(this))
        return box
    }
}
