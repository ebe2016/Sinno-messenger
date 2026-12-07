"""A031: Supabase sign-up — email OTP requests and errors, resend cooldown, optional phone + E.164,
Google PKCE / redirect, session storage + refresh, entry points. Never prints any key."""
import pathlib, re, sys, hashlib, base64

ROOT = pathlib.Path(__file__).resolve().parents[1]
K = ROOT / "app/src/main/java/tz/sinnovate/messenger"
def rd(n): return (K / n).read_text()
SA, AS, SU = rd("SupabaseAuth.kt"), rd("AuthStore.kt"), rd("SignUpActivity.kt")
PA, MA, APP = rd("ProfileActivity.kt"), rd("MainActivity.kt"), rd("App.kt")
MAN = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
GR = (ROOT / "app/build.gradle.kts").read_text()
GP = (ROOT / "gradle.properties").read_text()
RN = (ROOT / "RELEASE_NOTES.md").read_text()

fail = []
def ok(c, m):
    if not c: fail.append(m)
def body(src, a, b):
    i = src.find(a); j = src.find(b, i + 1)
    return src[i:j] if i >= 0 and j > i else ""

# ---- config: BuildConfig, no SDK, no secret leaks in code ----
ok('buildConfigField("String", "SUPABASE_URL"' in GR and 'buildConfigField("String", "SUPABASE_ANON_KEY"' in GR, "BuildConfig fields")
ok("buildConfig = true" in GR, "buildFeatures.buildConfig")
ok("sinno.supabaseUrl=https://pxukoerbpfjoxogzyvlr.supabase.co" in GP, "project URL")
key = re.search(r"sinno\.supabaseAnonKey=(\S+)", GP)
ok(key is not None and len(key.group(1)) > 40, "anon key must be configured (value not printed)")
if key:
    ok(key.group(1) not in SA + AS + SU + PA + RN, "anon key must not be hard-coded in sources or notes")
    # must be the anon (public) role, never service_role
    try:
        payload = key.group(1).split(".")[1]; payload += "=" * (-len(payload) % 4)
        ok('"role":"anon"' in base64.urlsafe_b64decode(payload).decode().replace(" ", ""), "key must be the anon role")
    except Exception:
        ok(key.group(1).startswith("sb_publishable_"), "key must be the publishable/anon key")
ok("supabase" not in GR.split("dependencies")[-1].lower(), "no Supabase SDK")
ok("HttpURLConnection" in SA, "plain HttpURLConnection")
ok('setRequestProperty("apikey", ANON)' in SA, "apikey header")
ok("Log." not in SA + AS + SU, "no logging of tokens")
ok("androidx.browser:browser" in GR and "androidx.security:security-crypto" in GR, "deps")
ok("android.useAndroidX=true" in GP, "useAndroidX")

# ---- OTP requests ----
se = body(SA, "fun sendEmailCode", "fun verifyEmailCode")
ok('"/auth/v1/otp"' in se and '"POST"' in se and 'put("create_user", true)' in se and 'put("email"' in se, "POST /auth/v1/otp {email, create_user:true}")
ok('put("data", JSONObject().put("phone", phone))' in se and "if (phone.isNotBlank())" in se, "data.phone only when given")
ve = body(SA, "fun verifyEmailCode", "fun exchangePkce")
ok('"/auth/v1/verify"' in ve and 'put("type", "email")' in ve and 'put("token"' in ve and 'put("email"' in ve, "POST /auth/v1/verify {type:email,email,token}")
ok("phone" not in body(SA, "fun verifyEmailCode", "fun exchangePkce").replace("phone)", ""), "verify never sends a phone (no SMS)")
ok('"sms"' not in SA and "/auth/v1/otp\", JSONObject().put(\"phone\"" not in SA, "no SMS OTP")

