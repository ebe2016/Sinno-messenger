#!/usr/bin/env python3
"""A066 – Phase 1 tidy-up: Home photo fix, issue history, blueprint colours, back / TalkBack / large text / 360 dp.
Mirrors IssueLog.kt and NavShell additions. Run: python3 tools/test_tidy_a066.py"""
import json, pathlib, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

IL, NS, FB, PR, MA, HT = (R(n) for n in ("IssueLog.kt", "NavShell.kt", "FloatingBubble.kt", "Prefs.kt", "MainActivity.kt", "HelpTexts.kt"))

# ---- model of IssueLog ----
MAXN, DED = 60, 10 * 60_000
def add(lst, e):
    last = next((x for x in lst if x["k"] == e["k"]), None)
    if last and last["x"] == e["x"] and e["t"] - last["t"] < DED: return lst
    return ([e] + lst)[:MAXN]
def is_open(rep, dis): return rep > 0 and rep > dis
def cause(line): return line.removeprefix("Photo not read:").strip()
def fix_label(f): return {"perm": "Open photo permission settings", "autodl": "Open WhatsApp storage settings"}.get(f, "Show the full reason")
T = 1_800_000_000_000
h = []
h = add(h, dict(t=T, k="photo", x="a")); h = add(h, dict(t=T + 60_000, k="photo", x="a"))
ok(len(h) == 1, "the same problem within 10 minutes is kept once")
h = add(h, dict(t=T + 11 * 60_000, k="photo", x="a")); h = add(h, dict(t=T + 1, k="group", x="a"))
ok(len(h) == 3 and h[0]["k"] == "group" and h[1]["t"] == T + 11 * 60_000, "newest first; later repeat and other kinds are kept")
for i in range(100): h = add(h, dict(t=T + 20 * 60_000 * (i + 1), k="auto", x=str(i)))
ok(len(h) == 60, "history keeps at most 60 entries")
ok(is_open(T, 0) and not is_open(T, T) and not is_open(T, T + 5) and is_open(T + 9, T) and not is_open(0, 0), "open only while newer than the last Dismiss")
ok(cause("Photo not read: WhatsApp has not saved the photo.") == "WhatsApp has not saved the photo.", "cause = text after 'Photo not read:'")
ok(fix_label("perm").startswith("Open photo permission") and fix_label("autodl").startswith("Open WhatsApp") and fix_label("") == "Show the full reason", "one fix label per cause")

# ---- sources match the model ----
ok("private const val DEDUPE_MS = 10 * 60_000L" in IL and "const val MAX = 60" in IL, "IssueLog constants")
ok("fun isOpen(reportedAt: Long, dismissedAt: Long): Boolean = reportedAt > 0L && reportedAt > dismissedAt" in IL, "IssueLog.isOpen")
ok('ImageUtil.FIX_PERMISSION -> "Open photo permission settings"' in IL and 'ImageUtil.FIX_AUTODOWNLOAD -> "Open WhatsApp storage settings"' in IL, "IssueLog.photoFixLabel")
ok('recordIssue(IssueLog.PHOTO, v, photoStatusFix)' in PR and 'recordIssue(IssueLog.GROUP, line)' in PR and 'recordIssue(IssueLog.AUTO,' in PR, "problems are written to the history where they are reported")
ok('str("issue_history", "[]")' in PR and 'str("issues_dismissed", "{}")' in PR, "two new additive keys; nothing renamed")
# ---- Home ----
home = FB.split("private fun renderHome")[1].split("private fun renderIssues")[0]
ok('"Needs attention"' in home and "IssueLog.isOpen(photoAt, prefs.issueDismissedAt(IssueLog.PHOTO))" in home, "Needs attention lists the photo problem while open")
ok("IssueLog.photoFixLabel(fix), true, { runPhotoFix(fix, line) }" in home and '"Dismiss", false' in home, "photo card: its own single fix action + Dismiss")
ok("IssueLog.photoCause(line)" in home and "SleepSchedule.dateTime(photoAt, prefs)" in home, "photo card shows the cause and the date")
ok("ImageUtil.FIX_PERMISSION -> startAct(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS" in FB and "ImageUtil.FIX_AUTODOWNLOAD ->" in FB, "fix actions are the Quick actions ones")
ok('"Show old issues in history  ›"' in home and 'page = "issues"' in home, "Home link: Show old issues in history")
ok('"issues" -> renderIssues(b)' in FB and 'if (page == "issues") "‹  Back to Home"' in FB, "history page + back label")
ren = FB.split("private fun renderIssues")[1].split("private fun goTab")[0]
ok('"Open" else "Old"' in ren and "IssueLog.parse(prefs.issueHistory)" in ren, "history lists entries tagged Open / Old, newest first")
# ---- colours ----
ok("MINT = 0xFFDDF3EC" in FB and "AMBER = 0xFFB26A00" in FB and "AMBER_TEXT = 0xFF8A5200" in FB and "AMBER_BG = 0xFFFFF4E0" in FB, "teal / mint / amber constants")
def lum(c):
    def f(v):
        v /= 255; return v / 12.92 if v <= .03928 else ((v + .055) / 1.055) ** 2.4
    r, g, b = (c >> 16) & 255, (c >> 8) & 255, c & 255
    return .2126 * f(r) + .7152 * f(g) + .0722 * f(b)
