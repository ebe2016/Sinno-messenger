"""A043: a ⚙ beside each Quick actions button and tab heading opening an inline settings panel."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

ok(int(re.search(r"versionCode = (\d+)", (ROOT / "app/build.gradle.kts").read_text()).group(1)) >= 43, "version at least A043")

# one panel open at a time (mirror of QuickGearPanels.nextOpen)
def next_open(cur, tapped): return None if cur == tapped else tapped
assert next_open(None, "reply") == "reply"
assert next_open("reply", "reply") is None          # tap again collapses
assert next_open("reply", "group") == "group"       # opening another closes the first

Q = R("QuickGearPanels.kt")
B = R("FloatingBubble.kt")
for pid in ["tab_quick", "tab_officer", "tab_waiting", "reply", "course", "pause", "sleep", "officer", "group", "auto"]:
    ok(f'"{pid}" to (' in Q, "panel defined: " + pid)
ok("fun nextOpen(current: String?, tapped: String): String? = if (current == tapped) null else tapped" in Q, "toggle rule")

# every panel uses the same prefs as Settings (no new keys)
for need in ["prefs.autoSendScreen", "prefs.setReplyDelay", "prefs.quoteNotLatest", "prefs.courseNotes",
             "prefs.pauseChatMinutes", "prefs.pauseAfterManualReply", "prefs.pauseMinutes", "prefs.sleepEnabled",
             "prefs.sleepStart", "prefs.sleepEnd", "prefs.quietOn", "prefs.quietStart", "prefs.quietEnd",
             "prefs.confirmClear", "prefs.keepAnsweredHours", "prefs.hideGroupsFromWaiting", "prefs.groups",
             "prefs.setQuickAction", "prefs.checkInviteAfterReply", "prefs.inviteIfNotJoined",
             "prefs.groupCheckName", "prefs.groupInviteLink", "prefs.groupInviteTemplate", "prefs.maxPerHour"]:
    ok(need in Q, "panel reuses pref: " + need)
ok(not re.search(r"\bput\(", Q) and "getSharedPreferences" not in Q, "no duplicate pref storage in panels")
ok("UiKit.dropdown" in Q and "RadioButton" not in Q and "radioCard" not in Q, "dropdowns, not radios")
ok("SectionSave(ctx)" in Q and "✔ Done" in Q and "saveBtn.performClick()" in Q, "Save + Done behaviour")
ok("GroupInvitePolicy.MODE_OPTIONS" in Q and "Default group" in Q, "group panel has the if-not-in-group dropdown")
ok("confirmAutomatic" in Q, "Automatic send mode is confirmed")

# bubble wiring
ok("private var quickGear: String? = null" in B, "single open-panel state")
ok("QuickGearPanels.nextOpen(quickGear, id)" in B, "toggle uses the rule")
ok("val pad = (touch - 16) / 2" in B and "touch: Int = 40" in B and "contentDescription = desc" in B, "A045: 16dp gear glyph in a 40dp touch area, with description")
ok("touch = 36" in B and "Gravity.TOP or Gravity.END" in B and "tabGears" not in B, "A045: tab gear in the chip corner, no separate gear row")
for gid, desc in [("reply", "SINNO reply and Reply now settings"), ("course", "Send course link settings"),
                  ("pause", "Pause AI settings"), ("sleep", "Sleep and quiet hours settings"),
                  ("officer", "Officer list settings"), ("group", "Check WhatsApp group settings"),
                  ("auto", "Auto-reply settings")]:
    ok(f'"{gid}", "{desc}"' in B, "gear beside button: " + gid)
ok('"$name settings"' in B and '"quick" -> "Quick actions"' in B, "tab heading gears")
for gid in ["course", "pause", "sleep", "officer", "group", "reply"]:
    ok(f'addGearPanel(b, "{gid}")' in B, "panel directly under: " + gid)
ok('addGearPanel(b, "tab_${prefs.panelTab}")' in B, "tab panel under tab gears")
ok("quickGear = null; setPanelFocusable(sleepNowOpen)" in B, "switching tab folds the panel")
ok("NEEDS_KEYBOARD" in B, "bubble focusable while a typed-field panel is open")
# buttons with no settings get no gear
ok("gearRow(shareBtn" not in B and 'gearRow(wake' in B, "no gear on Stop / Share report")
ok('"quick_gear"' in R("HelpTexts.kt"), "help text for gears")
print("PASS test_quick_gears.py")
