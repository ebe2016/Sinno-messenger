/*
 * File: SupabaseAuth.kt
 * Purpose: Sign-up / sign-in against the SINNOVATE Supabase project with plain HttpURLConnection (A031).
 * What it does: Email one-time code (POST /auth/v1/otp, then /auth/v1/verify type=email),
 *               Google through Supabase OAuth with PKCE (S256 challenge, sinnogram://auth-callback,
 *               then POST /auth/v1/token?grant_type=pkce), session refresh
 *               (grant_type=refresh_token), PUT /auth/v1/user {data:{phone}} so the phone goes
 *               into user_metadata only (no SMS is ever sent), and sign-out. The phone number is
 *               optional and normalised to E.164 (default +255). Errors are turned into short
 *               messages: wrong or expired code, too many tries (429), no internet.
 *               Only the public (anon) key is used; nothing secret is logged.
 */
package tz.sinnovate.messenger

import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom

object SupabaseAuth {

    val BASE: String get() = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val ANON: String get() = BuildConfig.SUPABASE_ANON_KEY

    const val REDIRECT = "sinnogram://auth-callback"
    const val RESEND_COOLDOWN_S = 60
    // Supabase's default email OTP lifetime (Auth > Providers > Email > Email OTP Expiration)
    const val OTP_LIFETIME_MS = 3_600_000L
    const val DEFAULT_CC = "255"

    const val MSG_EXPIRED = "Code expired, tap Resend"
    const val MSG_WRONG = "Wrong code. Check the 6 digits and try again, or tap Resend."
    const val MSG_RATE = "Too many tries. Please wait a minute, then try again."
    const val MSG_OFFLINE = "No internet connection. Check your data or Wi-Fi and try again."
    const val MSG_EMAIL_EXISTS = "This email already has a SINNOGRAM account. Sign in with a code sent to that email."

    class AuthError(val status: Int, val code: String, override val message: String) : IOException(message)

    data class Session(
        val accessToken: String,
        val refreshToken: String,
        val expiresAt: Long,          // epoch ms
        val userId: String,
        val email: String,
        val phone: String             // user_metadata.phone (not the auth phone field)
    )

    // ---------- pure helpers (unit-tested from tools/test_auth.py by reading this file) ----------

