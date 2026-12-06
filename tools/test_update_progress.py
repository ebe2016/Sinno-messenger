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
ok("UpdateProgress.start(this, rel)" in SETT, "Check-for-update path must still call start()")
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

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_update_progress.py")
