"""A028: minimize on the full-screen (embedded) title bar goes to icon-only."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
B = (ROOT / "app/src/main/java/tz/sinnovate/messenger/FloatingBubble.kt").read_text()
S = (ROOT / "app/src/main/java/tz/sinnovate/messenger/WaListenerService.kt").read_text()
H = (ROOT / "app/src/main/java/tz/sinnovate/messenger/HelpTexts.kt").read_text()

fail = []
def ok(cond, msg):
    if not cond: fail.append(msg)

ok("R.drawable.ic_minimize" in B, "must use ic_minimize")
# The button is added on the header unconditionally (including embedded = true)
ok("head.addView(minBtn)" in B, "minimize must be added to the header")
ok("if (!embedded) head.addView(minBtn)" not in B,
   "minimize must also appear in the full-screen (embedded) title bar")
ok("fun minimizeFromHeader" in B and "leaveFullScreenToIcon" in B, "full-screen minimize path missing")
ok("fun leaveToIcon" in B and "fun minimizeOverlayToIcon" in S,
   "overlay must fold to the icon-only cycle state")
ok("goIconOnly" in B and "cycleHalf = false" in B, "must reach the icon-only cycle state")
ok("moveTaskToBack" in B and "prefs.bubbleOn" in B[B.find("leaveFullScreenToIcon"):B.find("leaveFullScreenToIcon")+800]
   and "canOverlay" in B[B.find("leaveFullScreenToIcon"):B.find("leaveFullScreenToIcon")+800],
   "if the icon is off or overlay permission is missing, moveTaskToBack")
# does not stop services
chunk = B[B.find("leaveFullScreenToIcon"):B.find("leaveFullScreenToIcon")+900]
ok("stopSelf" not in chunk and "bubble?.stop" not in chunk,
   "minimize must not stop a service")
ok("minimizeOverlayToIcon" in S and "leaveToIcon" in S,
   "service helper must only fold the overlay, not stop the listener")
ok('InfoMode.mark(minBtn, "header_min")' in B, "InfoMode mark missing")
ok('"header_min"' in H and "full-screen" in H.split('"header_min"')[1][:800].lower(),
   "header_min help text should mention the full-screen app")
# still at the far right: added after profile and other header buttons, last before headWrap
# (minBtn is the last head.addView before headWrap)
head = B[B.find("val minBtn"):B.find("val headWrap")]
ok("head.addView(minBtn)" in head and head.rfind("head.addView") == head.rfind("head.addView(minBtn)"),
   "minimize should sit at the far right of the header")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_header_min.py")
