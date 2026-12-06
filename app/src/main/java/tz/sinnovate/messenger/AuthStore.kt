/*
 * File: AuthStore.kt
 * Purpose: Keeps the SINNOGRAM sign-in session on this phone only (A031).
 * What it does: Stores the Supabase access + refresh tokens, expiry, user id, email and phone in
 *               EncryptedSharedPreferences (file sinno_auth, AES-256, key in the Android
 *               Keystore). The file is excluded from Auto Backup and from the backup file, so a
 *               restored phone signs in again. Also keeps the in-progress Google PKCE verifier,
 *               the pending email and when the last code was sent (for the 60 s Resend lock).
 *               On app start refreshOnLaunch() renews the session with the refresh token.
 */
package tz.sinnovate.messenger

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import java.util.concurrent.Executors

object AuthStore {

    const val FILE = "sinno_auth"
    private const val FALLBACK_FILE = "sinno_auth_plain" // only if the Keystore is broken; also never backed up

    @Volatile private var cached: SharedPreferences? = null
    private val io = Executors.newSingleThreadExecutor()
    @Volatile var lastRefreshError: String? = null
        private set

    fun prefs(ctx: Context): SharedPreferences {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val app = ctx.applicationContext
            val sp = try { open(app) } catch (_: Exception) {
                // Keystore key lost (e.g. data restored onto a new phone): start a clean file.
                app.deleteSharedPreferences(FILE)
                try { open(app) } catch (_: Exception) {
                    app.getSharedPreferences(FALLBACK_FILE, Context.MODE_PRIVATE)
                }
            }
            cached = sp
            return sp
        }
    }

    private fun open(app: Context): SharedPreferences {
        val alias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        return EncryptedSharedPreferences.create(
            FILE, alias, app,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun session(ctx: Context): SupabaseAuth.Session? {
        val p = prefs(ctx)
        val refresh = p.getString("refresh_token", "") ?: ""
        if (refresh.isBlank()) return null
        return SupabaseAuth.Session(
            p.getString("access_token", "") ?: "", refresh, p.getLong("expires_at", 0L),
            p.getString("user_id", "") ?: "", p.getString("email", "") ?: "", p.getString("phone", "") ?: ""
        )
    }

    fun signedIn(ctx: Context): Boolean = session(ctx) != null

    fun save(ctx: Context, s: SupabaseAuth.Session) {
        val old = session(ctx)
        prefs(ctx).edit()
            .putString("access_token", s.accessToken)
            .putString("refresh_token", s.refreshToken.ifBlank { old?.refreshToken ?: "" })
            .putLong("expires_at", s.expiresAt)
            .putString("user_id", s.userId.ifBlank { old?.userId ?: "" })
            .putString("email", s.email.ifBlank { old?.email ?: "" })
            .putString("phone", s.phone.ifBlank { old?.phone ?: "" })
            .apply()
    }

    fun savePhoneLocal(ctx: Context, phone: String) { prefs(ctx).edit().putString("phone", phone).apply() }

    fun clear(ctx: Context) {
        prefs(ctx).edit()
            .remove("access_token").remove("refresh_token").remove("expires_at")
            .remove("user_id").remove("email").remove("phone")
            .apply()
    }

    // First-launch sign-up offer shown once per install (this file is not backed up)
    fun promptShown(ctx: Context): Boolean = prefs(ctx).getBoolean("signup_prompt_shown", false)
    fun setPromptShown(ctx: Context) { prefs(ctx).edit().putBoolean("signup_prompt_shown", true).apply() }

    // Google PKCE in progress
    fun putVerifier(ctx: Context, v: String) { prefs(ctx).edit().putString("pkce_verifier", v).apply() }
    fun verifier(ctx: Context): String = prefs(ctx).getString("pkce_verifier", "") ?: ""
    fun clearVerifier(ctx: Context) { prefs(ctx).edit().remove("pkce_verifier").apply() }

    // Email code in progress
    fun putPending(ctx: Context, email: String, phone: String, sentAt: Long) {
        prefs(ctx).edit().putString("pending_email", email).putString("pending_phone", phone)
            .putLong("code_sent_at", sentAt).apply()
    }
    fun pendingEmail(ctx: Context): String = prefs(ctx).getString("pending_email", "") ?: ""
    fun pendingPhone(ctx: Context): String = prefs(ctx).getString("pending_phone", "") ?: ""
    fun codeSentAt(ctx: Context): Long = prefs(ctx).getLong("code_sent_at", 0L)
    fun clearPending(ctx: Context) {
        prefs(ctx).edit().remove("pending_email").remove("pending_phone").remove("code_sent_at").apply()
    }

    // On launch: renew the session with the refresh token so the signed-in user is recognised.
    fun refreshOnLaunch(ctx: Context) {
        val app = ctx.applicationContext
        io.execute {
            try {
                val s = session(app) ?: return@execute
                val fresh = SupabaseAuth.refresh(s.refreshToken)
                save(app, fresh)
                lastRefreshError = null
            } catch (e: SupabaseAuth.AuthError) {
                lastRefreshError = e.message
                // refresh token revoked / already used: sign out locally
                if (e.status == 400 || e.status == 401 || e.code == "refresh_token_not_found" ||
                    e.code == "refresh_token_already_used" || e.code == "session_not_found") clear(app)
            } catch (e: Exception) {
                lastRefreshError = e.message // offline: keep the session and try next launch
            }
        }
    }

    // Valid access token for a call right now (refreshes if needed). Call off the main thread.
    fun freshAccess(ctx: Context): String? {
        val s = session(ctx) ?: return null
        if (!SupabaseAuth.needsRefresh(s)) return s.accessToken
        val fresh = SupabaseAuth.refresh(s.refreshToken)
        save(ctx, fresh)
        return fresh.accessToken
    }
}