# ---- error mapping (python mirror) ----
LIFE = 3_600_000
def verify_msg(status, code, sent, now):
    if status == 429 or code.startswith("over_"): return "RATE"
    if code == "otp_expired": return "EXPIRED" if sent > 0 and now - sent >= LIFE else "WRONG"
    if code in ("otp_disabled", "validation_failed"): return "WRONG"
    return "OTHER"
ok(verify_msg(403, "otp_expired", 1000, 1000 + 60_000) == "WRONG", "wrong code soon after send")
ok(verify_msg(403, "otp_expired", 1000, 1000 + LIFE) == "EXPIRED", "expired code")
ok(verify_msg(429, "", 1, 2) == "RATE" and verify_msg(400, "over_email_send_rate_limit", 1, 2) == "RATE", "429 rate limit")
ok('MSG_EXPIRED = "Code expired, tap Resend"' in SA, "expired text")
vm = body(SA, "fun verifyMessage", "fun generalMessage")
ok('e.code == "otp_expired"' in vm and "OTP_LIFETIME_MS" in vm and "MSG_EXPIRED" in vm and "MSG_WRONG" in vm and "MSG_RATE" in vm, "Kotlin verifyMessage")
gm = body(SA, "fun generalMessage", "fun resendLeft")
ok("UnknownHostException" in gm and "SocketTimeoutException" in gm and "MSG_OFFLINE" in gm, "no internet")
ok("e.status == 429" in gm and '"email_exists"' in gm and '"identity_already_exists"' in gm, "429 + email exists")
ok("fun errorFrom" in SA and '"error_code"' in SA and '"msg"' in SA and '"error_description"' in SA, "parse Supabase error JSON")

