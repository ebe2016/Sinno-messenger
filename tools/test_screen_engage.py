"""A027: SINNO replies on a waiting chat opened in WhatsApp when RemoteInput is gone."""
import pathlib, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
L = (ROOT / "app/src/main/java/tz/sinnovate/messenger/WaListenerService.kt").read_text()
B = (ROOT / "app/src/main/java/tz/sinnovate/messenger/FloatingBubble.kt").read_text()
A = (ROOT / "app/src/main/java/tz/sinnovate/messenger/WaAccessibilityService.kt").read_text()
M = (ROOT / "app/src/main/java/tz/sinnovate/messenger/ManualReplyWatch.kt").read_text()

fail = []
def ok(cond, msg):
    if not cond: fail.append(msg)

ok("viaScreen" in L, "Pending.viaScreen missing")
ok("fun engageOpenWaiting" in L, "engageOpenWaiting missing")
ok("fun replyNowOnScreen" in L, "replyNowOnScreen missing")
ok("fun sendViaScreen" in L, "sendViaScreen missing")
ok("fillAndSend" in L, "must deliver through fillAndSend")
ok("prefs.autoSendScreen" in L and "pressSend" in L, "Send only in Automatic mode")
ok("SINNO is replying…" in L and "SINNO is replying…" in B, "visible SINNO is replying… status")
ok('pill(' in B and "Reply now" in B and "replyNowOpen" in B, "Reply now button missing on the panel")
ok("skipReason" in L and "engageOpenWaiting" in L, "engage must consult skipReason")
# replyNowOnScreen also calls skipReason and does not use force=true to bypass it
idx = L.find("fun replyNowOnScreen")
chunk = L[idx:idx+1800]
ok("skipReason" in chunk, "Reply now must respect skipReason")
ok("force = false" in chunk or ("force = overrideQuiet" in chunk and "replyNowOnScreen(onDone, false)" in chunk
    and 'it.contains("quiet") || it.contains("sleep")' in chunk), "Reply now must not bypass skipReason with force (A045: only Reply to all may pass quiet hours / sleep)")
ok("approvedByTap = true" in chunk, "Reply now is a tap approval for groups")
ok("blockGroupSend" in L, "hard group guard must still run before send")
ok("canSendViaScreen" in L and "CanceledException" in L, "cancelled RemoteInput must fall back to the screen")
ok("REASON_CLICK" in L and "engageOpenWaiting" in L, "opening the notification must try the on-screen path")
ok("main.postDelayed({ engageOpenWaiting() }, 800L)" in L,
   "onNotificationRemoved must schedule engageOpenWaiting")
ok("onOpenChatMaybeChanged" in A, "accessibility window change must notify the listener")
ok("onOpenChatMaybeChanged" in M, "opening a Waiting row must try the on-screen path")
ok("userTyping" in L and "backOffUserTyped" in L and "replied by you" in L,
   "user typing must back off and mark replied by you")
ok("isLive" in L and "working.containsKey" in L, "must not double-send if a reply is already in flight")
ok("FollowUp.mergeVisible" in L, "must merge on-screen messages with stored history")
# guards named in the brief appear in skipReason, which engage/replyNow call
for name in ("ignore list", "quiet hours", "hourly reply", "paused"):
    ok(name in L, f"skipReason missing {name}")
ok("SleepSchedule.skipNote" in L, "sleep must be in skipReason")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_screen_engage.py")
