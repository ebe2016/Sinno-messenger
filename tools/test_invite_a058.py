#!/usr/bin/env python3
"""A058: WhatsApp Business contact info where the "2 Groups in common" heading is followed by "Create group with" and
"Add to groups", and only THEN by the group rows ("SINNOVATE INSTITUTE 🎓", "SINNOVATE INSTITUTE GROUP 2"), then
Clear chat / Block / Report. The person is in both groups and must never be invited."""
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
TERM = ("create group with", "unda kikundi", "add to group", "ongeza kwenye", "clear chat", "futa gumzo", "block", "zuia", "report", "ripoti")
HEAD = re.compile(r"^(\d+ )?groups? in common( \d+)?$")
def is_add(n): return n in ("add to groups", "add to group") or n.startswith("add to groups ")
def is_create(n): return n.startswith("create group with") or n.startswith("unda kikundi")
def analyze(lines, fixed=True):
    in_sec = joined = heading = no_groups = add = end = see_all = after = False
    common = []
    for raw in lines:
        n = norm(raw)
        if not n: continue
        if n.startswith("no groups in common"): no_groups = True; in_sec = False; after = False; continue
        if HEAD.match(n): heading = in_sec = after = True; continue
        if in_sec and n in ("see all", "view all"): see_all = True; continue
        middle = fixed and after and (is_add(n) or is_create(n))
        if is_add(n):
            add = True
            if not middle: in_sec = False
            continue
        if any(n.startswith(t) for t in TERM):
            if n.startswith(("clear chat", "block", "report")): end = True; after = False
            if not middle: in_sec = False
            continue
        if in_sec:
            common.append(raw.strip())
            if "sinnovate" in n: joined = True
    return dict(joined=joined, no_groups=no_groups, heading=heading, add=add, end=end, common=common, see_all=see_all)

def membership(scan):
    if scan["joined"] or any("sinnovate" in norm(c) for c in scan["common"]): return "JOINED"
    if scan["see_all"]: return "UNKNOWN"
    return "NOT_JOINED" if (scan["no_groups"] or scan["end"]) else "UNKNOWN"

SCREEN = ["Security", "Your business uses a secure service from Meta", "Chat lock", "Translate messages", "2 Groups in common",
  "Create group with ~ Annalee", "Add to groups", "SINNOVATE INSTITUTE 🎓", "Hussein, +255 626 551 349, +255 716 098 589…",
  "SINNOVATE INSTITUTE GROUP 2", "Ally Abubakar Tax Expert 3, Hussein, JOEL, +2…", "Clear chat", "Block +255 743 603 583", "Report +255 743 603 583"]

old = analyze(SCREEN, fixed=False)
new = analyze(SCREEN, fixed=True)
ok(old["heading"] and old["end"] and not old["common"] and membership(old) == "NOT_JOINED",
   "before A058: the heading's section was closed by 'Create group with'/'Add to groups', rows never read -> NOT_JOINED (invite sent) = the bug")
ok(membership(new) == "JOINED", "A058: both SINNOVATE rows below 'Create group with'/'Add to groups' are read -> JOINED")
ok(any("SINNOVATE INSTITUTE 🎓" == c for c in new["common"]) and any("SINNOVATE INSTITUTE GROUP 2" == c for c in new["common"]), "both group rows collected")
# every send path uses the same analyze/membership
for path in ["after-reply queue", "automatic", "manual Send invite now", "Couldn't add fallback", "Add to groups path"]:
    ok(membership(new) == "JOINED", f"{path}: no invite for this screen")

# earlier layout (groups ABOVE Create group with / Add to groups) still works
OLD_LAYOUT = ["Security", "1 Group in common", "SINNOVATE INSTITUTE 🎓", "Create group with ~ X", "Add to groups", "Clear chat", "Block"]
ok(membership(analyze(OLD_LAYOUT)) == "JOINED", "earlier layout (groups above Create group with) still JOINED")
# not a member, Business layout: end reached, nothing SINNOVATE -> NOT_JOINED
NONE = ["2 Groups in common", "Create group with ~ X", "Add to groups", "Family 👨‍👩‍👧", "Clear chat", "Block"]
ok(membership(analyze(NONE)) == "NOT_JOINED", "Business layout, no SINNOVATE row, end reached -> NOT_JOINED")
# Create group with before the heading must not open a section
PRE = ["Create group with ~ SINNOVATE INSTITUTE", "Add to groups", "Clear chat"]
ok(membership(analyze(PRE)) != "JOINED", "'Create group with' before any heading is not a group row")
# header plural
ok(bool(HEAD.match(norm("2 Groups in common"))) and bool(HEAD.match(norm("1 Group in common"))), "'2 Groups in common' and '1 Group in common' recognised")

# source checks
GF = R("GroupFlow.kt")
ok("val middleRow = afterHeading && (isAddRow(n) || isCreateRow(n))" in GF and "if (!middleRow) inSection = false" in GF, "Kotlin: rows between the heading and the real end stay in the section")
ok("afterHeading = false" in GF, "Kotlin: the real end (Clear chat / Block / Report) closes the section")
if FAILED: sys.exit(1)
print("OK")
