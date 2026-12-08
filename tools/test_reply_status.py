"""A032: Auto-reply title-bar badge is 😴 when off and 😊 when on (AWAKE visible),
tappable to the Auto-reply switch; Sleeping / Quiet hours text badges unchanged."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
K = ROOT / "app/src/main/java/tz/sinnovate/messenger"
def rd(n): return (K / n).read_text()
RS, UI, BUB, HT = rd("ReplyStatus.kt"), rd("UiKit.kt"), rd("FloatingBubble.kt"), rd("HelpTexts.kt")
PREF = rd("Prefs.kt")
GR = (ROOT / "app/build.gradle.kts").read_text()

fail = []
def ok(c, m):
    if not c: fail.append(m)
def body(src, a, b=None):
    i = src.find(a)
    if i < 0: return ""
    if b is None: return src[i:]
    j = src.find(b, i + 1)
    return src[i:j] if j > i else src[i:]

ok(re.search(r'versionCode = (\d+)', GR) and int(re.search(r'versionCode = (\d+)', GR).group(1)) >= 32, "version must be at least A032 (versionCode 32)")

# ---- emoji per state (of()) ----
ok('EMOJI_AUTO_OFF = "😴"' in RS and 'EMOJI_AUTO_ON = "😊"' in RS, "emoji constants")
ok('DESC_AUTO_OFF = "Auto-reply off: messages recorded, not answered"' in RS, "off content description")
ok('DESC_AUTO_ON = "Auto-reply on"' in RS, "on content description")
ofb = body(RS, "fun of(", "fun nextChangeAt")
ok("Kind.SLEEPING" in ofb and '"Sleeping"' in ofb and '"status_sleeping"' in ofb, "Sleeping state unchanged")
ok("Kind.QUIET" in ofb and '"Quiet hours"' in ofb and '"status_quiet"' in ofb, "Quiet hours state unchanged")
# priority: Sleeping, then Quiet, then Auto off, then Awake
ok(ofb.find("SleepSchedule.isSleeping") < ofb.find("SleepSchedule.inQuietHours") < ofb.find("!prefs.enabled"),
   "priority must stay Sleeping, then Quiet hours, then Auto-reply off")
ok("EMOJI_AUTO_OFF" in ofb and '"status_auto_off"' in ofb and "Kind.AUTO_OFF" in ofb, "AUTO_OFF uses 😴")
ok("EMOJI_AUTO_ON" in ofb and '"status_auto_on"' in ofb and "Kind.AWAKE" in ofb, "AWAKE uses 😊")
ok('"Auto off"' not in RS, "the Auto off text must be gone")

# ---- AWAKE visible (no longer GONE) ----
paint = body(RS, "fun paint()", "box.setOnClickListener")
ok("Kind.AWAKE" in paint or "st.kind == Kind.AUTO_OFF || st.kind == Kind.AWAKE" in paint, "paint handles AWAKE")
ok("box.visibility = View.GONE" not in paint, "AWAKE/AUTO_OFF must not hide the badge")
ok("box.visibility = View.VISIBLE" in paint, "badge stays visible")
ok("lab.text = st.label" in paint and "TextScale.sp" in paint, "emoji uses of() label and TextScale")
ok("DESC_AUTO_ON" in paint and "DESC_AUTO_OFF" in paint, "content descriptions applied in paint")
# Sleeping / Quiet hours text pills unchanged
ok('compact && st.kind == Kind.QUIET -> "Quiet"' in paint, "compact Quiet label unchanged")
ok("R.drawable.ic_moon" in paint and "R.drawable.ic_quiet" in paint, "Sleeping / Quiet icons unchanged")
ok("0xFFFFE082" in paint and "0xFFBBDEFB" in paint, "Sleeping / Quiet colours unchanged")
ok("st.label" in body(paint, "lab.text = label", "box.contentDescription") or 'box.contentDescription = st.label' in paint,
   "Sleeping / Quiet contentDescription stays the text label")

# ---- taps route to the Auto-reply switch ----
click = body(RS, "box.setOnClickListener", "watch(box)")
ok("onTap(of(Prefs(ctx)).kind)" in click, "every kind, including AWAKE, must be tappable")
ok("if (k != Kind.AWAKE) onTap(k)" not in RS, "AWAKE must no longer be ignored on tap")
op = body(RS, "fun openSetting", "fun refresh")
ok('SettingsActivity.openFilter(ctx, TabSettings.FILTER_WAITING, "send")' in op, "openSetting goes to Waiting / send")
ok("Kind.AUTO_OFF, Kind.AWAKE" in op or ("Kind.AWAKE" in op and "FILTER_WAITING" in op.split("Kind.AWAKE")[1][:200]
    and "FILTER_WAITING" in op.split("Kind.AUTO_OFF")[-1][:200]),
   "both AUTO_OFF and AWAKE open the Auto-reply switch")
ok("Kind.SLEEPING -> SettingsActivity.openAppSettings(ctx, \"sleep\")" in op, "Sleeping tap opens App settings (A052)")
ok("Kind.QUIET -> SettingsActivity.openAppSettings(ctx, \"quiet\")" in op, "Quiet hours tap opens App settings (A052)")

# main screen title bar uses openSetting (compact = false)
ok("ReplyStatus.badge(act, compact = false)" in UI and "ReplyStatus.openSetting(act, kind)" in UI,
   "main screen top bar uses openSetting")
# floating bubble (compact = true) uses openGear("send") for both emoji states
bb = body(BUB, "ReplyStatus.badge(ctx, compact = true)", "statusChip")
ok("openGear(\"send\")" in bb, "bubble AUTO_OFF/AWAKE must openGear(send)")
ok("Kind.AUTO_OFF, Kind.AWAKE" in bb or (bb.count('openGear("send")') >= 1 and "Kind.AWAKE" in bb
    and "openGear(\"send\")" in bb[bb.find("Kind.AWAKE")-80:bb.find("Kind.AWAKE")+80]),
   "bubble AWAKE tap must open the Auto-reply switch")
ok("Kind.SLEEPING, ReplyStatus.Kind.QUIET -> openGear(\"sleep\")" in bb, "bubble Sleeping / Quiet taps unchanged")
ok("Kind.AWAKE -> { }" not in BUB, "bubble must not ignore AWAKE taps")

# ---- live update when the switch changes ----
ok("ReplyStatus.notifyChanged()" in PREF, "Prefs still notifies the badge")
en = body(PREF, "var enabled: Boolean", "var coexistActive")
ok("ReplyStatus.notifyChanged()" in en, "flipping Auto-reply must live-update the badge")
ok("fun notifyChanged" in RS and "watch(box)" in RS, "badge watches and repaints")

# ---- HelpTexts / info-mode ----
ok('"status_auto_on"' in HT and "😊" in HT, "status_auto_on help entry")
ok('"status_auto_off"' in HT and "😴" in HT, "status_auto_off help mentions the off emoji")
ok('"status_sleeping"' in HT and '"status_quiet"' in HT, "Sleeping / Quiet help kept")
ok("Tap" in HT[HT.find('"status_auto_on"'):HT.find('"status_auto_on"')+400], "on-help should say the badge is tappable")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_reply_status.py")
