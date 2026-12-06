"""A030: in-app 'Allow SINNOGRAM to install its updates?' card, Play Protect guidance and
blocked-status handling, plus regression checks for the three A029 fixes."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
K = ROOT / "app/src/main/java/tz/sinnovate/messenger"
def rd(n): return (K / n).read_text()
IP, UP, UPD = rd("InstallPrompts.kt"), rd("UpdateProgress.kt"), rd("Updater.kt")
SETT, BUB, INFO, CHK = rd("SettingsActivity.kt"), rd("FloatingBubble.kt"), rd("AppInfoCards.kt"), rd("UpdateCheck.kt")
APP, PR = rd("App.kt"), rd("Prefs.kt")
GR = (ROOT / "app/build.gradle.kts").read_text()
RN = (ROOT / "RELEASE_NOTES.md").read_text()

fail = []
def ok(cond, msg):
    if not cond: fail.append(msg)
def body(src, start, end):
    i = src.find(start); j = src.find(end, i + 1) if end else len(src)
    return src[i:j] if i >= 0 else ""

# ---------- version ----------
import re as _re
_vc = int(_re.search(r"versionCode = (\d+)", GR).group(1))
ok(_vc >= 30, "versionCode must be at least 30 (A030 or later)")

# ---------- 1. acceptance card ----------
ok('PERM_TITLE = "Allow SINNOGRAM to install its updates?"' in IP, "card title wrong")
ok('Allow from this source' in IP and 'Tap Accept, switch it on, then press Back' in IP
   and 'the update continues by itself' in IP, "card body wrong")
ok('PERM_ACCEPT = "Accept"' in IP and 'PERM_NOT_NOW = "Not now"' in IP, "Accept / Not now labels missing")
ask = body(IP, "fun askPermission", "fun accept")
ok("setPositiveButton(PERM_ACCEPT" in ask and "setNegativeButton(PERM_NOT_NOW" in ask, "card must have Accept and Not now")
ok("accept(c, known)" in ask, "Accept must call accept()")
ok("declineInstallPermission" in ask and "setOnCancelListener" in ask, "Not now / cancel must decline")
ok("AlertDialog" in IP and "TYPE_APPLICATION_OVERLAY" in IP and "FloatingBubble.canOverlay" in IP,
   "card must work from the floating icon (overlay dialog)")
ok("pendingPerm" in IP and "launchForPrompt" in IP and "fun onResume" in IP and "InstallPrompts.onResume" in APP,
   "last-resort path (show on next open) missing")
ok("watchForPermission" in IP and "resumeIfAllowed" in body(IP, "private fun watchForPermission", "// Play Protect tip"),
   "service context must continue the install when the switch comes on")

acc = body(UP, "fun acceptInstallPermission", "fun declineInstallPermission")
ok("markResumeInstall(ctx, known)" in acc and "Updater.openInstallPermission(ctx)" in acc,
   "Accept must set the resume flag then open Settings")
ok(acc.find("markResumeInstall") < acc.find("openInstallPermission"), "flag must be set BEFORE Settings opens")
dec = body(UP, "fun declineInstallPermission", "fun askInstallPermission")
ok("resumeInstallWhenAllowed = false" in dec and "promptFirst = false" in dec,
   "Not now must clear the flag and show NEED_PERMISSION without a prompt")
sh = body(UP, "private fun showUnknownAppsOff", "fun acceptInstallPermission")
ok("Phase.NEED_PERMISSION" in sh and "Phase.STARTING" not in sh, "Not now state is NEED_PERMISSION, no spinner")
ok("InstallPrompts.askPermission" in sh and "if (promptFirst)" in sh, "card must be gated on promptFirst")
ok("promptFirst = true" in body(UP, "fun installLatest", "fun retry"), "installLatest must show the card first")
ok(body(UP, "fun installLatest", "fun retry").find("canInstall") < body(UP, "fun installLatest", "fun retry").find("Phase.STARTING"),
   "canInstall must be checked before STARTING")
ok("askInstallPermission(ctx)" in UP and "Open setting" in UP, "Open setting button must go through the card")
# nothing may open the system screen except Accept
ok(UP.count("Updater.openInstallPermission") == 1, "only Accept may open the unknown-apps screen")
ok(not re.search(r"openInstallPermission", SETT + BUB + INFO + CHK), "no UI file may open Settings directly")
# every entry routes through installLatest
ok("UpdateProgress.installLatest(act)" in INFO, "update card Install -> installLatest")
ok("UpdateProgress.installLatest(this)" in SETT and "UpdateProgress.installLatest(this, rel)" in SETT,
   "Settings Install / Update now / Check for update -> installLatest")
ok("UpdateProgress.installLatest(ctx)" in BUB and "UpdateProgress.retry(ctx)" in BUB, "banner / panel -> installLatest")
ok("UpdateProgress.start(" not in SETT + BUB + INFO, "no entry may skip installLatest")
# intent + URI
ok("ACTION_MANAGE_UNKNOWN_APP_SOURCES" in UPD and 'Uri.parse("package:${ctx.packageName}")' in UPD,
   "must open ACTION_MANAGE_UNKNOWN_APP_SOURCES with package:<this app>")
op = body(UPD, "fun openInstallPermission", "// [P004]")
ok("ACTION_SECURITY_SETTINGS" in op and "catch" in op, "fallback to ACTION_SECURITY_SETTINGS missing")
ok("FLAG_ACTIVITY_NEW_TASK" in op, "service context needs NEW_TASK")

# ---------- 2. Play Protect ----------
ok('If Google Play Protect says \\"App blocked\\" or \\"Unsafe app\\", tap More details, "' in IP
   and "then Install anyway (or Install without scanning). SINNOGRAM is safe; it is just not from the Play Store." in IP,
   "Play Protect message wrong")
ok("fun showTipBeforeInstall" in IP and "playProtectTipHidden" in IP and "playProtectTipHidden" in PR,
   "tip + persisted Don't show again missing")
ok('PP_DONT_SHOW = "Don\'t show again"' in IP and "setNeutralButton(PP_DONT_SHOW" in IP, "Don't show again button missing")
ok("playProtectTipHidden = true" in IP, "Don't show again must persist")
ok("if (Prefs(ctx).playProtectTipHidden) return" in body(IP, "fun showTipBeforeInstall", "fun showBlocked"),
   "hidden tip must not show")
ver = body(UP, "fun verifying", "fun blockedByPlayProtect")
ok("showTipBeforeInstall" in ver, "tip must show when verifying (right before commit)")
dl = body(UPD, "fun downloadAndInstall", "// GitHub download links")
ok(dl.find("UpdateProgress.verifying") < dl.find("session.commit"), "tip must come before session.commit")
ok("update_play_protect_note" in UP and "InstallPrompts.PP_MESSAGE" in UP, "install-ready UI line missing")
ok("ppNote.visibility" in UP, "note visibility must be driven by paint()")
# blocked handling
ok("STATUS_FAILURE_BLOCKED" in IP and "STATUS_FAILURE_BLOCKED" in UPD, "STATUS_FAILURE_BLOCKED not handled")
ok("fun looksLikePlayProtect" in IP and 'contains("play protect")' in IP and 'contains("verify_apps")' in IP,
   "Play-Protect-looking failure detection missing")
hs = body(UP, "fun handleInstallerStatus", "// Attach a status block")
ok("looksLikePlayProtect" in hs and "blockedByPlayProtect" in hs, "installer status must reach blockedByPlayProtect")
ok("STATUS_FAILURE_ABORTED" in hs.split("looksLikePlayProtect")[0], "a user cancel (ABORTED) must not count as blocked")
bl = body(UP, "fun blockedByPlayProtect", "fun installing")
ok("blocked = true" in bl and "InstallPrompts.showBlocked" in bl and "Phase.FAILED" in bl, "blocked state/dialog missing")
sb = body(IP, "fun showBlocked", "fun onResume")
ok("setPositiveButton(PP_RETRY" in sb and "UpdateProgress.retry" in sb, "blocked dialog needs Retry -> retry")
ok("PP_MESSAGE" in sb, "blocked dialog must show the guidance")
rt = body(UP, "fun retry", "fun start")
ok("installLatest" in rt, "retry must re-run installLatest")
ok("blocked = false" in UP and UP.count("blocked = false") >= 2, "failed()/cancelled() must clear blocked")
ok("Phase.FAILED -> if (s.blocked)" in UP, "line() must show the Play Protect text when blocked")
# pure-logic mirror of looksLikePlayProtect
def looks(status, msg):
    m = (msg or "").lower()
    return status == 2 or any(x in m for x in ("play protect", "verify_apps", "verification_failure", "blocked", "unsafe"))
ok(looks(2, None) and looks(1, "INSTALL_FAILED_VERIFICATION_FAILURE") and looks(1, "Blocked by Play Protect"), "blocked cases")
ok(not looks(3, "INSTALL_FAILED_ABORTED: User rejected") and not looks(4, "Incompatible"), "non-blocked cases")

# ---------- 3. release notes ----------
a030 = RN[RN.find("A030 –"):]
ok(RN.find("A030 –") >= 0, "A030 release notes section missing")
ok("More details" in a030[:900] and "Install anyway" in a030[:900], "Play Protect steps must be at the top of the A030 notes")
ok("More details" in RN[:1200] and "Install anyway" in RN[:1200], "Play Protect steps must stay at the top of the newest notes")

# ---------- A029 regressions ----------
ok("fun resumeIfAllowed" in UP and "resumeInstallWhenAllowed" in UP and "resumeInstallWhenAllowedAt" in UP, "A029 resume lost")
ok("UpdateProgress.reconcile(a)" in APP and "resumeIfAllowed(ctx)" in body(UP, "fun reconcile", "// A029"), "resume on activity resume lost")
ok("NEED_PERMISSION" in UP and "Install unknown apps is still off" in UP, "NEED_PERMISSION state lost")
rs = body(UP, "fun resumeIfAllowed", "// Remember which release")
ok("installLatest(ctx, known)" in rs and "canInstall" in rs and "RESUME_INSTALL_MS" in rs, "resume must call installLatest when allowed")
ok("UpdateProgress.installLatest(this, rel)" in SETT and "UpdateProgress.start(this, rel)" not in SETT,
   "A029: Check for update -> Update via installLatest")
ok("STARTING" in body(UP, "fun installLatest", "fun retry") and "Starting download" in UP, "A029: STARTING first")
ok('.setNegativeButton("Later")' in SETT and "UpdateCheck.later(this)" in SETT and "build()" in body(SETT, '.setNegativeButton("Later")', "show()"),
   "A029: Later must call UpdateCheck.later + build()")
ok("updateDismissed" in CHK, "A029: later() dismiss lost")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_install_prompts.py")
