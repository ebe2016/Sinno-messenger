/*
 * File: AiRuleActivity.kt
 * Purpose: The AI rule screen (A071), opened from Audience → gear → AI rule.
 * What it does: Upper box: you write a rule or a message. Lower box: the AI polishes it (your AI provider and key, as
 *               for replies; keys are never shown or logged); the gear at the top right of the lower box chooses
 *               Auto polish (default: the AI infers format and tone) or a format and tone. Receiver:
 *               - AI: Prompt (replaces your AI instructions) or Instruction (adds one rule). Saved only when you tap
 *                 Apply and confirm a summary of the change.
 *               - Customers: pick people from phone contacts (permission asked only here) or from your chats into a
 *                 pool (chips, remove one by one), save / load / rename / delete pools, and send the polished message
 *                 to the pool with the paced sender from A070 (same wait and cap, ban-risk warning, Stop).
 * Created: 2026-12-10 (A071)
 */
package tz.sinnovate.messenger

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class AiRuleActivity : Activity() {

    companion object { private const val REQ_CONTACTS = 7101 }

    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private var polishing = false
    private var loadedPool: String? = null           // id of the saved pool last loaded (Save updates it)
    private var statusLine: TextView? = null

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
        build()
    }

    override fun onDestroy() {
        main.removeCallbacks(ticker)
        super.onDestroy()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun muted(s: String) = UiKit.label(this, s, 0.85f, false, UiKit.MUTED)

    private fun watch(e: EditText, save: (String) -> Unit) = e.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { save(s?.toString() ?: "") }
    })

    private fun build() {
        val c = UiKit.screen(this, "AI rule", onGear = null, onBack = { finish() })

        // ---- Upper: your text ----
        val up = UiKit.card(this, "Your rule or message")
        InfoMode.mark(up, "ar_input")
        val input = UiKit.input(this, "Write a rule for the AI, or a message for customers", prefs.arDraft, lines = 5)
        watch(input) { prefs.arDraft = it.take(AiRule.MAX_INPUT) }
        up.addView(input)
        c.addView(up)

        // ---- Lower: AI polished, with its own gear (top right) ----
        val low = UiKit.card(this)
        InfoMode.mark(low, "ar_polished")
        val headRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        headRow.addView(UiKit.label(this, "AI polished", 1.05f, true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val g = UiKit.gear(this, "Polish options") { polishOptions() }
        InfoMode.mark(g, "ar_polish_gear")
        headRow.addView(g)
        low.addView(headRow)
        low.addView(muted(AiRule.optionLine(prefs.arPolishMode, prefs.arFormat, prefs.arTone)))
        val out = UiKit.input(this, "Tap Polish: the AI's version appears here (you can edit it)", prefs.arPolished, lines = 5)
        watch(out) { prefs.arPolished = it }
        low.addView(out)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val polishBtn = UiKit.button(this, if (polishing) "Polishing…" else "✨ Polish") { polish(input, out) }
        InfoMode.mark(polishBtn, "ar_polish")
        row.addView(polishBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, UiKit.dp(this@AiRuleActivity, 6), 0) })
        val copyBtn = UiKit.button(this, "Copy", primary = false) {
            val t = out.text.toString().ifBlank { input.text.toString() }
            if (t.isBlank()) { toast("Nothing to copy yet"); return@button }
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AI rule", t))
            toast("Copied")
        }
        InfoMode.mark(copyBtn, "ar_copy")
        row.addView(copyBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        low.addView(row)
        c.addView(low)

        // ---- Receiver ----
        val rc = UiKit.card(this, "Receiver")
        InfoMode.mark(rc, "ar_receiver")
        val recv = listOf(AiRule.TO_AI to "AI (prompt or instruction)", AiRule.TO_CUSTOMERS to "Customers (send to a pool)")
        rc.addView(UiKit.dropdown(this, recv, prefs.arReceiver) { prefs.arReceiver = it; build() })
        c.addView(rc)
        if (prefs.arReceiver == AiRule.TO_AI) aiSection(c, input, out) else customersSection(c, input, out)
        if (CustomerSender.running) main.post(ticker)
    }

    private fun textToUse(input: EditText, out: EditText): String = out.text.toString().trim().ifBlank { input.text.toString().trim() }

    private fun polish(input: EditText, out: EditText) {
        if (polishing) return
        val text = input.text.toString().trim().take(AiRule.MAX_INPUT)
        if (text.isBlank()) { toast("Write your rule or message in the upper box first"); return }
        if (prefs.apiKey(prefs.provider).isBlank() && AiClient.PROVIDERS.none { prefs.apiKey(it).isNotBlank() }) {
            toast("Add an AI key in Settings → AI first"); return
        }
        polishing = true
        build()
        val system = AiRule.polishSystem(prefs.arPolishMode, prefs.arFormat, prefs.arTone, prefs.arReceiver, prefs.arAiTarget)
        Thread {
            val result = try {
                val (_, raw) = AiClient.askWithFallback(prefs, system, listOf(AiClient.Msg("user", text)))
                Pair(AiRule.cleanOutput(AiClient.splitOfficer(raw).first), null)
            } catch (e: Exception) {
                Pair(null, AutoReplyLog.scrub(e.message ?: "AI failed"))
            }
            runOnUiThread {
                polishing = false
                if (result.first != null) {
                    prefs.arPolished = result.first!!
                    toast("Polished – check it and edit if needed")
                } else toast("Could not polish: ${result.second}")
                if (!isFinishing) build()
            }
        }.start()
    }

    private fun polishOptions() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.dp(this@AiRuleActivity, 16); setPadding(p, p, p, 0)
        }
        var mode = prefs.arPolishMode
        var format = prefs.arFormat
        var tone = prefs.arTone
        box.addView(UiKit.dropdown(this, listOf(AiRule.AUTO to "Auto polish (AI picks format and tone)",
            AiRule.MANUAL to "Choose format and tone"), mode) { mode = it })
        box.addView(muted("Format (when not Auto)"))
        box.addView(UiKit.dropdown(this, AiRule.FORMATS.map { it to AiRule.formatLabel(it) }, format) { format = it })
        box.addView(muted("Tone (when not Auto)"))
        box.addView(UiKit.dropdown(this, AiRule.TONES.map { it to AiRule.toneLabel(it) }, tone) { tone = it })
        AlertDialog.Builder(this).setTitle("Polish options").setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.arPolishMode = mode; prefs.arFormat = format; prefs.arTone = tone
                toast(AiRule.optionLine(mode, format, tone)); build()
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ---------------- Receiver: AI ----------------

    private fun aiSection(c: LinearLayout, input: EditText, out: EditText) {
        val card = UiKit.card(this, "Save to the AI")
        InfoMode.mark(card, "ar_ai_apply")
        card.addView(UiKit.dropdown(this, listOf(AiRule.AI_INSTRUCTION to "Instruction – add as one more rule",
            AiRule.AI_PROMPT to "Prompt – replace the AI instructions"), prefs.arAiTarget) { prefs.arAiTarget = it })
        card.addView(muted("Nothing changes until you tap Apply and confirm. The polished text is used (or your own text if " +
            "the lower box is empty). You can see and edit the instructions in Settings → AI."))
        card.addView(UiKit.button(this, "Apply to the AI…") {
            val text = textToUse(input, out)
            if (text.isBlank()) { toast("Write or polish the text first"); return@button }
            val target = prefs.arAiTarget
            val current = prefs.systemPrompt
            AlertDialog.Builder(this)
                .setTitle(if (target == AiRule.AI_PROMPT) "Replace the AI instructions?" else "Add this rule?")
                .setMessage(AiRule.changeSummary(current, text, target))
                .setPositiveButton(if (target == AiRule.AI_PROMPT) "Replace" else "Add rule") { _, _ ->
                    if (prefs.setSystemPromptNow(AiRule.applied(current, text, target))) toast("Saved to the AI instructions")
                    else toast("Not saved – please try again")
                }
                .setNegativeButton("Cancel", null).show()
        })
        c.addView(card)
    }

    // ---------------- Receiver: Customers (pool) ----------------

    private fun customersSection(c: LinearLayout, input: EditText, out: EditText) {
        val card = UiKit.card(this, "Pool")
        InfoMode.mark(card, "ar_pool")
        val pool = AudiencePools.current(this)
        card.addView(muted(if (pool.isEmpty()) "No one in the pool yet. Add people from your chats or phone contacts."
            else "${pool.size} in the pool. Tap ✕ to remove someone."))
        val chips = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pool.forEach { m ->
            val chip = UiKit.button(this, "${m.name} · +${m.number}   ✕", primary = false) {
                AudiencePools.setCurrent(this, AudiencePools.remove(AudiencePools.current(this), m.number)); build()
            }
            chip.contentDescription = "Remove ${m.name} from the pool"
            chips.addView(chip)
        }
        card.addView(chips)
        val fromChats = UiKit.button(this, "＋ Add from chats", primary = false) { pickFromChats() }
        InfoMode.mark(fromChats, "ar_add_chats")
        card.addView(fromChats)
        val fromContacts = UiKit.button(this, "＋ Add from phone contacts", primary = false) { openContacts() }
        InfoMode.mark(fromContacts, "ar_add_contacts")
        card.addView(fromContacts)
        if (pool.isNotEmpty()) card.addView(UiKit.button(this, "Clear the pool", primary = false) {
            AudiencePools.setCurrent(this, emptyList()); loadedPool = null; build()
        })
        val save = UiKit.button(this, "Save pool…", primary = false) { savePoolDialog(pool) }
        InfoMode.mark(save, "ar_save_pool")
        card.addView(save)
        c.addView(card)

        // saved pools
        val saved = UiKit.card(this, "Saved pools")
        InfoMode.mark(saved, "ar_saved_pools")
        val list = AudiencePools.pools(this)
        if (list.isEmpty()) saved.addView(muted("No saved pools yet."))
        list.forEach { p ->
            saved.addView(UiKit.label(this, "${p.name} (${p.members.size})", 1f, true))
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun lp() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, UiKit.dp(this@AiRuleActivity, 4), 0) }
            r.addView(UiKit.button(this, "Use", primary = false) {
                AudiencePools.setCurrent(this, p.members); loadedPool = p.id; toast("Pool \"${p.name}\" loaded"); build()
            }, lp())
            r.addView(UiKit.button(this, "Rename", primary = false) { nameDialog("Rename pool", p.name) { n -> AudiencePools.rename(this, p.id, n); build() } }, lp())
            r.addView(UiKit.button(this, "Delete", primary = false) {
                AlertDialog.Builder(this).setTitle("Delete \"${p.name}\"?").setMessage("The people stay in your chats and contacts.")
                    .setPositiveButton("Delete") { _, _ -> AudiencePools.delete(this, p.id); if (loadedPool == p.id) loadedPool = null; build() }
                    .setNegativeButton("Cancel", null).show()
            }, lp())
            saved.addView(r)
        }
        c.addView(saved)

        // send
        val sd = UiKit.card(this, "Send to the pool")
        InfoMode.mark(sd, "ar_send")
        val warn = UiKit.label(this, "⚠ Sending the same message to many chats can get a WhatsApp number restricted or banned. " +
            "Keep the pool small and send only to people who know you. The phone must stay unlocked while it sends.",
            0.85f, true, 0xFF8A5200.toInt())
        warn.setBackgroundColor(0xFFFFF4E0.toInt())
        val pad = UiKit.dp(this, 8); warn.setPadding(pad, pad, pad, pad)
        sd.addView(warn)
        sd.addView(muted("One chat at a time, ${prefs.cbDelayMin}–${prefs.cbDelayMax} s apart, at most ${prefs.cbBatchCap} people " +
            "(change these in Actions → Customer buttons → Batch pacing)."))
        sd.addView(UiKit.button(this, "Send to the pool…") { confirmSend(textToUse(input, out)) })
        val st = UiKit.label(this, CustomerSender.status.ifBlank { "Nothing is being sent." }, 0.9f, false, UiKit.MUTED)
        statusLine = st
        sd.addView(st)
        val stop = UiKit.button(this, "⏹ Stop sending", primary = false) { CustomerSender.stopNow(); main.post(ticker) }
        InfoMode.mark(stop, "ar_stop")
        sd.addView(stop)
        c.addView(sd)
    }

    private fun confirmSend(text: String) {
        if (text.isBlank()) { toast("Write or polish the message first"); return }
        val pool = AudiencePools.current(this)
        val targets = AudiencePools.batch(pool, prefs.cbBatchCap)
        if (targets.isEmpty()) { toast("Add people to the pool first"); return }
        AlertDialog.Builder(this)
            .setTitle("Send to ${targets.size} people?")
            .setMessage(text.take(600) + "\n\n— goes to ${targets.size} chats, one at a time, ${prefs.cbDelayMin}–${prefs.cbDelayMax} s apart." +
                (if (targets.size < pool.size) " ${pool.size - targets.size} people are left out (limit ${prefs.cbBatchCap})." else "") +
                "\n\nWarning: sending the same message to many chats can get your WhatsApp number restricted or banned. " +
                "Keep the phone unlocked with WhatsApp free while it runs; Stop ends it at once.")
            .setPositiveButton("Send") { _, _ ->
                val err = CustomerSender.startText(this, text, targets)
                if (err != null) toast(err) else { toast("Sending started"); main.post(ticker) }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun nameDialog(title: String, initial: String, onOk: (String) -> Unit) {
        val e = UiKit.input(this, "Pool name", initial)
        val wrap = LinearLayout(this).apply { val p = UiKit.dp(this@AiRuleActivity, 16); setPadding(p, p, p, 0); addView(e) }
        AlertDialog.Builder(this).setTitle(title).setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                val n = AudiencePools.cleanName(e.text.toString())
                if (n.isBlank()) toast("Type a name") else onOk(n)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun savePoolDialog(pool: List<AudiencePools.Member>) {
        if (pool.isEmpty()) { toast("Add people to the pool first"); return }
        val existing = loadedPool?.let { id -> AudiencePools.pools(this).firstOrNull { it.id == id } }
        nameDialog(if (existing != null) "Save pool (updates \"${existing.name}\")" else "Save pool", existing?.name ?: "") { n ->
            loadedPool = AudiencePools.savePool(this, existing?.id, n, pool)
            toast("Pool \"$n\" saved (${pool.size} people)"); build()
        }
    }

    // A multi-select list with a search box; returns the ticked people
    private fun pickList(title: String, source: (String) -> List<AudiencePools.Member>) {
        val ticked = LinkedHashMap<String, AudiencePools.Member>()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.dp(this@AiRuleActivity, 12); setPadding(p, p, p, 0)
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val count = muted("")
        fun fill(q: String) {
            list.removeAllViews()
            val rows = source(q).take(150)
            count.text = if (rows.isEmpty()) "No one found." else "${rows.size} shown · ${ticked.size} ticked"
            rows.forEach { m ->
                list.addView(CheckBox(this).apply {
                    text = "${m.name}\n+${m.number}"
                    isChecked = m.number in ticked
                    setTextColor(UiKit.INK)
                    setOnCheckedChangeListener { _, v ->
                        if (v) ticked[m.number] = m else ticked.remove(m.number)
                        count.text = "${rows.size} shown · ${ticked.size} ticked"
                    }
                })
            }
        }
        val search = UiKit.input(this, "Search by name or number", "")
        watch(search) { fill(it.trim()) }
        box.addView(search); box.addView(count)
        val scroll = ScrollView(this).apply { addView(list) }
        box.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this, 360)))
        fill("")
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("Add to pool") { _, _ ->
                val before = AudiencePools.current(this)
                val after = AudiencePools.merge(before, ticked.values.toList())
                AudiencePools.setCurrent(this, after)
                toast("${after.size - before.size} added to the pool"); build()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun pickFromChats() {
        val people = ChatStore(this).allPeople().filter { !it.group && !it.number.isNullOrBlank() }
            .mapNotNull { ch -> AudiencePools.cleanNumber(ch.number ?: "")?.let { AudiencePools.Member(ch.name, it) } }
        pickList("Add from chats") { q ->
            val d = q.filter { it.isDigit() }
            people.filter { q.isEmpty() || it.name.contains(q, true) || (d.isNotEmpty() && it.number.contains(d)) }
        }
    }

    // Contacts permission is asked only when you use this button; without it, chats still work
    private fun openContacts() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) { pickFromContacts(); return }
        requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CONTACTS) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) pickFromContacts()
        else toast("Contacts not allowed – you can still add people from your chats (or allow Contacts in App info → Permissions)")
    }

    private fun contacts(q: String): List<AudiencePools.Member> = try {
        val nameCol = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        val numCol = ContactsContract.CommonDataKinds.Phone.NUMBER
        val sel = if (q.isBlank()) null else "$nameCol LIKE ? OR $numCol LIKE ?"
        val args = if (q.isBlank()) null else arrayOf("%$q%", "%$q%")
        val out = ArrayList<AudiencePools.Member>()
        contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(nameCol, numCol), sel, args,
            "$nameCol ASC")?.use { cur ->
            while (cur.moveToNext() && out.size < 400) {
                val n = AudiencePools.cleanNumber(cur.getString(1) ?: "") ?: continue
                if (out.none { AudiencePools.sameNumber(it.number, n) }) out.add(AudiencePools.Member(cur.getString(0) ?: "+$n", n))
            }
        }
        out
    } catch (_: SecurityException) { emptyList() } catch (_: Exception) { emptyList() }

    private fun pickFromContacts() = pickList("Add from phone contacts") { q -> contacts(q) }
}
