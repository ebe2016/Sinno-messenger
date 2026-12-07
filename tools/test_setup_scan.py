"""A033: startup self-scan (Check setup), AI key rules and settings section headings. Static test."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
def rd(n): return (SRC / n).read_text()
SS, UI, MA = rd("SetupScan.kt"), rd("SetupScanUi.kt"), rd("MainActivity.kt")
SA, FB, HT, UK, AI = rd("SettingsActivity.kt"), rd("FloatingBubble.kt"), rd("HelpTexts.kt"), rd("UiKit.kt"), rd("AppInfoCards.kt")
NP = rd("NotifyPrompt.kt")

fail = []
def ok(c, m):
    if not c: fail.append(m)

# ---- mirror of SetupScan.keyProblem ----
PLACEHOLDERS = ["your", "xxx", "placeholder", "api_key", "apikey", "sk-...", "...", "<", ">",
                "example", "paste", "insert", "changeme", "todo"]
def key_problem(k):
    if k is None or k.strip() == "": return "missing"
    t = k.strip()
    if any(ch.isspace() for ch in t): return "contains spaces"
    if len(t) < 20: return "too short"
    if any(p in t.lower() for p in PLACEHOLDERS): return "placeholder"
    return None

ok(key_problem(None) == "missing" and key_problem("   ") == "missing", "blank/missing key")
ok(key_problem("sk-short") == "too short", "short key")
ok(key_problem("sk-abcd efgh ijklmnopqrstuvwx") == "contains spaces", "whitespace key")
for ph in ["YOUR_API_KEY_HERE_0123456789", "sk-........................", "xxxxxxxxxxxxxxxxxxxxxxxx",
           "<paste-key-here-0123456789>", "example-key-0123456789abcd", "my_api_key_0123456789abcdef"]:
    ok(key_problem(ph) == "placeholder", "placeholder not caught: " + ph)
ok(key_problem("sk-proj-Ab3dE5gH7jK9mN1pQ3sT5vW7yZ") is None, "real-looking key rejected")
ok('"placeholder"' in SS and 'api_key' in SS and 'example' in SS and "too short" in SS, "keyProblem rules missing in SetupScan.kt")
ok("prefs.provider" in SS and "prefs.apiKey(p)" in SS and "prefs.fallback" in SS, "AI key check must use the selected provider's key (and mention fallback)")
ok("Add AI key" in SS and "Kind.ADD_AI_KEY" in SS and 'SettingsActivity.open(act, "ai")' in UI, "Add AI key must open Settings > AI setup")
ok("ProviderConnect.test" in SS and "KEY_TEST_EVERY_MS = 60L * 60L * 1000L" in SS, "background key test once an hour")
ok("Log." not in SS and "println" not in SS and "Log." not in UI, "scan must never log")

# ---- checks and buttons ----
for label in ["Grant notification access", "Step 1: Allow restricted settings", "Turn on Auto-reply",
              "Allow running in the background", "Open App info", "Allow display over other apps",
              "Turn on Accessibility", "Step 2: Turn on Accessibility", "Sign in / Sign up",
              "Turn on", "Allow notifications"]:
    ok(label in SS, "button label missing: " + label)
for cid in ["notif_access", "watch_business", "ai_key", "battery", "auto_reply", "notifications", "overlay", "accessibility", "account"]:
    ok('"%s"' % cid in SS, "check id missing: " + cid)
ok("SDK_INT >= 33" in SS and "SDK_INT >= 30" in UI, "API gates (33 restricted settings, 30 listener detail)")
ok("NOTIFICATION_LISTENER_DETAIL_SETTINGS" in UI and "ACTION_NOTIFICATION_LISTENER_SETTINGS" in UI, "listener detail + list fallback")
ok("ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in UI and "ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS" in UI, "battery intents")
ok("isBackgroundRestricted" in SS and "Background usage limits" in SS and "Deep sleeping" in SS, "background restriction + Samsung tip")
ok("ACTION_MANAGE_OVERLAY_PERMISSION" in UI and "ACTION_ACCESSIBILITY_SETTINGS" in UI and "ACTION_APPLICATION_DETAILS_SETTINGS" in UI, "settings intents")
ok("com.whatsapp.w4b" in SS and 'android:name="com.whatsapp.w4b"' in (ROOT / "app/src/main/AndroidManifest.xml").read_text(), "WA Business visibility (<queries>)")
ok("NotifyPrompt.notificationsOn" in SS and "fun allow" in NP, "POST_NOTIFICATIONS reuses NotifyPrompt")
ok("AuthStore.signedIn" in SS and "SignUpActivity.open(act)" in UI, "account check")
ok(UI.count("startActivity(") >= 4 and "openAppInfo" in UI and "catch (_: Exception)" in UI, "startActivity wrapped with App info fallback")
ok("Prefs(act).enabled = true" in UI and "watchBusiness = true" in UI, "direct Turn on actions")
ok("Keep off" in SS and "Skip, don't show again" in SS and "!c.required" in UI, "optional rows can be hidden; required cannot")
ok("SKIP_LABEL" in SS and "fun hideLabel" in SS and "SetupScan.hideLabel" in UI, "skip label comes from SetupScan.hideLabel")
ok("fun isHidden" in SS and "!c.required &&" in SS, "required checks never hidden")

# ---- sequencing and triggers ----
ok("afterFirstRun" in MA and "SetupScanUi.onOpen(this)" in MA and "if (!maybeOfferSignUp())" in MA, "scan runs after restore card and sign-up offer")
ok("backupBusy" in MA, "scan waits for an import confirmation")
ok("override fun onResume" in MA and "firstRunCards()" in MA, "MainActivity.onResume drives it on every open")
ok("fun showing()" in UI and "if (showing()) return" in UI, "guard against a second pop-up")
ok("fun refresh" in UI and "SetupScanUi.refresh(this)" in SA, "re-check when returning (Settings)")
ok("release(act); return" in UI, "closes silently when everything passes on a normal open")
ok(UI.count("TITLE_OK") >= 2 and "All set ✔" in UI and "Finish setting up SINNOGRAM" in UI, "titles")
ok("SetupScanUi.runManual(act)" in AI and '"Check setup"' in AI, "Settings has a Check setup button")
ok("drawer_check_setup" in FB and "SetupScanUi.openManual(host)" in FB, "floating drawer has Check setup")
ok("SetupScanUi.nudge(host)" in FB, "floating panel nudge")
ok('"check_setup" to' in HT and '"drawer_check_setup" to' in HT, "help texts")
ok(int(re.search(r"versionCode = (\d+)", (ROOT / "app/build.gradle.kts").read_text()).group(1)) >= 33, "version at least A033")


# ---- A047: plain why + numbered steps, grammar, Recommended tag, Accessibility order ----
def steps_left(n):
    return "1 step left" if n == 1 else "%d steps left" % n
ok(steps_left(1) == "1 step left" and steps_left(2) == "2 steps left" and steps_left(0) == "0 steps left", "stepsLeft grammar")
ok('fun stepsLeft(n: Int): String = if (n == 1) "1 step left" else "$n steps left"' in SS, "Kotlin stepsLeft")
ok("step(s)" not in SS and "step(s)" not in UI, "must not use step(s)")
ok("Don't ask again" not in UI and "Don't ask again" not in SS, "Don't ask again was renamed")
ok('(if (c.required) "" else " · Recommended")' in UI or '" · Recommended"' in UI, "single Recommended tag")
ok("(optional)" not in SS.split("Don't ask")[0] if False else "Accessibility (optional)" not in SS, "no (optional) in titles")
ok("Group invite link (recommended)" not in SS, "invite title has no built-in recommended tag")
ok("fun usesRestrictedSettings" in SS and "SDK_INT >= 33" in SS, "Android 13+ restricted-settings gate")
# Accessibility: restricted settings is added first, then Turn on Accessibility
acc = SS[SS.find("fun accessibilityActions"):SS.find("fun notifAccessDetail")]
ok('Action("Step 1: Allow restricted settings", Kind.RESTRICTED_SETTINGS)' in acc, "Accessibility Step 1 is Allow restricted settings")
ok(acc.find("RESTRICTED_SETTINGS") < acc.find("Kind.ACCESSIBILITY"), "Accessibility: restricted settings before Turn on")
ok("Turn on Accessibility" in acc and "Open Accessibility settings" not in SS, "Accessibility button renamed")
na = SS[SS.find("fun notifAccessActions"):SS.find("fun keyProblem")]
ok(na.find("RESTRICTED_SETTINGS") < na.find("Kind.NOTIF_ACCESS"), "Notification access: restricted settings first")
ok("WHY_ACCESSIBILITY" in SS and "auto-reply on the chat that is open on screen" in SS, "Accessibility why")
ok("swipe-to-quote" in SS and "group checks" in SS, "Accessibility mentions swipe-to-quote and group checks")
ok("Installed apps" in SS and "switch On" in SS and "PIN or fingerprint" in SS, "Accessibility numbered steps")
ok("WHY_ACCOUNT" in SS and "activity log can be backed up" in SS and "STEPS_ACCOUNT" in SS, "account why + steps")
ok("6-digit code is sent to your email" in SS and "Sign in / Sign up" in SS, "account steps match the real sign-in flow")
ok("SetupScan.stepsLeft" in UI and "setup_intro" in UI and "setup_accessibility" in UI, "header + Info marks")
ok('introKey: String? = "setup_dialog"' in UI or '"setup_dialog"' in UI, "Info walkthrough intro for the dialog")
ok("fun enterLayer" in rd("InfoMode.kt") and "InfoMode.enterLayer" in UI, "dialog Info tour does not start a tour behind it")
ok('"setup_dialog" to' in HT and '"setup_accessibility" to' in HT and '"setup_account" to' in HT, "help texts for setup items")

# ---- A033 settings headings ----
ok("fun sectionHeading(ctx: Context, text: String, first: Boolean = false)" in UK and "space(ctx" in UK, "UiKit.sectionHeading uses TextScale spacing")
for h in ["Default group to add to", "Send mode", "Auto-reply", "After replying: check WhatsApp group", "Group chats",
          "Never reply to", "Reply only to", "Main AI", "Fallback", "Reply delay", "Default group"]:
    found = (('sectionHeading(this, "%s"' % h) in SA or ('sectionHeading(act, "%s"' % h) in AI
             or ('sectionHeading(ctx, "%s"' % h) in UK)
    ok(found, "settings heading missing: " + h)
# Default group to add to must be a heading before Send mode heading, in the same card
i, j = SA.find('sectionHeading(this, "Default group to add to")'), SA.find('sectionHeading(this, "Send mode")')
ok(0 < i < j, "'Default group to add to' heading must come before 'Send mode' heading")
ok(SA.count("sectionHeading(") >= 25, "headings applied across the settings cards")

# ---- A040: invite link recommended when the after-each-reply switch needs a link ----
ok("Kind.ADD_INVITE_LINK" in SS, "ADD_INVITE_LINK kind")
ok("invite_link" in SS and "Group invite link" in SS, "invite_link check")
ok("GroupInvitePolicy.needsInviteLink" in SS, "only when the switch needs a link")
ok("recommended" in SS.lower(), "labelled recommended")
ok("ADD_INVITE_LINK" in UI and 'SettingsActivity.open(act, "group")' in UI, "button opens Group check")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_setup_scan.py")
