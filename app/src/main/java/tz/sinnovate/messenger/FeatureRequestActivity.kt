/*
 * File: FeatureRequestActivity.kt
 * Purpose: The "Suggest a feature" screen (A074), opened from ⚙ Settings → About → 💡 Suggest a feature.
 * What it does: - A box for the idea (up to 5000 characters, live count). The text is kept on this phone while you type,
 *                 so leaving the screen or a failed send loses nothing.
 *               - 📎 Add screenshot (optional): picks a picture from the phone (no permission needed), shrinks it to
 *                 1600 px JPEG and shows a small preview; ✖ Remove takes it off.
 *               - "Include my name and phone" (on by default) – the profile name ("Written by") and the signed-in phone
 *                 go with the request; off = "Not given" and no phone.
 *               - Send: posts to the feature-requests receiver on a background thread, shows the answer in plain words;
 *                 a retry after a failure re-uses the same request id, so it is never recorded twice.
 *               - Test connection checks the receiver; "Sent from this phone" lists the last 20 requests.
 *               - When the build has no receiver link / code, the screen says so and Send is off.
 * Created: 2026-12-12 (A074)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FeatureRequestActivity : Activity() {

    companion object {
        private const val REQ_IMAGE = 7401
        fun open(ctx: Context) {
            val i = Intent(ctx, FeatureRequestActivity::class.java)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (_: Exception) { }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    private var status: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TextScale.bind(this) { if (!isFinishing) try { build() } catch (_: Exception) { } }
        build()
    }

    private fun muted(s: String) = UiKit.label(this, s, 0.85f, false, UiKit.MUTED)
    private fun say(s: String, bad: Boolean) {
        status?.text = s
        status?.setTextColor(if (bad) 0xFFB91C1C.toInt() else UiKit.GREEN_DARK)
    }

    // [P001] The screen
    private fun build() {
        val c = UiKit.screen(this, "Suggest a feature", onGear = null, onBack = { finish() })

        if (!FeatureRequest.configured()) {
            val off = UiKit.card(this, "Not set up in this build", "⚠")
            off.addView(muted("This copy of SINNOGRAM was built without the feature-requests link. Ask the developer " +
                "to add the repo secrets SINNOGRAM_FEATURE_URL and SINNOGRAM_FEATURE_TOKEN and build again. " +
                "You can still write your idea here; it is kept until it can be sent."))
            c.addView(off)
        }

        // ---- your idea ----
        val card = UiKit.card(this, "Your idea", "💡")
        InfoMode.mark(card, "fr_text")
        card.addView(muted("What should SINNOGRAM do better or do next? One idea per request works best."))
        val box: EditText = UiKit.input(this, "Describe the feature…", FeatureRequest.draftText(this), lines = 6)
        val count = muted("")
        fun showCount(n: Int) { count.text = "$n / ${FeatureRequest.MAX_TEXT}" }
        showCount(box.text.length)
        box.filters = arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(FeatureRequest.MAX_TEXT))
        box.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val t = s?.toString() ?: ""
                FeatureRequest.setDraftText(this@FeatureRequestActivity, t)
                showCount(t.length)
            }
        })
        card.addView(box)
        card.addView(count)
        c.addView(card)

        // ---- screenshot ----
        val shot = UiKit.card(this, "Screenshot (optional)", "📎")
        InfoMode.mark(shot, "fr_screenshot")
        val img = FeatureRequest.draftImage(this)
        if (img.isNotEmpty()) {
            try {
                val bytes = Base64.decode(img, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
                    shot.addView(ImageView(this).apply {
                        setImageBitmap(bmp); adjustViewBounds = true
                        maxHeight = UiKit.dp(this@FeatureRequestActivity, 220)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    })
                    shot.addView(muted("${bmp.width} × ${bmp.height} px · ${bytes.size / 1024} KB"))
                }
            } catch (_: Exception) { }
            shot.addView(UiKit.button(this, "✖  Remove screenshot", primary = false) {
                FeatureRequest.setDraftImage(this, ""); build()
            })
        } else {
            shot.addView(muted("Add a picture that shows what you mean (for example a screenshot of the screen to change)."))
        }
        shot.addView(UiKit.button(this, if (img.isEmpty()) "📎  Add screenshot" else "📎  Pick another", primary = false) {
            try {
                startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply {
                    type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE)
                }, REQ_IMAGE)
            } catch (_: Exception) { Toast.makeText(this, "No app to pick a picture.", Toast.LENGTH_LONG).show() }
        })
        c.addView(shot)

        // ---- who / send ----
        val send = UiKit.card(this, "Send", "📨")
        val who = FeatureRequest.writtenBy(this).ifBlank { "no name in your profile" }
        val ph = FeatureRequest.phone(this).ifBlank { "no phone (not signed in)" }
        val inc = CheckBox(this).apply {
            text = "Include my name and phone ($who · $ph)"
            isChecked = FeatureRequest.includeContact(this@FeatureRequestActivity)
            setOnCheckedChangeListener { _, on -> FeatureRequest.setIncludeContact(this@FeatureRequestActivity, on) }
        }
        InfoMode.mark(inc, "fr_contact")
        send.addView(inc)
        send.addView(muted("The app version (${AppVersion.installedLabel(this)}) is sent too."))
        status = muted("").also { send.addView(it) }
        val sendBtn = UiKit.button(this, "📨  Send") { doSend() }
        sendBtn.isEnabled = FeatureRequest.configured()
        InfoMode.mark(sendBtn, "fr_send")
        send.addView(sendBtn)
        val testBtn = UiKit.button(this, "Test connection", primary = false) { doTest() }
        testBtn.isEnabled = FeatureRequest.configured()
        InfoMode.mark(testBtn, "fr_test")
        send.addView(testBtn)
        c.addView(send)

        // ---- sent from this phone ----
        val list = FeatureRequest.sent(this)
        if (list.isNotEmpty()) {
            val h = UiKit.card(this, "Sent from this phone", "🕘")
            InfoMode.mark(h, "fr_history")
            val f = SimpleDateFormat("d MMM yyyy HH:mm", Locale.getDefault())
            list.forEach { s ->
                h.addView(UiKit.label(this, f.format(Date(s.at)) + (if (s.row > 0) "  ·  row ${s.row}" else ""), 0.85f, true))
                h.addView(muted(s.text))
            }
            c.addView(h)
        }
    }

    // [P002] Send / Test on a background thread
    private fun doSend() {
        if (busy) return
        if (FeatureRequest.draftText(this).isBlank()) { say("Write your idea first.", true); return }
        busy = true; say("Sending…", false)
        Thread {
            val r = FeatureRequest.send(applicationContext)
            main.post {
                busy = false
                if (isFinishing) return@post
                if (r.ok) {
                    Toast.makeText(this, r.message, Toast.LENGTH_LONG).show()
                    build()
                    say(r.message + if (r.row > 0) " (row ${r.row})" else "", false)
                } else say(r.message + " Your text is kept – tap Send to try again.", true)
            }
        }.start()
    }

    private fun doTest() {
        if (busy) return
        busy = true; say("Checking…", false)
        Thread {
            val r = FeatureRequest.test()
            main.post { busy = false; if (!isFinishing) say(r.message, !r.ok) }
        }.start()
    }

    // [P003] Picked picture → shrunk JPEG in the draft
    @Deprecated("Activity result API is not used in this app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMAGE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            val b64 = try {
                contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?.let { ImageUtil.toBase64Jpeg(it, FeatureRequest.SCREENSHOT_SIDE) }
            } catch (_: Exception) { null }
            main.post {
                if (isFinishing) return@post
                if (b64 == null) { Toast.makeText(this, "That file is not a picture SINNOGRAM can read.", Toast.LENGTH_LONG).show(); return@post }
                FeatureRequest.setDraftImage(this, b64)
                build()
            }
        }.start()
    }
}