# ---- resend cooldown ----
ok("RESEND_COOLDOWN_S = 60" in SA, "60 s cooldown")
def left(sent, now): return 0 if sent <= 0 else max(0, 60 - (now - sent) // 1000)
ok(left(0, 5) == 0 and left(1000, 1000) == 60 and left(1000, 31_000) == 30 and left(1000, 61_000) == 0, "cooldown math")
ok("RESEND_COOLDOWN_S - ((nowMs - sentAtMs) / 1000L).toInt()" in SA, "Kotlin cooldown math")
ok('"Resend in $left s"' in SU and "postDelayed(this, 1000L)" in SU and "b.isEnabled = left == 0" in SU, "countdown + locked button")
ok('"Change email"' in SU and "AuthStore.clearPending(this)" in SU, "Change email")
sc = body(SU, "private fun sendCode", "private fun verifyCode")
ok("resendLeft" in sc and "putPending" in sc, "send respects the cooldown and remembers the time")
ok('Regex("^[0-9]{6}$")' in SU, "6-digit check")

# ---- phone optional + E.164 (python mirror of normalizePhone) ----
def norm(raw, cc="255"):
    t = raw.strip()
    if not t: return ""
    if not re.fullmatch(r"[+0-9 ()./-]+", t): return None
    d = "".join(ch for ch in t if ch.isdigit()); plus = t.startswith("+")
    if plus: pass
    elif d.startswith("00"): d = d[2:]
    elif d.startswith("0"): d = cc + d[1:]
    elif d.startswith(cc) and len(d) == len(cc) + 9: pass
    elif len(d) == 9: d = cc + d
    if len(d) < 8 or len(d) > 15 or d.startswith("0"): return None
    if d.startswith("255") and len(d) != 12: return None
    return "+" + d
cases = {"": "", "  ": "", "0712 345 678": "+255712345678", "712345678": "+255712345678",
         "+255 712-345-678": "+255712345678", "255712345678": "+255712345678", "00255712345678": "+255712345678",
         "+1 (202) 555-0123": "+12025550123", "12345": None, "07123": None, "abc": None, "+2557123456789": None}
for k, v in cases.items():
    ok(norm(k) == v, f"normalizePhone({k!r}) -> {norm(k)!r}, want {v!r}")
np_ = body(SA, "fun normalizePhone", "fun newVerifier")
ok('DEFAULT_CC = "255"' in SA and 'if (t.isEmpty()) return ""' in np_ and 'd.startsWith("0") -> defaultCc + d.substring(1)' in np_
   and 'd.startsWith("255") && d.length != 12' in np_, "Kotlin normalizePhone matches")
sp_ = body(SA, "fun savePhone", "fun user(")
ok('"PUT"' in sp_ and '"/auth/v1/user"' in sp_ and 'put("data", JSONObject().put("phone", phone))' in sp_, "PUT /auth/v1/user {data:{phone}}")
ok('put("phone", phone)' in sp_ and 'JSONObject().put("phone"' not in sp_.replace('put("data", JSONObject().put("phone", phone))', ""),
   "phone goes only into user_metadata, never the auth phone field")
ok("Phone (optional)" in PA and "SupabaseAuth.savePhone" in PA, "phone editable in Profile")
ok("Phone number (optional)" in SU, "phone optional on sign-up")

# ---- Google PKCE ----
ok('REDIRECT = "sinnogram://auth-callback"' in SA, "redirect")
gu = body(SA, "fun googleAuthorizeUrl", "// Message for")
for p in ("/auth/v1/authorize?provider=google", "&redirect_to=", "&code_challenge=", "&code_challenge_method=s256"):
    ok(p in gu, f"authorize URL needs {p}")
ok('MessageDigest.getInstance("SHA-256")' in SA and "Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP" in SA, "S256 challenge")
ok("SecureRandom" in SA and "ByteArray(48)" in SA, "random verifier (64 chars)")
def s256(v): return base64.urlsafe_b64encode(hashlib.sha256(v.encode("ascii")).digest()).rstrip(b"=").decode()
import os
vv = base64.urlsafe_b64encode(os.urandom(48)).rstrip(b"=").decode()
ok(len(vv) == 64 and 43 <= len(vv) <= 128, "verifier length within RFC 7636 (43..128)")
ok(len(s256(vv)) == 43 and re.fullmatch(r"[A-Za-z0-9_-]{43}", s256(vv)), "S256 challenge is 43 url-safe chars")
ex = body(SA, "fun exchangePkce", "fun refresh(")
ok('"/auth/v1/token?grant_type=pkce"' in ex and 'put("auth_code"' in ex and 'put("code_verifier"' in ex, "PKCE exchange")
ok("CustomTabsIntent.Builder()" in SU and "launchUrl(this, url)" in SU, "Custom Tab")
ok('android:scheme="sinnogram"' in MAN and 'android:host="auth-callback"' in MAN and "android.intent.category.BROWSABLE" in MAN,
   "intent-filter for sinnogram://auth-callback")
ok('android:name=".SignUpActivity"' in MAN and 'android:launchMode="singleTask"' in MAN[MAN.find(".SignUpActivity"):MAN.find(".SignUpActivity") + 200],
   "callback returns to the same SignUpActivity (singleTask)")
hc = body(SU, "private fun handleCallback", "\n}\n") or SU[SU.find("private fun handleCallback"):]
ok('param(uri, "code")' in hc and "AuthStore.verifier(this)" in hc and "SupabaseAuth.exchangePkce(code, verifier)" in hc, "callback exchanges the code")
ok('"email_exists"' in hc and '"identity_already_exists"' in hc and "Send code" in hc, "existing email -> sign in with an email code")
ok('"access_denied"' in hc and "cancelled" in hc, "Google error / denial handled")
ok("pausedSinceGoogle" in SU and "Google sign-in was cancelled." in SU, "closing the tab = cancelled")
ok("savePendingPhone(s)" in hc and "savePendingPhone(s)" in body(SU, "private fun verifyCode", "private fun savePendingPhone"),
   "phone saved after Google and after email code")
ok("isCallback(intent?.data)" in SU and "override fun onNewIntent" in SU, "callback via onCreate and onNewIntent")
ok("fragment" in SU, "errors in the URL fragment are read too")

# ---- session ----
ok("EncryptedSharedPreferences.create(" in AS and "MasterKeys.getOrCreate" in AS and "AES256_GCM" in AS, "encrypted session")
ok('putString("access_token"' in AS and 'putString("refresh_token"' in AS and 'putLong("expires_at"' in AS, "tokens stored")
rf = body(SA, "fun refresh(", "// Merges")
ok('"/auth/v1/token?grant_type=refresh_token"' in rf and 'put("refresh_token"' in rf, "refresh request")
rl = body(AS, "fun refreshOnLaunch", "// Valid access token")
ok("SupabaseAuth.refresh(s.refreshToken)" in rl and "save(app, fresh)" in rl, "refresh on launch saves the new session")
ok("clear(app)" in rl and "refresh_token_not_found" in rl, "revoked refresh token signs out locally")
ok("lastRefreshError = e.message // offline" in rl, "offline keeps the session")
ok("AuthStore.refreshOnLaunch(this)" in APP, "refresh runs on launch")
def needs(access, refresh, exp, now): return bool(refresh) and (not access or exp - now < 300_000)
ok(needs("", "r", 0, 0) and needs("a", "r", 100_000, 0) and not needs("a", "r", 10**9, 0) and not needs("a", "", 0, 0), "needsRefresh")
ps = body(SA, "fun parseSession", "private fun request")
ok('"expires_at"' in ps and '"expires_in"' in ps and '"user_metadata"' in ps, "session parse")
ok('"Sign out"' in PA and "AuthStore.clear(this)" in PA and "SupabaseAuth.signOut" in PA, "Profile: Sign out")
ok('"Email: "' in PA and '"Sign in / Sign up"' in PA and "SignUpActivity.open(this)" in PA, "Profile entry + email shown")
ok('"Later"' in SU and "SignUpActivity.open(this, firstLaunch = true)" in MA and "AuthStore.setPromptShown" in MA,
   "first-launch offer with Later, shown once")
ok("AuthStore.signedIn(this) || AuthStore.promptShown(this)" in MA, "no offer when signed in")


# ---- A046: sign-in explanation (no invented password) + Sending… recovery + Info mode ----
ok("const val EXPLAIN" in SU and "A 6-digit code will be sent to your email" in SU and "use it to sign in" in SU, "explanation on the card")
ok("The mobile number is optional" in SU and "leave it blank to skip" in SU and "No SMS is sent." in SU, "phone stays optional in the text")
explain = SU[SU.find("const val EXPLAIN"):SU.find("const val WORK_TIMEOUT_MS")]
ok("password" not in explain.lower(), "card explanation must not claim a password step")
ok("password" not in SU[SU.find("private fun buildForm"):SU.find("private fun buildCode")].lower(), "form text must not mention a password")
ok('InfoMode.mark(explain, "signup_explain")' in SU, "explanation is an Info mode walkthrough step")
for k in ("signup_email", "signup_phone", "signup_send", "signup_google", "signup_later"):
    ok(f'"{k}"' in SU, f"Info mode marks {k}")
ok("WORK_TIMEOUT_MS = 40_000L" in SU and "fun beginWork" in SU and "fun finishWork" in SU, "watchdog for Sending…")
ok("MSG_SLOW" in SU and "That is taking too long" in SU, "timeout message recovers the button")
ok("postDelayed(workTimeout, WORK_TIMEOUT_MS)" in SU and "removeCallbacks(workTimeout)" in SU, "watchdog is armed and cancelled")
ok("connectTimeout = 15000" in SA and "readTimeout = 20000" in SA, "HTTP timeouts still in place")

# ---- release notes: dashboard steps ----
top = RN[:RN.find("A030 –")]
for p in ("{{ .Token }}", "Magic Link", "Confirm signup", "SMTP", "sinnogram://auth-callback", "Redirect URLs"):
    ok(p in top, f"A031 notes must list dashboard step: {p}")

if fail:
    print("FAIL"); [print(" -", f) for f in fail]; sys.exit(1)
print("PASS test_auth.py")
