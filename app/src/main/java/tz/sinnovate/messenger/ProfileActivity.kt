/*
 * File: ProfileActivity.kt
 * Purpose: "Profile & security" screen, opened from the profile icon in the floating panel.
 * What it does: Profile setup (officer name, role, branch/office, phone, optional photo and a reply
 *               signature SINNO can add to replies), PIN lock (Lock / Unlock acts as sign in / sign
 *               out on this phone), settings backup and restore to a file, and CSV export of the
 *               Waiting / answered list. A031: full backup (save / share / restore with Merge or
 *               Replace, automatic Off / Daily / Weekly) and the SINNOGRAM account (Sign in /
 *               Sign up, email, phone, Sign out).
 * Created: 2026-12-06 (A018)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import java.util.concurrent.Executors

class ProfileActivity : Activity() {

    companion object {
        const val EXTRA_SECTION = "section"       // profile, pin, backup, export

        fun open(ctx: Context, section: String? = null) {
            val i = Intent(ctx, ProfileActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (!section.isNullOrBlank()) i.putExtra(EXTRA_SECTION, section)
            ctx.startActivity(i)
        }

        private const val REQ_PHOTO = 41
        private const val REQ_RESTORE = 42
    }

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private var avatar: ImageView? = null
    private var pendingSection: String? = null
    private var accountShown: Boolean? = null

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!InfoMode.consumeBack()) super.onBackPressed()
    }

    override fun onDestroy() {
        TextScale.removeListener(this)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TextScale.bind(this) { if (!isFinishing) try { build() } catch (_: Exception) { } }
        prefs = Prefs(this)
        pendingSection = intent?.getStringExtra(EXTRA_SECTION)
        build()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingSection = intent?.getStringExtra(EXTRA_SECTION)
        build()
    }

    override fun onResume() {
        super.onResume()
        // A031: back from Sign in / Sign up: show the signed-in account
        if (accountShown != null && accountShown != AuthStore.signedIn(this)) build()
        pendingSection?.let { s ->
            pendingSection = null
            UiKit.scrollToSection(this, s)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun hideKeyboard(v: View) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun roundAvatar(v: ImageView) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        v.clipToOutline = true
    }

    private fun showAvatar() {
        val a = avatar ?: return
        val bmp = Profile.loadPhoto(this)
        if (bmp != null) {
            a.setImageBitmap(bmp)
            a.clearColorFilter()
        } else {
            a.setImageResource(R.drawable.ic_profile)
            a.setColorFilter(UiKit.GREEN_DARK)
        }
    }

    private fun build() {
        val c = UiKit.screen(this, "Profile & security", onGear = null, onBack = { finish() })

        // ---- Profile setup ----
        val prof = UiKit.card(this, "Profile setup")
        prof.tag = "profile"
        InfoMode.mark(prof, "profile_setup")
        prof.addView(UiKit.label(this, "Who is using SINNO on this phone. Kept only on this phone.", 0.85f, false, UiKit.MUTED))
        val av = ImageView(this).apply {
            val d = UiKit.dp(this@ProfileActivity, 88)
            layoutParams = LinearLayout.LayoutParams(d, d).apply { setMargins(0, UiKit.dp(this@ProfileActivity, 8), 0, UiKit.dp(this@ProfileActivity, 4)) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFFE3EEEC.toInt())
            val p = UiKit.dp(this@ProfileActivity, 4)
            setPadding(p, p, p, p)
        }
        roundAvatar(av)
        avatar = av
        showAvatar()
        prof.addView(av)
        val photoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        photoRow.addView(UiKit.button(this, "Choose photo", primary = false) {
            try {
                startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_PHOTO)
            } catch (_: Exception) { toast("No photo picker found on this phone") }
        }, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, UiKit.dp(this@ProfileActivity, 4), 0) })
        photoRow.addView(UiKit.button(this, "Remove photo", primary = false) {
            Profile.removePhoto(this); showAvatar()
        }, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        prof.addView(photoRow)

        val name = UiKit.input(this, "Officer name", prefs.profName)
        val role = UiKit.input(this, "Role (for example Admissions Officer)", prefs.profRole)
        val office = UiKit.input(this, "Branch / office", prefs.profOffice)
        val phone = UiKit.input(this, "Phone", prefs.profPhone)
        phone.inputType = android.text.InputType.TYPE_CLASS_PHONE
        val sig = UiKit.input(this, "Reply signature, for example: — Asha, SINNOVATE Admissions", prefs.profSignature, lines = 2)
        listOf("Officer name" to name, "Role" to role, "Branch / office" to office, "Phone" to phone,
            "Reply signature" to sig).forEach { (t, e) ->
            prof.addView(UiKit.label(this, t, 0.85f, false, UiKit.MUTED))
            prof.addView(e)
        }
        val sigOn = UiKit.switch(this, "Add my signature to replies SINNO sends", prefs.profAppendSignature) { }
        InfoMode.mark(sigOn, "profile_signature")
        prof.addView(sigOn)
        prof.addView(UiKit.label(this,
            "When on, the signature is added on its own line at the end of each reply SINNO sends or writes. Drafts you copy yourself are not changed.",
            0.8f, false, UiKit.MUTED))
        val profSave = SectionSave(this)
            .watch("name", name).watch("role", role).watch("office", office)
            .watch("phone", phone).watch("sig", sig)
            .track("sigOn", sigOn.isChecked.toString())
        sigOn.setOnCheckedChangeListener { _, on -> profSave.set("sigOn", on.toString()) }
        prof.addView(profSave.button {
            prefs.profName = name.text.toString()
            prefs.profRole = role.text.toString()
            prefs.profOffice = office.text.toString()
            prefs.profPhone = phone.text.toString()
            prefs.profSignature = sig.text.toString()
            prefs.profAppendSignature = sigOn.isChecked
            true
        })
        c.addView(prof)

        // ---- PIN lock ----
        val pin = UiKit.card(this, "Lock with a PIN")
        pin.tag = "pin"
        InfoMode.mark(pin, "profile_pin")
        val has = Profile.hasPin(prefs)
        pin.addView(UiKit.label(this,
            if (has) "A PIN is set. Lock now hides the panel lists and asks for the PIN to open SINNO screens on this phone."
            else "Set a 4–8 digit PIN. Then Lock acts as signing out on this phone, and your PIN signs back in.",
            0.9f, false, UiKit.INK))
        pin.addView(UiKit.label(this,
            "Locking does not stop auto-replies. Use the Auto-reply switch for that. The PIN is never stored, only a salted hash. If you forget it, Forgot PIN erases the saved AI keys and removes the PIN.",
            0.8f, false, UiKit.MUTED))
        val cur = UiKit.input(this, "Current PIN", "", secret = true)
        cur.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val n1 = UiKit.input(this, "New PIN (4–8 digits)", "", secret = true)
        n1.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val n2 = UiKit.input(this, "Repeat new PIN", "", secret = true)
        n2.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        if (has) pin.addView(cur)
        pin.addView(n1)
        pin.addView(n2)
        pin.addView(UiKit.button(this, if (has) "Change PIN" else "Set PIN") {
            val a = n1.text.toString()
            when {
                has && !Profile.checkPin(prefs, cur.text.toString()) ->
                    toast(if (Profile.lockoutSeconds(prefs) > 0) "Too many tries – wait ${Profile.lockoutSeconds(prefs)} s" else "Current PIN is wrong")
                !Profile.validPin(a) -> toast("The PIN must be 4 to 8 digits")
                a != n2.text.toString() -> toast("The two new PINs are different")
                else -> {
                    Profile.setPin(prefs, a)
                    hideKeyboard(n1)
                    toast("PIN saved")
                    build()
                }
            }
        })
        if (has) {
            pin.addView(UiKit.button(this, "Remove PIN", primary = false) {
                if (!Profile.checkPin(prefs, cur.text.toString())) {
                    toast(if (Profile.lockoutSeconds(prefs) > 0) "Too many tries – wait ${Profile.lockoutSeconds(prefs)} s" else "Enter the current PIN first")
                } else {
                    Profile.removePin(prefs)
                    toast("PIN removed")
                    build()
                }
            })
            pin.addView(UiKit.button(this, "🔒  Lock now", primary = false) {
                prefs.locked = true
                toast("Locked")
                build()
            })
        }
        c.addView(pin)

        // ---- Backup / restore (A031: full backup) ----
        val bk = UiKit.card(this, "Backup and restore")
        bk.tag = "backup"
        InfoMode.mark(bk, "profile_backup")
        bk.addView(UiKit.label(this,
            "One file with your settings, chats, Waiting / answered, logs, the reply queue and stats, saved to Downloads/SINNO. Restore it after a reinstall or on another phone. AI keys, the PIN and your sign-in are never put in the file.",
            0.85f, false, UiKit.MUTED))
        bk.addView(UiKit.button(this, "Save full backup to Downloads/SINNO") { BackupUi.exportNow(this) })
        bk.addView(UiKit.button(this, "Share full backup (Drive, WhatsApp…)", primary = false) { BackupUi.share(this) })
        bk.addView(UiKit.button(this, "Restore from a backup file…", primary = false) { BackupUi.pick(this, REQ_RESTORE) })
        bk.addView(UiKit.label(this, "Old settings-only backup files can still be restored here.", 0.8f, false, UiKit.MUTED))
        bk.addView(UiKit.label(this, "Automatic backup to Downloads/SINNO (keeps the last ${FullBackup.KEEP_AUTO})", 0.9f, true, UiKit.INK))
        val autoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("off" to "Off", "daily" to "Daily", "weekly" to "Weekly").forEach { (v, label) ->
            val on = prefs.autoBackup == v
            autoRow.addView(UiKit.button(this, if (on) "✓ $label" else label, primary = on) {
                prefs.autoBackup = v
                if (v != "off") FullBackup.autoIfDue(this)
                build()
            }, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        InfoMode.mark(autoRow, "profile_auto_backup")
        bk.addView(autoRow)
        if (prefs.autoBackupLast > 0L) {
            bk.addView(UiKit.label(this, "Last automatic backup: " +
                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(prefs.autoBackupLast)),
                0.8f, false, UiKit.MUTED))
        }
        c.addView(bk)

        // ---- Export ----
        val ex = UiKit.card(this, "Export lists")
        ex.tag = "export"
        InfoMode.mark(ex, "profile_export")
        ex.addView(UiKit.label(this,
            "A spreadsheet (CSV) of the Officer, Waiting and answered chats: name, number, status, since when, last customer message and whether they are in the SINNOVATE group. It contains customer details, so keep it safe.",
            0.85f, false, UiKit.MUTED))
        ex.addView(UiKit.button(this, "Export Waiting / answered list (CSV)") {
            io.execute {
                val msg = try { "Saved to " + Exports.exportCsv(this) } catch (e: Exception) { "Export failed: ${e.message}" }
                runOnUiThread { toast(msg) }
            }
        })
        c.addView(ex)

        // ---- Account (A031: SINNOGRAM sign-in) ----
        val acc = UiKit.card(this, "SINNOGRAM account")
        acc.tag = "account"
        InfoMode.mark(acc, "profile_signin")
        val sess = AuthStore.session(this)
        accountShown = sess != null
        if (sess == null) {
            acc.addView(UiKit.label(this, "Not signed in", 1f, true, UiKit.MUTED))
            acc.addView(UiKit.label(this,
                "Sign up with your email (a 6-digit code) or Google. The phone number is optional. SINNOGRAM works without an account.",
                0.85f, false, UiKit.MUTED))
            acc.addView(UiKit.button(this, "Sign in / Sign up") { SignUpActivity.open(this) })
        } else {
            acc.addView(UiKit.label(this, "Signed in ✓", 1f, true, UiKit.GREEN_DARK))
            acc.addView(UiKit.label(this, "Email: " + sess.email.ifBlank { "—" }, 0.95f, false, UiKit.INK).apply { tag = "account_email" })
            acc.addView(UiKit.label(this, "Phone (optional)", 0.85f, false, UiKit.MUTED))
            val ph = UiKit.input(this, "07XX XXX XXX or +255…", sess.phone)
            ph.inputType = android.text.InputType.TYPE_CLASS_PHONE
            acc.addView(ph)
            acc.addView(UiKit.button(this, "Save phone", primary = false) {
                val norm = SupabaseAuth.normalizePhone(ph.text.toString())
                if (norm == null) { toast("That phone number does not look right. Use 07XX XXX XXX or +255…, or leave it blank."); return@button }
                hideKeyboard(ph)
                io.execute {
                    val msg = try {
                        val token = AuthStore.freshAccess(this) ?: throw java.io.IOException("Please sign in again")
                        SupabaseAuth.savePhone(token, norm)
                        AuthStore.savePhoneLocal(this, norm)
                        if (norm.isBlank()) "Phone removed" else "Phone saved: $norm"
                    } catch (e: Exception) { "Phone not saved: " + SupabaseAuth.generalMessage(e) }
                    runOnUiThread { toast(msg); build() }
                }
            })
            acc.addView(UiKit.button(this, "Sign out", primary = false) {
                io.execute {
                    val s = AuthStore.session(this)
                    if (s != null) SupabaseAuth.signOut(s.accessToken)
                    AuthStore.clear(this)
                    runOnUiThread { toast("Signed out"); build() }
                }
            })
        }
        c.addView(acc)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQ_PHOTO -> {
                if (Profile.savePhoto(this, uri)) { showAvatar(); toast("Photo saved") }
                else toast("Could not use that picture")
            }
            // A031: full backup or an old settings-only file; preview, then Merge / Replace
            REQ_RESTORE -> BackupUi.onPicked(this, uri) { if (!isFinishing) build() }
        }
    }
}
