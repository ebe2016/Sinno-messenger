/*
 * File: FeatureRequestActivity.kt
 * Purpose: The "Suggest a feature" screen (A074).
 * What it does: Describe a new feature for SINNOGRAM by typing, by voice (Android speech typing, English or
 *               Kiswahili) or by handwriting (written on a pad and turned into text on the phone, which you correct
 *               before adding). Attach a screenshot: the one taken by a shake, a phone screenshot offered in a
 *               notification, or any picture you choose; you can remove it. "Send to the Google Sheet" saves the
 *               request on the phone and adds a row (with the screenshot in Drive) to the "11 Feature requests" tab;
 *               "Share…" hands the text and screenshot to any app. "My requests" lists the last 50 with their state
 *               (sent / not sent – Retry), Share and Delete (asks first).
 *               Opened from Settings → Suggest a feature, a shake, or the screenshot notification.
 * Created: 2026-12-11 (A074)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FeatureRequestActivity : Activity() {

    companion object {
        private const val EX_ID = "fr_id"
        private const val EX_SHOT = "fr_shot"
        private const val EX_URI = "fr_uri"
        private const val EX_NOTE = "fr_note"
        private const val REQ_SPEAK = 7411
        private const val REQ_PICK = 7412
        @Volatile var isOpen = false

        fun intentWith(ctx: Context, id: String, shotName: String?, uri: String?, note: String): Intent =
            Intent(ctx, FeatureRequestActivity::class.java)
                .putExtra(EX_ID, id).putExtra(EX_SHOT, shotName ?: "").putExtra(EX_URI, uri ?: "").putExtra(EX_NOTE, note)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        fun openWith(ctx: Context, id: String, shotName: String?, uri: String?, note: String) {
            try { ctx.startActivity(intentWith(ctx, id, shotName, uri, note)) } catch (_: Exception) { }
        }

        fun open(ctx: Context) {
            val i = Intent(ctx, FeatureRequestActivity::class.java)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (_: Exception) { }
        }
    }

    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())

    // the request being written
    private var id = FeatureRequests.newId()
    private var text = ""
    private val methods = mutableSetOf<String>()
    private var shot: String? = null
    private var note = ""
    private var showPad = false
    private var padText = ""
    private var padNote = ""
    private var showList = false
    private var sending = false
    private var pad: HandwritingPad? = null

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

    override fun onResume() { super.onResume(); isOpen = true }
    override fun onPause() { isOpen = false; super.onPause() }

    // [P001] A shake or the screenshot notification brings a screenshot with it
    private fun readIntent(i: Intent) {
        val newId = i.getStringExtra(EX_ID)
        if (newId.isNullOrBlank()) return
        if (text.isBlank()) { id = newId; methods.clear() }
        i.getStringExtra(EX_SHOT)?.takeIf { it.isNotBlank() }?.let { shot = it }
        note = i.getStringExtra(EX_NOTE) ?: ""
        val uri = i.getStringExtra(EX_URI)?.takeIf { it.isNotBlank() }
        if (uri != null) attachUri(Uri.parse(uri))
    }

    private fun attachUri(uri: Uri) {
        note = "Attaching the picture…"
        Thread {
            val bytes = try { contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (_: Exception) { null }
            val name = bytes?.let { FeatureRequests.keepShot(this, id, it) }
            main.post {
                if (name != null) { shot = name; note = "" } else note = "That picture could not be attached."
                if (!isFinishing) build()
            }
        }.start()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun muted(s: String) = UiKit.label(this, s, 0.85f, false, UiKit.MUTED)

    private fun watch(e: EditText, set: (String) -> Unit) = e.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { set(s?.toString() ?: "") }
    })

    private fun row(vararg views: android.view.View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { v ->
            addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, UiKit.dp(this@FeatureRequestActivity, 4), 0) })
        }
    }

    private fun build() {
        val c = UiKit.screen(this, "Suggest a feature", onGear = null, onBack = { finish() }, showGear = false)

        // ---- describe it ----
        val desc = UiKit.card(this, "Describe the feature", "💡")
        InfoMode.mark(desc, "fr_text")
        desc.addView(muted("What should SINNOGRAM do, where, and why? Type it, speak it or write it by hand."))
        val input = UiKit.input(this, "For example: in the Inbox, a button to send the price list…", text, lines = 6)
        watch(input) { v ->
            if (v != text && v.isNotBlank()) methods.add(FeatureRequests.M_TYPED)   // only your own typing fires this
            text = v
        }
        desc.addView(input)
        val lang = UiKit.dropdown(this, listOf("en" to "Language: English", "sw" to "Lugha: Kiswahili"), prefs.frLang) {
            prefs.frLang = it
        }
        InfoMode.mark(lang, "fr_lang")
        desc.addView(lang)
        val speak = UiKit.button(this, "🎤  Speak", primary = false) { speak() }
        InfoMode.mark(speak, "fr_voice")
        val hand = UiKit.button(this, if (showPad) "✍  Hide pad" else "✍  Write by hand", primary = false) {
            showPad = !showPad; build()
        }
        InfoMode.mark(hand, "fr_hand")
        desc.addView(row(speak, hand))
        c.addView(desc)

        // ---- handwriting pad ----
        if (showPad) {
            val hw = UiKit.card(this, "Write by hand")
            InfoMode.mark(hw, "fr_hand")
            val p = pad ?: HandwritingPad(this).also { pad = it }
            (p.parent as? android.view.ViewGroup)?.removeView(p)
            hw.addView(p, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this, 220)))
            val undo = UiKit.button(this, "Undo", primary = false) { p.undo() }
            val clear = UiKit.button(this, "Clear", primary = false) { p.clear(); padText = ""; padNote = ""; build() }
            val read = UiKit.button(this, "Turn into text") {
                padNote = "Reading your writing…"; build()
                HandwritingText.recognize(p.strokes.map { it.toList() }, prefs.frLang) { t, msg ->
                    if (t != null) padText = t
                    padNote = msg
                    if (!isFinishing) build()
                }
            }
            hw.addView(row(undo, clear, read))
            if (padNote.isNotBlank()) hw.addView(muted(padNote))
            if (padText.isNotBlank()) {
                val got = UiKit.input(this, "Correct the text if needed", padText, lines = 3)
                watch(got) { v -> padText = v }
                hw.addView(got)
                hw.addView(UiKit.button(this, "Add to the request") {
                    text = (text.trimEnd() + (if (text.isBlank()) "" else "\n") + padText.trim()).trim()
                    methods.add(FeatureRequests.M_HAND)
                    padText = ""; padNote = "Added."; p.clear()
                    build()
                })
            }
            c.addView(hw)
        }

        // ---- screenshot ----
        val sc = UiKit.card(this, "Screenshot", "🖼")
        InfoMode.mark(sc, "fr_shot")
        if (note.isNotBlank()) sc.addView(UiKit.label(this, note, 0.85f, true, UiKit.MUTED))
        val f = shot?.let { File(FeatureRequests.shotsDir(this), it) }?.takeIf { it.exists() }
        if (f != null) {
            val bmp = try {
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 3 })
            } catch (_: Exception) { null }
            if (bmp != null) sc.addView(ImageView(this).apply {
                setImageBitmap(bmp); adjustViewBounds = true
                contentDescription = "Attached screenshot"
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this, 320)))
            sc.addView(row(
                UiKit.button(this, "Replace", primary = false) { pick() },
                UiKit.button(this, "Remove", primary = false) { f.delete(); shot = null; note = ""; build() }))
        } else {
            sc.addView(muted("No screenshot. Shake the phone on the screen you mean (turn it on in Settings), or attach a picture."))
            val add = UiKit.button(this, "Attach a picture", primary = false) { pick() }
            InfoMode.mark(add, "fr_shot")
            sc.addView(add)
        }
        c.addView(sc)

        // ---- send ----
        val act = UiKit.card(this)
        val send = UiKit.button(this, if (sending) "Sending…" else "Send to the Google Sheet") { if (!sending) submit(share = false) }
        send.isEnabled = !sending
        InfoMode.mark(send, "fr_send")
        val share = UiKit.button(this, "Share…", primary = false) { submit(share = true) }
        InfoMode.mark(share, "fr_share")
        act.addView(send)
        act.addView(share)
        if (!FeatureRequests.receiverReady()) act.addView(muted("The Google Sheet link is not set in this version; requests are kept on the phone and can be shared."))
        c.addView(act)

        // ---- my requests ----
        val list = FeatureRequests.all(this).sortedByDescending { it.at }
        val toggle = UiKit.button(this, (if (showList) "▾" else "▸") + "  My requests (${list.size})", primary = false) {
            showList = !showList; build()
        }
        InfoMode.mark(toggle, "fr_list")
        c.addView(toggle)
        if (showList) list.forEach { r -> c.addView(requestCard(r)) }
    }

    private fun requestCard(r: FeatureRequests.Req): LinearLayout {
        val when_ = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(r.at))
        val card = UiKit.card(this, when_ + " · " + FeatureRequests.methodLabel(r.methods))
        card.addView(UiKit.label(this, r.text.take(400) + if (r.text.length > 400) "…" else ""))
        val state = when (r.state) {
            FeatureRequests.S_SENT -> "✓ In the Google Sheet"
            FeatureRequests.S_FAILED -> "Not sent: " + r.error
            else -> "Kept on the phone only"
        } + if (r.shot.isNotBlank()) " · with screenshot" else ""
        card.addView(UiKit.label(this, state, 0.85f, r.state == FeatureRequests.S_FAILED,
            if (r.state == FeatureRequests.S_FAILED) UiKit.RED else UiKit.MUTED))
        val btns = mutableListOf<android.view.View>()
        if (r.state != FeatureRequests.S_SENT) btns.add(UiKit.button(this, "Retry") { sendInBackground(r) })
        btns.add(UiKit.button(this, "Share", primary = false) { shareReq(r) })
        btns.add(UiKit.button(this, "Delete", primary = false) {
            AlertDialog.Builder(this).setTitle("Delete this request from the phone?")
                .setMessage(if (r.state == FeatureRequests.S_SENT) "The row in the Google Sheet stays." else "It was not sent, so it will be gone.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ -> FeatureRequests.delete(this, r.id); build() }
                .show()
        })
        card.addView(row(*btns.toTypedArray()))
        return card
    }

    // [P002] Save, then send to the sheet or share
    private fun submit(share: Boolean) {
        val t = FeatureRequests.clean(text)
        if (t.length < 5) { toast("Describe the feature first"); return }
        val r = FeatureRequests.Req(id, System.currentTimeMillis(), t, methods.toSet().ifEmpty { setOf(FeatureRequests.M_TYPED) }, shot ?: "")
        FeatureRequests.save(this, r)
        // a fresh, empty request for next time
        id = FeatureRequests.newId(); text = ""; methods.clear(); shot = null; note = ""; padText = ""; padNote = ""
        showList = true
        if (share) { shareReq(r); build() } else sendInBackground(r)
    }

    private fun sendInBackground(r: FeatureRequests.Req) {
        sending = true; build()
        Thread {
            val done = FeatureRequests.sendAndStore(this, r)
            main.post {
                sending = false
                toast(if (done.state == FeatureRequests.S_SENT) "Sent to the Google Sheet" else done.error)
                if (!isFinishing) build()
            }
        }.start()
    }

    private fun shareReq(r: FeatureRequests.Req) {
        val i = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, FeatureRequests.shareText(r))
            .putExtra(Intent.EXTRA_SUBJECT, "SINNOGRAM feature request")
        val f = FeatureRequests.shotFile(this, r)
        if (f != null) {
            try {
                val dir = File(cacheDir, "share").apply { mkdirs() }
                val copy = File(dir, f.name)
                f.copyTo(copy, overwrite = true)
                val uri = FileProvider.getUriForFile(this, "$packageName.files", copy)
                i.type = "image/jpeg"
                i.putExtra(Intent.EXTRA_STREAM, uri)
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { i.type = "text/plain" }
        } else i.type = "text/plain"
        try { startActivity(Intent.createChooser(i, "Share feature request")) } catch (_: Exception) { toast("No app can share this") }
    }

    private fun speak() {
        val tag = if (prefs.frLang == "sw") "sw-TZ" else "en-US"
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, if (tag == "sw-TZ") "Eleza kipengele unachotaka" else "Describe the feature")
        try {
            @Suppress("DEPRECATION") startActivityForResult(i, REQ_SPEAK)
        } catch (_: Exception) { toast("Speech typing is not available on this phone") }
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try {
            @Suppress("DEPRECATION") startActivityForResult(Intent.createChooser(i, "Choose a picture"), REQ_PICK)
        } catch (_: Exception) { toast("No app can choose a picture") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQ_SPEAK -> {
                val said = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
                if (!said.isNullOrBlank()) {
                    text = (text.trimEnd() + (if (text.isBlank()) "" else " ") + said).trim()
                    methods.add(FeatureRequests.M_VOICE)
                    build()
                }
            }
            REQ_PICK -> data.data?.let { attachUri(it) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (InfoMode.consumeBack()) return
        @Suppress("DEPRECATION") super.onBackPressed()
    }
}
