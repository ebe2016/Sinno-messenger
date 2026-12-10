#!/usr/bin/env python3
"""A072 – pull-down update panel below the fixed header. Mirrors PullUpdate.kt (gesture state logic) and checks the
wiring of UpdatePullScrollView, UpdatePullPanel and FloatingBubble. Run: python3 tools/test_pull_update_a072.py"""
import re, pathlib, sys

root = pathlib.Path(__file__).resolve().parent.parent
src = root / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (src / n).read_text()
PU, SV, PN, FB, HT = R("PullUpdate.kt"), R("UpdatePullScrollView.kt"), R("UpdatePullPanel.kt"), R("FloatingBubble.kt"), R("HelpTexts.kt")
fails = []
def ok(c, m):
    if not c: fails.append(m)

def const(name):
    m = re.search(r"const val %s = ([0-9.]+)[fL]?" % name, PU)
    return float(m.group(1)) if m else None
TH, MX, RES, PAST = const("THRESHOLD_DP"), const("MAX_DP"), const("RESISTANCE"), const("PAST_THRESHOLD")
ok(TH == 96 and MX == 160 and RES == 0.5 and PAST == 0.4, "constants 96 dp / 160 dp / 0.5 / 0.4")
ok(const("UP_TO_DATE_MS") == 2500, "up to date collapses after 2.5 s")

def damp(drag, th, mx):
    if drag <= 0: return 0.0
    raw = drag * RES
    h = raw if raw <= th else th + (raw - th) * PAST
    return min(h, mx)
def on_release(h, th): return "OPEN" if h >= th else "COLLAPSE"
def reveal(h, th): return 1.0 if th <= 0 else max(0.0, min(1.0, h / th))
def should_start(enabled, hidden, top_down, top_now, dx, dy, slop):
    return enabled and hidden and top_down and top_now and dy > slop and dy > abs(dx) * 1.5
def show(checking, up_to_date, err, started, phase):
    if checking: return "CHECKING"
    if err is not None: return "ERROR"
    if up_to_date: return "UP_TO_DATE"
    if not started: return "PROMPT"
    if phase in ("FAILED", "CANCELLED"): return "ERROR"
    if phase == "NEED_PERMISSION": return "NEED_PERMISSION"
    if phase == "INSTALLED": return "INSTALLED"
    return "PROGRESS"

# resistance / threshold / cap (dp units are fine for the mirror)
ok(damp(-20, TH, MX) == 0 and damp(100, TH, MX) == 50, "panel moves half as far as the finger")
ok(damp(192, TH, MX) == 96, "192 dp of finger = threshold")
ok(96 < damp(250, TH, MX) < 125, "damped past the threshold")
ok(damp(5000, TH, MX) == MX, "capped at 160 dp")
ok(all(damp(a, TH, MX) <= damp(a + 10, TH, MX) for a in range(0, 1000, 10)), "monotonic (smooth)")

# release: below threshold collapses, past threshold stays open, release never installs
ok(on_release(damp(150, TH, MX), TH) == "COLLAPSE", "short pull collapses")
ok(on_release(95.9, TH) == "COLLAPSE" and on_release(96, TH) == "OPEN" and on_release(MX, TH) == "OPEN", "threshold")
ok(re.search(r"enum class Release \{ OPEN, COLLAPSE \}", PU) is not None, "release has only OPEN / COLLAPSE")
rel = PN[PN.find("fun release()"):PN.find("private fun animateTo")]
ok("PullUpdate.onRelease(height.toFloat(), threshold)" in rel and "openNow()" in rel and "collapse()" in rel, "release opens or collapses")
ok(not re.search(r"install|onInstall|fetchLatest|UpdateProgress", rel, re.I), "release() never installs or checks")
op = PN[PN.find("private fun openNow"):PN.find("fun collapse()")]
ok(not re.search(r"onInstall|installLatest|fetchLatest", op), "opening never installs")
ok(not re.search(r"installLatest|fetchLatest|onInstall|retry\(", SV), "the scroll gesture never installs")
ok(PN.count("UpdateProgress.installLatest(") == 1 and PN.count("onInstall()") == 3, "install only from Install / Retry buttons")
ok('button("Install", true) { onInstall() }' in PN and 'button("Retry", true) { onInstall() }' in PN, "Install and Retry buttons")
ok('button("Cancel", false) { collapse() }' in PN, "Cancel collapses")

# start of a pull
ok(should_start(True, True, True, True, 2, 20, 8), "clear downward pull at the top starts")
ok(not should_start(True, True, False, True, 0, 40, 8), "not when the page was scrolled at touch-down")
ok(not should_start(True, True, True, False, 0, 40, 8), "not when the page is no longer at the top")
ok(not should_start(True, True, True, True, 30, 20, 8), "sideways swipes are left alone")
ok(not should_start(True, True, True, True, 0, 5, 8), "tiny moves (taps) are left alone")
ok(not should_start(False, True, True, True, 0, 40, 8), "not when disabled (Info mode, locked)")
ok(not should_start(True, False, True, True, 0, 40, 8), "not while the panel is open")
ok(reveal(48, TH) == 0.5 and reveal(200, TH) == 1.0, "gradual reveal")

# what the panel shows
ok(show(False, False, None, False, "IDLE") == "PROMPT", "prompt")
ok(show(True, False, None, False, "IDLE") == "CHECKING", "checking")
ok(show(False, True, None, False, "IDLE") == "UP_TO_DATE", "up to date")
ok(show(False, False, "timeout", False, "IDLE") == "ERROR", "check error")
ok(show(False, False, None, True, "DOWNLOADING") == "PROGRESS" and show(False, False, None, True, "INSTALLING") == "PROGRESS", "progress")
ok(show(False, False, None, True, "FAILED") == "ERROR" and show(False, False, None, True, "NEED_PERMISSION") == "NEED_PERMISSION", "failed / permission")
ok(show(False, False, None, True, "INSTALLED") == "INSTALLED", "installed")
ok('"Check for updates?"' in PN and "\"You're up to date.\"" in PN, "texts")
ok("main.postDelayed(collapseLater, PullUpdate.UP_TO_DATE_MS)" in PN, "up to date auto-collapses")
ok("UpdateProgress.line(st)" in PN and "st.done * 100 / st.total" in PN, "progress with percentage from the shared install path")
ok("Gravity.CENTER" in PN, "centred")

# wiring: directly below the header, pushes content, existing gestures kept
i_head = FB.find("root.addView(headWrap)"); i_panel = FB.find("root.addView(pullPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))")
i_up = FB.find("root.addView(upHost)"); i_scroll = FB.find("root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))")
ok(0 < i_head < i_panel < i_up < i_scroll, "panel directly below the header, above the page")
ok("panel = { updatePanel }" in FB and "canPull = { !InfoMode.on && !prefs.locked && !updateBusy }" in FB, "scroll wired to the panel")
ok("parent?.requestDisallowInterceptTouchEvent(true)" in SV and "!canScrollVertically(-1)" in SV, "pull only at the top")
ok('"pull_update" to "' in HT and HT.count('"pull_update" to "') == 2, "help text")

if fails:
    print("FAIL"); [print(" -", f) for f in fails]; sys.exit(1)
print("PASS test_pull_update_a072.py")
