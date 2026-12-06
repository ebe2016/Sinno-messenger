/*
 * File: Profile.kt
 * Purpose: The officer's profile and the PIN lock, kept only on this phone.
 * What it does: Adds the reply signature to replies SINNO sends, stores/loads the optional profile
 *               photo (a small square picture in the app's private folder), and checks the PIN.
 *               The PIN is never stored; only a salted PBKDF2 hash. There is no online account.
 * Created: 2026-12-06 (A018)
 */
package tz.sinnovate.messenger

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object Profile {

    // The signature goes on the end of a reply once (never twice)
    fun withSignature(prefs: Prefs, text: String): String {
        val sig = prefs.profSignature.trim()
        if (!prefs.profAppendSignature || sig.isEmpty()) return text
        if (text.trimEnd().endsWith(sig)) return text
        return text.trimEnd() + "\n" + sig
    }

    fun photoFile(ctx: Context): File = File(ctx.applicationContext.filesDir, "profile.jpg")

    fun hasPhoto(ctx: Context): Boolean = photoFile(ctx).exists()

    // Crops the picked picture to a square, shrinks it to 256 px and keeps it privately
    fun savePhoto(ctx: Context, uri: Uri): Boolean {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 800 || bounds.outHeight / sample > 800) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return false
            val side = minOf(bmp.width, bmp.height)
            val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
            val small = Bitmap.createScaledBitmap(square, 256, 256, true)
            FileOutputStream(photoFile(ctx)).use { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            return true
        } catch (_: Exception) {
            return false
        }
    }

    fun removePhoto(ctx: Context) { photoFile(ctx).delete() }

    fun loadPhoto(ctx: Context): Bitmap? =
        if (hasPhoto(ctx)) BitmapFactory.decodeFile(photoFile(ctx).absolutePath) else null

    fun summary(prefs: Prefs): String {
        val parts = listOf(prefs.profName, prefs.profRole, prefs.profOffice).filter { it.isNotBlank() }
        return if (parts.isEmpty()) "No profile yet" else parts.joinToString(" · ")
    }

    // ---- PIN ----------------------------------------------------------------------------

    private fun hash(salt: String, pin: String): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt.toByteArray(), 20000, 256)
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        return f.generateSecret(spec).encoded.joinToString("") { "%02x".format(it) }
    }

    fun validPin(pin: String): Boolean = pin.length in 4..8 && pin.all { it.isDigit() }

    fun hasPin(prefs: Prefs): Boolean = prefs.pinHash.isNotEmpty()

    fun setPin(prefs: Prefs, pin: String) {
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        val salt = b.joinToString("") { "%02x".format(it) }
        prefs.pinSalt = salt
        prefs.pinHash = hash(salt, pin)
        prefs.pinFails = 0
        prefs.pinLockUntil = 0L
    }

    fun removePin(prefs: Prefs) {
        prefs.pinSalt = ""
        prefs.pinHash = ""
        prefs.locked = false
        prefs.pinFails = 0
        prefs.pinLockUntil = 0L
    }

    // Seconds the PIN pad is still blocked after too many wrong tries (0 = open)
    fun lockoutSeconds(prefs: Prefs): Int {
        val left = prefs.pinLockUntil - System.currentTimeMillis()
        return if (left > 0) ((left + 999) / 1000).toInt() else 0
    }

    // True if the PIN is right. Five wrong tries block the pad for one minute.
    fun checkPin(prefs: Prefs, pin: String): Boolean {
        if (lockoutSeconds(prefs) > 0 || prefs.pinHash.isEmpty()) return false
        val ok = MessageDigest.isEqual(
            hash(prefs.pinSalt, pin).toByteArray(), prefs.pinHash.toByteArray())
        if (ok) {
            prefs.pinFails = 0
            return true
        }
        val fails = prefs.pinFails + 1
        if (fails >= 5) {
            prefs.pinFails = 0
            prefs.pinLockUntil = System.currentTimeMillis() + 60_000L
        } else {
            prefs.pinFails = fails
        }
        return false
    }

    // Forgot the PIN: removing it also erases the saved AI keys, so nobody can use them
    fun resetForgotten(prefs: Prefs) {
        prefs.clearApiKeys()
        removePin(prefs)
    }
}
