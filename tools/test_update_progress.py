"""A027: install progress starts from the first tap and is used by every entry point."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
UP = (ROOT / "app/src/main/java/tz/sinnovate/messenger/UpdateProgress.kt").read_text()
SETT = (ROOT / "app/src/main/java/tz/sinnovate/messenger/SettingsActivity.kt").read_text()
BUB = (ROOT / "app/src/main/java/tz/sinnovate/messenger/FloatingBubble.kt").read_text()
CHK = (ROOT / "app/src/main/java/tz/sinnovate/messenger/UpdateCheck.kt").read_text()
INFO = (ROOT / "app/src/main/java/tz/sinnovate/messenger/AppInfoCards.kt").read_text()
MAN = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
UPD = (ROOT / "app/src/main/java/tz/sinnovate/messenger/Updater.kt").read_text()

fail = []

def ok(cond, msg):
    if not cond:
        fail.append(msg)

# start() must not bail just because installLatest already set STARTING/FETCHING (isBusy)
ok("alreadyRunningDownload" in UP, "start() needs alreadyRunningDownload so STARTING/FETCHING can proceed")
ok("p == Phase.DOWNLOADING || p == Phase.VERIFYING || p == Phase.INSTALLING" in UP.replace("\n", " ").replace(" ", "")
   or ("Phase.DOWNLOADING" in UP and "alreadyRunningDownload" in UP),
   "alreadyRunningDownload must ignore STARTING/FETCHING")
# tighter: isBusy includes STARTING but alreadyRunningDownload must not
busy = re.search(r"val isBusy.*?(?=\n    private fun alreadyRunningDownload|\n    private val io)", UP, re.S)
ard = re.search(r"fun alreadyRunningDownload\(\)[^{]*\{(.*?)\n    \}", UP, re.S)
ok(busy and "Phase.STARTING" in busy.group(0), "isBusy must include STARTING")
ok(ard and "STARTING" not in ard.group(1) and "FETCHING" not in ard.group(1),
   "alreadyRunningDownload must not treat STARTING/FETCHING as a running download")
ok("if (alreadyRunningDownload()) return" in UP, "start() should only skip a running download")

# Immediate status strings
ok("Starting download…" in UP, "missing Starting download… line")
ok("Opening installer…" in UP, "missing Opening installer… line")
ok("Verifying…" in UP, "missing Verifying…")
ok("Phase.STARTING" in UP and "enum class Phase" in UP, "missing STARTING phase")

# fire() is synchronous on the main thread
ok("Looper.myLooper() == Looper.getMainLooper()" in UP, "fire() must run sync on the main thread")

# persist never no-ops with a null-only ctx when appCtx is bound
ok("persist(ctx: Context? = appCtx)" in UP or "persist(ctx: Context? = appCtx)" in UP.replace(" ", ""),
   "persist must fall back to appCtx")
ok("persist(null)" not in UP, "persist(null) no-op must be gone")

# FGS + permissions
ok("UpdateInstallService" in UP and "startForegroundService" in UP, "must start the progress FGS")
ok("UpdateInstallService" in MAN and "foregroundServiceType=\"dataSync\"" in MAN, "FGS not in manifest")
ok("FOREGROUND_SERVICE_DATA_SYNC" in MAN, "missing FGS permission")
ok("NotifyPrompt.ensure" in UP and "requestNotifications" in UP,
   "must prompt for notifications before posting progress")

# Installer status works without Settings in front
ok("InstallStatusReceiver" in UPD and "getBroadcast" in UPD, "commit must go to the broadcast receiver")
ok("InstallStatusReceiver" in MAN, "receiver not in manifest")

# Entry points
ok("UpdateProgress.installLatest(this)" in SETT, "Settings Install must call installLatest")
ok("UpdateProgress.installLatest(this, rel)" in SETT,
   "Check-for-update Update must go through installLatest")
ok("UpdateProgress.start(this, rel)" not in SETT,
   "Check-for-update must not jump straight to start() (skips Starting download…)")
ok("pendingInstall" in SETT and "onNewIntent" in SETT, "launchInstall / onNewIntent must start the flow")
ok("EXTRA_START_INSTALL" in CHK, "update notification must start install, not only re-check")
ok("EXTRA_CHECK_UPDATE" not in CHK or CHK.find("EXTRA_START_INSTALL") >= 0, "update notification extra")
ok("beginInstall" in BUB and "UpdateProgress.installLatest" in BUB, "panel must start the shared flow")
ok("SettingsActivity.launchInstall" not in BUB or "beginInstall" in BUB,
   "overlay must not only launch Settings without starting progress")
# no remaining "minimize(); SettingsActivity.launchInstall" shortcut
ok("minimize(); SettingsActivity.launchInstall" not in BUB.replace("\n", " "),
   "overlay still minimizes and only opens Settings")
ok("UpdateProgress.installLatest(act)" in INFO or "installLatest" in INFO, "App info Install must use installLatest")
ok("UpdateProgress.attachUi" in BUB and "UpdateProgress.attachUi" in SETT, "live attachUi on panel and Settings")

# --- A029: unknown-apps resume, Check for update first frame, Later hides the card ---
ok("resumeInstallWhenAllowed" in UP and "resumeInstallWhenAllowedAt" in UP,
   "must persist resumeInstallWhenAllowed with a timestamp")
ok("RESUME_INSTALL_MS" in UP and "10 * 60_000L" in UP, "resume window should be about 10 minutes")
ok("fun resumeIfAllowed" in UP, "resumeIfAllowed missing")
ok("resumeIfAllowed" in (ROOT / "app/src/main/java/tz/sinnovate/messenger/App.kt").read_text()
   or "resumeIfAllowed" in UP and "fun reconcile" in UP,
   "resume must run on activity resume (App or reconcile)")
ok("Install unknown apps is still off" in UP, "missing still-off status text")
ok("Open setting" in UP and "NEED_PERMISSION" in UP, "Open setting button / NEED_PERMISSION phase missing")
# A030: Install goes through the in-app card first; Accept (acceptInstallPermission) opens the setting
ok("showUnknownAppsOff" in UP and "promptFirst = true" in UP and "InstallPrompts.askPermission" in UP,
   "Install must show the in-app card (A030) before the unknown-apps setting")
ok("Updater.openInstallPermission(ctx)" in UP[UP.find("fun acceptInstallPermission"):UP.find("fun declineInstallPermission")],
   "Accept must open the unknown-apps setting")
ok("ACTION_MANAGE_UNKNOWN_APP_SOURCES" in UPD, "must open ACTION_MANAGE_UNKNOWN_APP_SOURCES")
# must not leave STARTING when canInstall is false
inst = UP[UP.find("fun installLatest"):UP.find("fun retry")]
ok("canInstall" in inst and "STARTING" in inst, "installLatest still handles canInstall")
ok("showUnknownAppsOff" in inst and "Phase.STARTING" in inst,
   "installLatest should branch canInstall before/instead of leaving STARTING")
# after !canInstall it must not only set STARTING and return
ok("showUnknownAppsOff" in inst and "return" in inst,
   "blocked canInstall must show the card and return without starting a stuck spinner")
ok("markResumeInstall" in UP[UP.find("fun acceptInstallPermission"):UP.find("fun declineInstallPermission")],
   "Accept must set the resume flag (resumeInstallWhenAllowed)")
ok("Phase.NEED_PERMISSION" in UP and "spin.visibility = View.GONE" in UP,
   "NEED_PERMISSION must not keep the starting spinner")

ok("UpdateCheck.later(this)" in SETT, "Check for update Later must call UpdateCheck.later")
ok('setNegativeButton("Later", null)' not in SETT, "Check for update Later must not be a no-op")
ok("updateDismissed" in CHK and "cancel(NOTIF_ID)" in CHK, "later() must dismiss the card and cancel the notification")
ok("refreshUpdateUi" in CHK or "refreshUpdateBanner" in CHK, "later() should refresh the banner")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_update_progress.py")
