"""A027: bottom-right resize grip on the floating and half-screen panel."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
B = (ROOT / "app/src/main/java/tz/sinnovate/messenger/FloatingBubble.kt").read_text()
P = (ROOT / "app/src/main/java/tz/sinnovate/messenger/Prefs.kt").read_text()
D = (ROOT / "app/src/main/res/drawable/ic_resize.xml").read_text()

fail = []
def ok(cond, msg):
    if not cond: fail.append(msg)

ok("ic_resize" in B, "grip must use ic_resize")
ok("M22,22H20V20H22V22" in D, "ic_resize should be the diagonal dotted corner arrow")
ok('contentDescription = "Drag to resize"' in B, "grip needs an accessible name")
ok('m == "float" || m == "half"' in B.replace(" ", "") or '(m == "float" || m == "half")' in B,
   "grip must show in float and half (cycle + presets)")
# size at least 32dp
m = re.search(r"addView\(grip,\s*LinearLayout\.LayoutParams\(dp\((\d+)\),\s*dp\((\d+)\)\)\)", B)
ok(m and int(m.group(1)) >= 32 and int(m.group(2)) >= 32,
   f"grip must be at least 32dp, found {m.groups() if m else 'none'}")
ok("fun resizeWith" in B, "resizeWith missing")
ok("safeUpdate(window, lp)" in B, "drag must update WindowManager LayoutParams live")
ok("coerceIn" in B[B.find("fun resizeWith"):B.find("fun resizeWith")+2000], "size must be clamped")
ok("prefs.panelW" in B and "prefs.panelH" in B, "float size must be saved")
ok("prefs.halfH" in B and "prefs.halfW" in B and "var halfW" in P, "half size must be saved and restored")
# grip is not on the bubble / icon
icon_sec = B[B.find("fun showBubble"):B.find("fun showBubble")+1500] if "fun showBubble" in B else ""
ok("ic_resize" not in icon_sec and "resizeWith(grip" not in icon_sec,
   "grip drag must not be a tap on the icon")
ok("resizeWith(grip" in B, "grip must be wired to resizeWith")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_resize_grip.py")
