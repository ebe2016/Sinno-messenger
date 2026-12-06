"""A028: in-app notification-permission dialog and no raw posts when blocked."""
import pathlib, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
NP = (ROOT / "app/src/main/java/tz/sinnovate/messenger/NotifyPrompt.kt").read_text()
UP = (ROOT / "app/src/main/java/tz/sinnovate/messenger/UpdateProgress.kt").read_text()
HL = (ROOT / "app/src/main/java/tz/sinnovate/messenger/HomeLaunch.kt").read_text()
LN = (ROOT / "app/src/main/java/tz/sinnovate/messenger/LockNotify.kt").read_text()
UC = (ROOT / "app/src/main/java/tz/sinnovate/messenger/UpdateCheck.kt").read_text()
APP = (ROOT / "app/src/main/java/tz/sinnovate/messenger/App.kt").read_text()
PR = (ROOT / "app/src/main/java/tz/sinnovate/messenger/Prefs.kt").read_text()

fail = []
def ok(cond, msg):
    if not cond: fail.append(msg)

ok("Allow notifications for SINNOGRAM?" in NP, "dialog title/text missing")
ok('setPositiveButton("Yes"' in NP and 'setNegativeButton("No"' in NP, "Yes/No buttons missing")
ok("notifPermissionAsked" in NP and "notifPermissionAsked" in PR, "never-asked flag missing")
ok("requestPermissions" in NP and "POST_NOTIFICATIONS" in NP, "Yes must request POST_NOTIFICATIONS when never asked")
ok("ACTION_APP_NOTIFICATION_SETTINGS" in NP and "EXTRA_APP_PACKAGE" in NP,
   "must open app notification settings")
ok("ACTION_CHANNEL_NOTIFICATION_SETTINGS" in NP and "EXTRA_CHANNEL_ID" in NP,
   "disabled channel must open channel settings")
ok("ACTION_APPLICATION_DETAILS_SETTINGS" in NP, "fallback to application details missing")
ok("areNotificationsEnabled" in NP, "must check areNotificationsEnabled()")
ok("IMPORTANCE_NONE" in NP, "must treat a disabled channel as blocked")
ok("declinedThisSession" in NP and "notifPromptDay" in NP and "notifPromptDay" in PR,
   "session and once-per-day limits missing")
ok("triggered" in NP, "user-triggered actions must be able to show the dialog again")
ok("Notifications on ✓" in NP or 'ENABLED_TOAST = "Notifications on ✓"' in NP,
   "missing Notifications on ✓")
ok("fun onResume" in NP and "NotifyPrompt.onResume" in APP,
   "must re-check on return to the app")
ok("fun launchForPrompt" in NP and "EXTRA_SHOW" in NP,
   "service path must try a launch-allowed open")
ok("if (!allowed) return" in UP or "if (!allowed) return" in UP.replace(" ", ""),
   "UpdateProgress must not post raw when blocked")
ok("NotifyPrompt.ensure" in UP and "NotifyPrompt.ensure" in HL and "NotifyPrompt.ensure" in LN
   and "NotifyPrompt.ensure" in UC,
   "install, fallback, auto-reply status and update-ready must go through NotifyPrompt")
ok("triggered = true" in HL, "floating-tap fallback is a user-triggered prompt")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_notify_prompt.py")