    fun validEmail(e: String): Boolean =
        Regex("^[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(e.trim())

    // Optional phone: blank -> "" (skip). Returns E.164 (+255…) or null when it is not a valid number.
    fun normalizePhone(raw: String, defaultCc: String = DEFAULT_CC): String? {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        if (!Regex("^[+0-9 ()./-]+$").matches(t)) return null
        var d = t.filter { it.isDigit() }
        val plus = t.startsWith("+")
        d = when {
            plus -> d
            d.startsWith("00") -> d.substring(2)
            d.startsWith("0") -> defaultCc + d.substring(1)
            d.startsWith(defaultCc) && d.length == defaultCc.length + 9 -> d
            d.length == 9 -> defaultCc + d
            else -> d
        }
        if (d.length < 8 || d.length > 15 || d.startsWith("0")) return null
        // Tanzania: +255 then 9 digits
        if (d.startsWith("255") && d.length != 12) return null
        return "+$d"
    }

    fun newVerifier(): String {
        val b = ByteArray(48)
        SecureRandom().nextBytes(b)
        return b64url(b)
    }

    fun challengeS256(verifier: String): String =
        b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    private fun b64url(b: ByteArray): String =
        Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    fun googleAuthorizeUrl(challenge: String): String =
        "$BASE/auth/v1/authorize?provider=google" +
            "&redirect_to=" + Uri.encode(REDIRECT) +
            "&code_challenge=" + Uri.encode(challenge) +
            "&code_challenge_method=s256"

    // Message for an /auth/v1/verify failure. Supabase answers otp_expired for a wrong code
    // as well as an old one, so the time since the code was sent decides which to say.
    fun verifyMessage(e: Exception, sentAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (e is AuthError) {
            if (e.status == 429 || e.code.startsWith("over_")) return MSG_RATE
            if (e.code == "otp_expired") return if (sentAtMs > 0 && nowMs - sentAtMs >= OTP_LIFETIME_MS) MSG_EXPIRED else MSG_WRONG
            if (e.code == "otp_disabled" || e.code == "validation_failed") return MSG_WRONG
            return e.message
        }
        return generalMessage(e)
    }

    fun generalMessage(e: Exception): String = when (e) {
        is AuthError -> when {
            e.status == 429 || e.code.startsWith("over_") -> MSG_RATE
            e.code == "email_exists" || e.code == "identity_already_exists" || e.code == "user_already_exists" -> MSG_EMAIL_EXISTS
            e.code == "signup_disabled" -> "New sign-ups are turned off for now."
            e.code == "email_address_invalid" -> "That email address is not valid."
            else -> e.message
        }
        is UnknownHostException, is SocketTimeoutException, is java.net.ConnectException -> MSG_OFFLINE
        else -> if ((e.message ?: "").contains("Unable to resolve host", true)) MSG_OFFLINE
            else "Something went wrong: ${e.message ?: "unknown"}"
    }

    // Seconds left before Resend may be tapped again (60 s lock after each send).
    fun resendLeft(sentAtMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        if (sentAtMs <= 0L) return 0
        val left = RESEND_COOLDOWN_S - ((nowMs - sentAtMs) / 1000L).toInt()
        return left.coerceAtLeast(0)
    }

    // Refresh when the access token is missing or has less than 5 minutes left.
    fun needsRefresh(s: Session?, nowMs: Long = System.currentTimeMillis()): Boolean =
        s != null && s.refreshToken.isNotBlank() && (s.accessToken.isBlank() || s.expiresAt - nowMs < 5 * 60_000L)

    // ---------- network (call off the main thread) ----------

    fun sendEmailCode(email: String, phone: String) {
        val body = JSONObject().put("email", email.trim()).put("create_user", true)
        if (phone.isNotBlank()) body.put("data", JSONObject().put("phone", phone))
        request("POST", "/auth/v1/otp", body, null)
    }

    fun verifyEmailCode(email: String, code: String): Session {
        val body = JSONObject().put("type", "email").put("email", email.trim()).put("token", code.trim())
        return parseSession(request("POST", "/auth/v1/verify", body, null))
    }

    fun exchangePkce(authCode: String, verifier: String): Session {
        val body = JSONObject().put("auth_code", authCode).put("code_verifier", verifier)
        return parseSession(request("POST", "/auth/v1/token?grant_type=pkce", body, null))
    }

    fun refresh(refreshToken: String): Session {
        val body = JSONObject().put("refresh_token", refreshToken)
        return parseSession(request("POST", "/auth/v1/token?grant_type=refresh_token", body, null))
    }

    // Merges {phone} into user_metadata (other metadata is kept; the auth phone field is untouched).
    fun savePhone(accessToken: String, phone: String): JSONObject {
        val body = JSONObject().put("data", JSONObject().put("phone", phone))
        return request("PUT", "/auth/v1/user", body, accessToken)
    }

    fun user(accessToken: String): JSONObject = request("GET", "/auth/v1/user", null, accessToken)

    fun signOut(accessToken: String) {
        try { request("POST", "/auth/v1/logout", JSONObject(), accessToken) } catch (_: Exception) { }
    }

    fun parseSession(j: JSONObject, nowMs: Long = System.currentTimeMillis()): Session {
        val access = j.optString("access_token")
        if (access.isBlank()) throw AuthError(0, "no_session", "No session in the answer")
        val u = j.optJSONObject("user") ?: JSONObject()
        val meta = u.optJSONObject("user_metadata") ?: JSONObject()
        val expAt = if (j.has("expires_at")) j.optLong("expires_at") * 1000L
            else nowMs + j.optLong("expires_in", 3600L) * 1000L
        return Session(access, j.optString("refresh_token"), expAt, u.optString("id"),
            u.optString("email"), meta.optString("phone"))
    }

    private fun request(method: String, path: String, body: JSONObject?, bearer: String?): JSONObject {
        if (BASE.isBlank() || ANON.isBlank()) throw AuthError(0, "not_configured", "Sign-in is not set up in this build")
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("apikey", ANON)
            c.setRequestProperty("Accept", "application/json")
            if (bearer != null) c.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw errorFrom(code, text)
            return if (text.isBlank()) JSONObject() else try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        } finally {
            c.disconnect()
        }
    }

    fun errorFrom(status: Int, text: String): AuthError {
        val j = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        val code = j.optString("error_code").ifBlank { j.optString("code").takeIf { it.any { ch -> ch.isLetter() } } ?: "" }
            .ifBlank { j.optString("error") }
        val msg = j.optString("msg").ifBlank { j.optString("error_description") }
            .ifBlank { j.optString("message") }.ifBlank { "HTTP $status" }
        return AuthError(status, if (status == 429 && code.isBlank()) "over_request_rate_limit" else code, msg)
    }
}
