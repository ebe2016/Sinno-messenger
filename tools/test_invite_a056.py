#!/usr/bin/env python3
"""A056: a customer who is already in "SINNOVATE INSTITUTE 🎓" must never be invited (emoji suffix, extra whitespace,
Groups in common below the fold, Business layout, 'N Group in common' heading, merged subtitle). Mirrors + source checks."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

def norm(s):
    out, sp = [], True
    for ch in s.lower():
        if ch.isalnum(): out.append(ch); sp = False
        elif not sp: out.append(" "); sp = True
    return "".join(out).strip()
KEY = "sinnovate"
TERMS = ("create group with", "add to group", "clear chat", "block", "report")
HEAD = re.compile(r"^(\d+ )?groups? in common( \d+)?$")
def analyze(lines):
    in_sec = joined = heading = no_groups = add = end = see_all = False
    common = []
    for raw in lines:
        n = norm(raw)
        if not n: continue
        if n.startswith("no groups in common") or n.startswith("no common groups"): no_groups = True; in_sec = False; continue
        if HEAD.match(n): heading = in_sec = True; continue
        if in_sec and n in ("see all", "view all"): see_all = True; continue
        if n in ("add to groups", "add to group") or n.startswith("add to groups "): add = True; in_sec = False; continue
        if any(n == t or n.startswith(t + " ") for t in TERMS):
            if n.startswith(("clear chat", "block", "report")): end = True
            in_sec = False; continue
        if in_sec:
            common.append(raw.strip())
            if KEY in n: joined = True
    return dict(joined=joined, no_groups=no_groups, heading=heading, add=add, end=end, see_all=see_all, common=common, expanded=False)
def matches(line, group, others=()):
    g, n = norm(group), norm(line)
    if not g or not n: return False
    if n == g: return True
    longer = [norm(o) for o in others if len(norm(o)) > len(g) and (norm(o) == n or n.startswith(norm(o) + " "))]
    if not longer and f" {g} " in f" {n} ": return True
    cut = line.strip().endswith(("…", "..."))
    return cut and len(n) >= 8 and g.startswith(n)
def membership(scan, group, legacy, others=()):
    if legacy and scan["joined"]: return "JOINED"
    if any(matches(c, group, others) for c in scan["common"]): return "JOINED"
    if scan["see_all"] and not scan["expanded"]: return "UNKNOWN"
    return "NOT_JOINED" if (scan["no_groups"] or scan["add"] or scan["end"]) else "UNKNOWN"

# the user's contact-info screen: below Security / Chat lock / Translate, above Create group with / Add to groups
SCREEN = ["+255 742 169 763", "Business account", "Notifications", "Media visibility", "Encryption", "Security", "Chat lock",
          "Translate messages", "1 Group in common", "SINNOVATE INSTITUTE 🎓  ", "Hussein, +255 626 551 349, +255 716 098 589…",
          "Create group with ~ Haroun Kiswanya", "Add to groups", "Clear chat", "Block +255 742 169 763", "Report +255 742 169 763"]
G = "SINNOVATE INSTITUTE"
ok(membership(analyze(SCREEN), G, True) == "JOINED", "user's case: single ticked group, emoji + whitespace row -> JOINED")
ok(membership(analyze(SCREEN), G, False, [G, "SINNOVATE ALUMNI"]) == "JOINED", "user's case with several ticked groups -> JOINED by name")
ok(matches("SINNOVATE INSTITUTE 🎓", G) and matches("  sinnovate   institute\u00a0🎓 ", G), "emoji, case, whitespace ignored")
ok(matches("SINNOVATE INSTITUTE 🎓, Hussein, +255 626 551 349", G), "row text with the subtitle merged in still matches")
ok(not matches("SINNOVATE INSTITUTE GROUP 2 🎓", G, [G, "SINNOVATE INSTITUTE GROUP 2"]), "'… GROUP 2' row is not 'SINNOVATE INSTITUTE' when both are ticked")
ok(matches("SINNOVATE INSTITUTE GROUP 2", "SINNOVATE INSTITUTE GROUP 2", [G, "SINNOVATE INSTITUTE GROUP 2"]), "'… GROUP 2' row matches GROUP 2")
ok(matches("SINNOVATE INSTITU…", G), "shortened name with … matches")
# a configured group WITHOUT the 'sinnovate' keyword is still found by name (single group)
ok(membership(analyze(["1 Group in common", "Alumni Club 🎓", "Add to groups", "Block"]), "Alumni Club", True) == "JOINED", "group name without the SINNOVATE keyword is matched by name")

# below the fold: the scan sees the first screen, then scrolls
def scan_scrolling(screens, max_steps=16):
    seen = []
    for i, screen in enumerate(screens[:max_steps + 1]):
        for l in screen:
            if l not in seen: seen.append(l)
        res = analyze(seen)
        if res["joined"] or res["add"] or res["end"]: return res
    return analyze(seen)
top = SCREEN[:8]; mid = SCREEN[6:11]; bottom = SCREEN[9:]
ok(membership(scan_scrolling([top, mid, bottom]), G, True) == "JOINED", "section below the fold: scrolled until found -> JOINED")
heading_only = scan_scrolling([SCREEN[:9]])
ok(heading_only["heading"] and not heading_only["common"] and membership(heading_only, G, True) == "UNKNOWN", "heading seen but rows not read yet -> UNKNOWN (no invite)")
ok(membership(analyze(["Notifications", "Security"]), G, True) == "UNKNOWN", "section never reached -> UNKNOWN")
ok(membership(analyze(["Groups in common", "Other Group", "Add to groups", "Block"]), G, True) == "NOT_JOINED", "read in full, group not there -> NOT_JOINED (invite allowed)")
ok(membership(analyze(["No groups in common", "Add to groups"]), G, True) == "NOT_JOINED", "No groups in common -> NOT_JOINED")
ok(membership(analyze(["No common groups", "Block"]), G, False, [G]) == "NOT_JOINED", "No common groups -> NOT_JOINED")
ok(membership(analyze(["2 Groups in common", "Other", "See all", "Create group with ~ X", "Block"]), G, True) == "UNKNOWN", "See all not opened -> UNKNOWN")
ok(analyze(["1 Group in common"])["heading"] and analyze(["Group in common"])["heading"], "'N Group in common' / 'Group in common' headings recognised")

# the gate in the source
GC, GF, IG = R("GroupCheck.kt"), R("GroupFlow.kt"), R("InviteGuard.kt")
ok('" $n ".contains(" $g ")' in GF and "others: List<String>" in GF, "Kotlin matcher: whole-word contains + other-groups guard")
ok("scan.noGroups || scan.sawEnd" in IG and "scan.noGroups || scan.sawAdd || scan.sawEnd" not in IG and "scan.groupsKnown" not in IG.split("fun membership")[1].split("data class Plan")[0], "Kotlin: NOT_JOINED only after the whole section was read")
ok(GC.count("fillAndSend(") == 1, "exactly one place types and sends an invite")
send = GC.split("private fun sendInviteMessage")[1].split("// WhatsApp's own")[0]
ok(send.index("if (!confirmed)") < send.index("InvitePreview.build") < send.index("fillAndSend("), "sendInviteMessage: gate first, then build, then send")
ok("personBlock(number, p.name)" in send and "forceContact" in send, "A057: last look at the joined/invited record (any group) right before typing")
callers = re.findall(r"sendInviteMessage\(", GC)
ok(len(callers) == 6 and GC.count("confirmed = memberOk") == 2 and GC.count("confirmed = true") == 3, "every sendInviteMessage caller passes an explicit gate value")
ok(GC.count("confirmed = true") == 3 and "plan.invite" in GC and "forceContact = true" in GC, "confirmed=true only after a plan / deferred groups / the manual second tap")
dlg = GC.split("private fun inviteAfterAddFailed")[1].split("fun startInviteAfterDialog")[0]
ok(dlg.index("if (!memberOk)") < dlg.index("inviteViaWhatsAppDialog") and dlg.index("if (!memberOk)") < dlg.index("clickPhrase(inviteBtn)"), "WhatsApp's own Invite button and the invite-button fallback are behind the gate")
ok('Row(p.name, "skipped"' in GC and "invitation only" in GC and "inviteGuarded(" in GC, "gate failure returns skipped, never falls back to sending")
ok('store.markJoined(it.name, number, p.name, "already")' in GC and 'store.markJoined(group, number, p.name, "already")' in GC, "joined is recorded (both paths)")
for f in ["InviteDialog.kt", "ChatScan.kt", "WaitingScan.kt", "SetupScan.kt"]:
    ok("GroupCheck(" not in R(f) or f == "InviteDialog.kt", f + " has no ungated invite path")
ok(int(re.search(r"versionCode = (\d+)", (ROOT / "app/build.gradle.kts").read_text()).group(1)) >= 56, "version A056 (code >= 56)")
if FAILED: sys.exit(1)
print("OK")
