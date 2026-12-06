"""A040: one switch to check GROUP 2 after each reply and invite if not joined.
Mirrors GroupInvitePolicy.kt and the wiring in Prefs, GroupCheck, GroupAddAfterReply,
SetupScan, Settings and Quick actions. Static test (no Android runtime)."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"

def read(name):
    return (SRC / name).read_text()

POLICY = read("GroupInvitePolicy.kt")
PREFS = read("Prefs.kt")
GCHECK = read("GroupCheck.kt")
GADD = read("GroupAddAfterReply.kt")
SETT = read("SettingsActivity.kt")
BUB = read("FloatingBubble.kt")
SCAN = read("SetupScan.kt")
SCAN_UI = read("SetupScanUi.kt")
GRADLE = (ROOT / "app/build.gradle.kts").read_text()

def ok(cond, msg):
    if not cond:
        print("FAIL:", msg)
        sys.exit(1)

# ---- version ----
ok(re.search(r"versionCode = 40", GRADLE) and 'versionName = "A040"' in GRADLE, "A040 versionCode 40")

# ---- policy object ----
ok("Check SINNOVATE INSTITUTE GROUP 2 after each reply – invite if not joined" in POLICY, "switch label")
ok("If the customer is not in the group" in POLICY, "dropdown label")
ok("Send the invite link (don't add)" in POLICY, "mode link")
ok("Try to add, then send link if it fails" in POLICY, "mode add")
ok("Only mark Not joined" in POLICY, "mode mark")
ok('const val LINK = "link"' in POLICY and 'const val ADD = "add"' in POLICY and 'const val MARK = "mark"' in POLICY, "mode ids")

# Mirror of GroupInvitePolicy.toLegacy / fromLegacy / needsInviteLink
def norm_mode(v):
    v = (v or "").lower()
    return v if v in ("add", "mark") else "link"

def to_legacy(on, mode):
    m = norm_mode(mode)
    if not on:
        return False, "off", m != "add", m != "mark"
    if m == "add":
        return True, "auto", False, True
    if m == "mark":
        return True, "auto", True, False
    return True, "auto", True, True  # link: check only + invite on fail

def from_legacy(add_after, post, check_only, invite_on_fail):
    on = add_after or post == "auto"
    if not check_only and invite_on_fail:
        mode = "add"
    elif check_only and not invite_on_fail:
        mode = "mark"
    else:
        mode = "link"
    return on, mode

def needs_link(on, mode):
    return on and norm_mode(mode) != "mark"

# ON + link (the new default choice): check only, send invite, auto post-check, add-after on
assert to_legacy(True, "link") == (True, "auto", True, True)
assert to_legacy(True, None) == (True, "auto", True, True)
# ON + add
assert to_legacy(True, "add") == (True, "auto", False, True)
# ON + mark
assert to_legacy(True, "mark") == (True, "auto", True, False)
# OFF: post off, add-after off; mode kept for when the switch is turned back on
assert to_legacy(False, "link")[0] is False and to_legacy(False, "link")[1] == "off"
assert to_legacy(False, "add")[0] is False

# Migration from older prefs
assert from_legacy(True, "manual", False, True) == (True, "add")  # previous default
assert from_legacy(False, "auto", True, True) == (True, "link")
assert from_legacy(False, "off", True, False) == (False, "mark")
assert from_legacy(False, "manual", False, True) == (False, "add")

assert needs_link(True, "link") is True
assert needs_link(True, "add") is True
assert needs_link(True, "mark") is False
assert needs_link(False, "link") is False

# Kotlin still agrees with the mapping
ok("groupCheckOnly = true, groupInviteOnFail = true" in POLICY, "link maps to checkOnly+invite")
ok("groupCheckOnly = false, groupInviteOnFail = true" in POLICY, "add maps to add+invite")
ok("groupCheckOnly = true, groupInviteOnFail = false" in POLICY, "mark maps to checkOnly no invite")
ok('addAfterAutoReply || postReplyGroupCheck == "auto"' in POLICY, "fromLegacy ON rule")

# Prefs source of truth + migration + sync
ok("var checkInviteAfterReply" in PREFS and "var inviteIfNotJoined" in PREFS, "new prefs")
ok("fun migrateCheckInviteA040" in PREFS and "check_invite_migrated_a040" in PREFS, "one-time migration")
ok("fun applyCheckInviteLegacy" in PREFS and "fun syncCheckInviteFromLegacy" in PREFS, "two-way sync")
ok("migrateCheckInviteA040()" in PREFS, "migration runs in Prefs init")
ok("if (on)" in PREFS and "groupCheckOnly = leg.groupCheckOnly" in PREFS, "off does not rewrite check-only")

# GroupCheck: check-only can still send the invite link
ok("inviteByLinkInChat" in GCHECK, "invite-by-link helper")
ok("if (prefs.groupInviteOnFail)" in GCHECK and "inviteByLinkInChat" in GCHECK, "checkOnly invites when invite-on-fail")
ok("no invite link set" in GCHECK, "empty link fails clearly")
ok('return Row(p.name, "invite sent", "invite already sent in an earlier run")' in GCHECK, "already invited is terminal invite sent")
ok("store.markInvited" in GCHECK and "store.isInvited" in GCHECK, "once per customer")
ok("SleepSchedule.inQuietHours" in GCHECK, "quiet hours on invite-from-check-only")

# Queue: INVITED is finished; checkOnly comes from prefs; quiet hours; isInvited skip
ok('const val INVITED = "INVITED"' in GADD, "INVITED constant")
ok("ADDED, ALREADY_MEMBER, INVITED" in GADD, "INVITED is terminal in shouldAttempt")
ok('"invite sent" -> INVITED' in GADD, "resultOf invite sent")
ok("checkOnly = prefs.groupCheckOnly" in GADD, "queue honours check-only (link/mark vs add)")
ok("SleepSchedule.inQuietHours" in GADD, "queue defers quiet hours")
ok("store.isInvited" in GADD, "queue skips already invited")
ok("fun delayMs" in GADD and "groupDelayMin" in GADD, "respects group delays")
ok("prefs.checkInviteAfterReply" in GADD, "queue keys off the new switch")

# Settings: one switch at the top of the Group check card, dropdown not radios
ok("GroupInvitePolicy.SWITCH_LABEL" in SETT, "settings uses the switch label")
ok("After each reply" in SETT, "section at top of Group check")
ok("GroupInvitePolicy.MODE_OPTIONS" in SETT and "UiKit.dropdown" in SETT, "mode is a dropdown")
# the new mode must not use radio cards / choice() in the group card
gcard = SETT.split("private fun addGroupCard")[1].split("private fun jobRow")[0]
ok("radio" not in gcard.lower() or "radioCard" not in gcard, "no radio buttons on Group check card")
ok("Save invite link" in SETT and "Paste the group invite link" in SETT, "empty-link warning with field+button")
ok("syncCheckInviteFromLegacy" in SETT, "old controls sync the new switch")
ok("GroupInvitePolicy.SWITCH_LABEL" in SETT and "addAiJobsCard" in SETT, "AI jobs row")
# AI jobs no longer leads with the two scattered rows
jobs = SETT.split("private fun addAiJobsCard")[1].split("private fun addPersonaBlock")[0]
ok("Add new contacts to group after auto-reply" not in jobs, "scattered add-after job row removed")
ok("Group check after a reply" not in jobs, "scattered post-check job row removed")
ok("GroupInvitePolicy.SWITCH_LABEL" in jobs, "one AI jobs row for the switch")

# Quick actions row
ok("checkInviteQuickCard" in BUB and "GroupInvitePolicy.SWITCH_LABEL" in BUB, "quick row on Quick actions")
ok("openGear(\"group\")" in BUB and "Add invite link" in BUB, "quick row warns and opens Group check")
ok("prefs.checkInviteAfterReply" in BUB and "GroupAddAfterReply.enqueue" in BUB, "SINNO reply queues the same job")
ok("Invite already sent" in BUB, "already-invited note on the panel")
ok("Will check" in BUB and "invite if not joined" in BUB, "queued note after a sent reply")

# Setup scan recommended when switch needs a link
ok("Kind.ADD_INVITE_LINK" in SCAN and 'Check("invite_link"' in SCAN, "setup check exists")
ok("GroupInvitePolicy.needsInviteLink" in SCAN, "only when the switch needs a link")
ok("recommended" in SCAN.lower() and "invite link" in SCAN.lower(), "labelled recommended")
ok('SettingsActivity.open(act, "group")' in SCAN_UI and "ADD_INVITE_LINK" in SCAN_UI, "Add invite link opens Group check")

# Dropdowns, not radio, for the new mode in the bubble too
ok("UiKit.dropdown(ctx, GroupInvitePolicy.MODE_OPTIONS" in BUB, "quick row uses a dropdown")
quick = BUB.split("private fun checkInviteQuickCard")[1].split("private fun addPostCheckViews")[0]
ok("UiKit.dropdown" in quick and "radioCard" not in quick, "no radios in the quick invite card")

print("group invite after each reply (A040) tests passed")
