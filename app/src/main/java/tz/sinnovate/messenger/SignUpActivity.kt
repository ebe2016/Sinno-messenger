/*
 * File: SignUpActivity.kt
 * Purpose: "Sign in / Sign up" screen for a SINNOGRAM account (A031).
 * What it does: Email (required) and Phone number (optional; leave blank to skip). Send code
 *               emails a 6-digit code (the code goes only to the email; no SMS). The code screen
 *               verifies it, with Resend locked for 60 s (countdown) and Change email.
 *               "Sign in with Google" opens Supabase's Google sign-in in a Chrome Custom Tab
 *               (PKCE) and comes back through sinnogram://auth-callback. If a phone was entered
 *               it is saved to the account's user_metadata after either sign-in. Later closes the
 *               screen; the core app works without an account.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import java.util.concurrent.Executors

class SignUpActivity : Activity() {

    companion object {
        const val EXTRA_FIRST = "first_launch"

        fun open(ctx: Context, firstLaunch: Boolean = false) {
            val i = Intent(ctx, SignUpActivity::class.java).putExtra(EXTRA_FIRST, firstLaunch)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }

        fun isCallback(uri: Uri?): Boolean =
            uri != null && uri.scheme == "sinnogram" && uri.host == "auth-callback"

        // Shown on the sign-in card and in Info mode. Matches the real flow: email code
        // (or Google), phone optional, no password step.
        const val EXPLAIN =
            "Enter a valid email and, if you want, a mobile number. A 6-digit code will be sent to your email; use it to sign in. The mobile number is optional — leave it blank to skip. No SMS is sent."
        const val WORK_TIMEOUT_MS = 40_000L
        const val MSG_SLOW = "That is taking too long. Check your internet and try again."
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var mode = "form"            // form | code
    private var busy = false
    private var status = ""
    private var statusError = false
    private var emailDraft = ""
    private var phoneDraft = ""
    private var googlePending = false
    private var pausedSinceGoogle = false
    private var resendBtn: Button? = null
    // A046: if a network call never returns, "Sending…" / "Checking…" must recover
    private var workSeq = 0
    private val workTimeout = Runnable {
        if (!busy) return@Runnable
        workSeq++
        busy = false
        setStatus(MSG_SLOW, true)
    }
    private val tick = object : Runnable {
        override fun run() {
            paintResend()
            if (mode == "code" && SupabaseAuth.resendLeft(AuthStore.codeSentAt(this@SignUpActivity)) > 0) {
                main.postDelayed(this, 1000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        googlePending = savedInstanceState?.getBoolean("googlePending") ?: false
        emailDraft = AuthStore.pendingEmail(this)
        phoneDraft = AuthStore.pendingPhone(this)
        if (emailDraft.isNotBlank() && AuthStore.codeSentAt(this) > 0L) mode = "code"
        if (isCallback(intent?.data)) handleCallback(intent!!.data!!) else build()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("googlePending", googlePending)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val data = intent?.data
        if (isCallback(data)) handleCallback(data!!)
    }

    override fun onPause() {
        super.onPause()
        if (googlePending) pausedSinceGoogle = true
    }

    override fun onResume() {
        super.onResume()
        // Back from the Custom Tab without a callback = the user closed it.
        if (googlePending && pausedSinceGoogle) {
            googlePending = false
            pausedSinceGoogle = false
            AuthStore.clearVerifier(this)
            setStatus("Google sign-in was cancelled.", true)
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        main.removeCallbacks(workTimeout)
        super.onDestroy()
    }

    private fun beginWork(statusText: String = "") {
        busy = true
        status = statusText
        workSeq++
        main.removeCallbacks(workTimeout)
        main.postDelayed(workTimeout, WORK_TIMEOUT_MS)
        build()
    }

    // Ignore a late result if a newer attempt or the watchdog already took over.
    private fun finishWork(seq: Int, block: () -> Unit) {
        if (seq != workSeq) return
        main.removeCallbacks(workTimeout)
        busy = false
        block()
    }

    private fun setStatus(s: String, error: Boolean) {
        status = s
        statusError = error
        build()
    }

    private fun build() {
        val c = UiKit.screen(this, "Sign in / Sign up", onGear = null, onBack = { finish() }, showGear = false)
        val card = UiKit.card(this, if (mode == "form") "Create or open your SINNOGRAM account" else "Enter the 6-digit code")
        if (mode == "form") buildForm(card) else buildCode(card)
        if (status.isNotBlank()) {
            card.addView(UiKit.label(this, status, 0.95f, true, if (statusError) UiKit.RED else UiKit.GREEN_DARK).apply {
                tag = "signup_status"
            })
        }
        c.addView(card)
    }

    private fun full(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

    private fun buildForm(card: LinearLayout) {
        card.addView(UiKit.label(this, "Your account keeps you signed in on this phone.",
            0.85f, false, UiKit.MUTED))
        val explain = UiKit.label(this, EXPLAIN, 0.95f, false, UiKit.INK)
        InfoMode.mark(explain, "signup_explain")
        card.addView(explain)
        card.addView(UiKit.label(this, "Email (required)", 0.85f, false, UiKit.MUTED))
        val email = UiKit.input(this, "you@example.com", emailDraft)
        email.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        InfoMode.mark(email, "signup_email")
        card.addView(email, full())
        card.addView(UiKit.label(this, "Phone number (optional)", 0.85f, false, UiKit.MUTED))
        val phone = UiKit.input(this, "07XX XXX XXX or +255…", phoneDraft)
        phone.inputType = InputType.TYPE_CLASS_PHONE
        InfoMode.mark(phone, "signup_phone")
        card.addView(phone, full())

        val send = UiKit.button(this, if (busy) "Sending…" else "Send code") {
            emailDraft = email.text.toString().trim()
            phoneDraft = phone.text.toString().trim()
            sendCode(emailDraft, phoneDraft, resend = false)
        }
        send.isEnabled = !busy
        InfoMode.mark(send, "signup_send")
        card.addView(send, full())

        card.addView(UiKit.label(this, "or", 0.85f, false, UiKit.MUTED).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }, full())
        val google = UiKit.button(this, "Sign in with Google", primary = false) {
            emailDraft = email.text.toString().trim()
            phoneDraft = phone.text.toString().trim()
            startGoogle(phoneDraft)
        }
        google.isEnabled = !busy
        InfoMode.mark(google, "signup_google")
        card.addView(google, full())

        val later = UiKit.button(this, "Later", primary = false) { finish() }
        InfoMode.mark(later, "signup_later")
        card.addView(later, full())
    }

    private fun buildCode(card: LinearLayout) {
        card.addView(UiKit.label(this, "We sent a 6-digit code to $emailDraft. It can take a minute to arrive; check Spam too.",
            0.9f, false, UiKit.INK))
        val code = UiKit.input(this, "123456", "", number = true)
        code.filters = arrayOf(InputFilter.LengthFilter(6))
        InfoMode.mark(code, "signup_code")
        card.addView(code, full())
        val verify = UiKit.button(this, if (busy) "Checking…" else "Verify") { verifyCode(code.text.toString()) }
        verify.isEnabled = !busy
        InfoMode.mark(verify, "signup_verify")
        card.addView(verify, full())
        val resend = UiKit.button(this, "Resend code", primary = false) { sendCode(emailDraft, phoneDraft, resend = true) }
        resendBtn = resend
        InfoMode.mark(resend, "signup_resend")
        card.addView(resend, full())
        val change = UiKit.button(this, "Change email", primary = false) {
            AuthStore.clearPending(this)
            mode = "form"
            status = ""
            build()
        }
        InfoMode.mark(change, "signup_change_email")
        card.addView(change, full())
        main.removeCallbacks(tick)
        main.post(tick)
    }

    private fun paintResend() {
        val b = resendBtn ?: return
        val left = SupabaseAuth.resendLeft(AuthStore.codeSentAt(this))
        b.isEnabled = left == 0 && !busy
        b.text = if (left > 0) "Resend in $left s" else "Resend code"
        b.alpha = if (b.isEnabled) 1f else 0.5f
    }

    // ---------- email code ----------

    private fun sendCode(email: String, phoneRaw: String, resend: Boolean) {
        if (busy) return
        if (!SupabaseAuth.validEmail(email)) { setStatus("Enter a valid email address.", true); return }
        val phone = SupabaseAuth.normalizePhone(phoneRaw)
        if (phone == null) {
            setStatus("That phone number does not look right. Use 07XX XXX XXX or +255 7XX XXX XXX, or leave it blank.", true)
            return
        }
        val left = SupabaseAuth.resendLeft(AuthStore.codeSentAt(this))
        if (left > 0 && email.equals(AuthStore.pendingEmail(this), true)) {
            mode = "code"
            setStatus(if (resend) "You can resend in $left s." else "A code was just sent. Enter it below.", resend)
            return
        }
        beginWork()
        val seq = workSeq
        io.execute {
            val err = try {
                SupabaseAuth.sendEmailCode(email, phone)
                AuthStore.putPending(this, email, phone, System.currentTimeMillis())
                null
            } catch (e: Exception) { SupabaseAuth.generalMessage(e) }
            runOnUiThread {
                finishWork(seq) {
                    if (err == null) {
                        emailDraft = email
                        phoneDraft = phone
                        mode = "code"
                        setStatus(if (resend) "New code sent." else "Code sent. Check your email.", false)
                    } else setStatus(err, true)
                }
            }
        }
    }

    private fun verifyCode(raw: String) {
        if (busy) return
        val code = raw.trim()
        if (!Regex("^[0-9]{6}$").matches(code)) { setStatus("Enter the 6 digits from the email.", true); return }
        val email = emailDraft.ifBlank { AuthStore.pendingEmail(this) }
        val sentAt = AuthStore.codeSentAt(this)
        beginWork()
        val seq = workSeq
        io.execute {
            try {
                val s = SupabaseAuth.verifyEmailCode(email, code)
                AuthStore.save(this, s)
                val phoneNote = savePendingPhone(s)
                AuthStore.clearPending(this)
                runOnUiThread { finishWork(seq) { done(s.email.ifBlank { email }, phoneNote) } }
            } catch (e: Exception) {
                val msg = SupabaseAuth.verifyMessage(e, sentAt)
                runOnUiThread { finishWork(seq) { setStatus(msg, true) } }
            }
        }
    }

    // Saves the optional phone to user_metadata (merge; the auth phone field is not touched).
    private fun savePendingPhone(s: SupabaseAuth.Session): String? {
        val phone = AuthStore.pendingPhone(this).ifBlank { phoneDraft }
        if (phone.isBlank()) return null
        return try {
            SupabaseAuth.savePhone(s.accessToken, phone)
            AuthStore.savePhoneLocal(this, phone)
            null
        } catch (e: Exception) { "Phone not saved yet: ${SupabaseAuth.generalMessage(e)} You can add it in Profile." }
    }

    private fun done(email: String, phoneNote: String?) {
        Toast.makeText(this, "Signed in as $email" + (phoneNote?.let { "\n$it" } ?: ""), Toast.LENGTH_LONG).show()
        finish()
    }

    // ---------- Google (Supabase OAuth + PKCE in a Custom Tab) ----------

    private fun startGoogle(phoneRaw: String) {
        if (busy) return
        val phone = SupabaseAuth.normalizePhone(phoneRaw)
        if (phone == null) {
            setStatus("That phone number does not look right. Fix it or leave it blank, then tap Sign in with Google.", true)
            return
        }
        AuthStore.putPending(this, AuthStore.pendingEmail(this), phone, AuthStore.codeSentAt(this))
        val verifier = SupabaseAuth.newVerifier()
        AuthStore.putVerifier(this, verifier)
        val url = Uri.parse(SupabaseAuth.googleAuthorizeUrl(SupabaseAuth.challengeS256(verifier)))
        googlePending = true
        pausedSinceGoogle = false
        try {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, url)
        } catch (_: Exception) {
            try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (_: Exception) {
                googlePending = false
                setStatus("No browser found to open Google sign-in.", true)
            }
        }
    }

    private fun param(uri: Uri, name: String): String? {
        uri.getQueryParameter(name)?.let { return it }
        val frag = uri.fragment ?: return null
        return Uri.parse("sinnogram://f?$frag").getQueryParameter(name)
    }

    private fun handleCallback(uri: Uri) {
        googlePending = false
        pausedSinceGoogle = false
        mode = "form"
        val errCode = param(uri, "error_code") ?: param(uri, "error")
        if (errCode != null) {
            AuthStore.clearVerifier(this)
            val desc = param(uri, "error_description") ?: errCode
            if (errCode == "email_exists" || errCode == "identity_already_exists" || errCode == "user_already_exists") {
                // Same email already has an account: sign in to it with an email code.
                setStatus(SupabaseAuth.MSG_EMAIL_EXISTS + " Enter the email and tap Send code.", true)
            } else if (errCode == "access_denied") {
                setStatus("Google sign-in was cancelled.", true)
            } else {
                setStatus("Google sign-in failed: $desc", true)
            }
            return
        }
        val code = param(uri, "code")
        val verifier = AuthStore.verifier(this)
        if (code.isNullOrBlank() || verifier.isBlank()) {
            setStatus("Google sign-in did not finish. Tap Sign in with Google again.", true)
            return
        }
        statusError = false
        beginWork("Finishing Google sign-in…")
        val seq = workSeq
        io.execute {
            try {
                val s = SupabaseAuth.exchangePkce(code, verifier)
                AuthStore.save(this, s)
                AuthStore.clearVerifier(this)
                val phoneNote = savePendingPhone(s)
                AuthStore.clearPending(this)
                runOnUiThread { finishWork(seq) { done(s.email, phoneNote) } }
            } catch (e: Exception) {
                AuthStore.clearVerifier(this)
                val msg = SupabaseAuth.generalMessage(e)
                runOnUiThread { finishWork(seq) { setStatus("Google sign-in failed: $msg", true) } }
            }
        }
    }
}