def contrast(a, b):
    la, lb = sorted((lum(a), lum(b)), reverse=True); return (la + .05) / (lb + .05)
ok(contrast(0x8A5200, 0xFFF4E0) >= 4.5, "amber text on amber background ≥ 4.5:1 (%.1f)" % contrast(0x8A5200, 0xFFF4E0))
ok(contrast(0x075E54, 0xDDF3EC) >= 4.5, "dark teal on mint ≥ 4.5:1 (%.1f)" % contrast(0x075E54, 0xDDF3EC))
ok(contrast(0xFFFFFF, 0x075E54) >= 4.5, "white on dark teal ≥ 4.5:1 (%.1f)" % contrast(0xFFFFFF, 0x075E54))
ok("if (on && !mint) Color.WHITE else GREEN_DARK" in FB and "chip(label, tabNow == id, mint = inboxBar || !barShown)" in FB, "mint selected state on Inbox and compact chips")
ok("pill(\"＋  Actions: reply, course link, group check…\", true, dark = true)" in FB and "val v = pill(label, primary, dark = true)" in FB, "dark teal primary buttons on Home and the compact panel")
# ---- accessibility / layout ----
def crowded(w, t): return w < 400 or t >= 18
def stack(t, fs): return t >= 17 or fs >= 1.3
ok(crowded(360, 16) and crowded(411, 20) and not crowded(411, 16), "crowded: 360 dp width or large text")
ok(stack(20, 1) and stack(16, 1.3) and not stack(16, 1), "buttons stack under large text / big system font")
ok("fun crowded(screenWidthDp: Int, textSize: Float): Boolean = screenWidthDp < 400 || textSize >= 18f" in NS and "fun stackButtons(textSize: Float, fontScale: Float): Boolean = textSize >= 17f || fontScale >= 1.3f" in NS, "NavShell helpers match")
ok("HorizontalScrollView" in FB and "c.minWidth = dp(92)" in FB, "tab chips scroll sideways instead of squeezing")
ok("isSelected = on" in FB and "maxLines = 3" in FB, "nav buttons: selected state for TalkBack, three lines for large text")
ok("isAccessibilityHeading = true" in FB, "section titles are TalkBack headings")
ok('contentDescription = "$label, $who"' in FB, "Inbox buttons say which chat (TalkBack)")
ok("if (stack) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT" in FB, "Inbox buttons stack full width under large text")
ok("if (gearOpen || page != null) { goTab(shownTab()); return true }" in FB and "home?.navBack() == true" in MA, "system Back: page → Home, Inbox / Actions → Home, Home → leave")
for k in ("home_history",):
    ok(HT.count('"%s" to' % k) == 2, "help + title for " + k)
ok("it.take(1)" in R("GroupCheck.kt"), "one-group-per-person rule untouched")
sys.exit(1 if FAILED else 0)
