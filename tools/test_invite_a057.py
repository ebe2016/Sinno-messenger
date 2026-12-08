#!/usr/bin/env python3
"""A057: one group per person. Groups 1 and 2 are ticked; the contact is in group 1 (the WhatsApp Business layout has
"Create group with" and "Add to groups" ABOVE "1 Group in common"); the target is group 2 -> no invite. Also: a group-1
invite already sent blocks group 2. Mirror of the Kotlin logic + source checks."""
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
        if n.startswith("create group with"): in_sec = False; continue
        if n.startswith(("clear chat", "block", "report")): end = True; in_sec = False; continue
        if in_sec:
            common.append(raw.strip())
            if KEY in n: joined = True
    return dict(joined=joined, no_groups=no_groups, heading=heading, add=add, end=end, see_all=see_all, common=common, expanded=False)

def matches(line, group):
    g, n = norm(group), norm(line)
    return bool(g and n) and (n == g or f" {g} " in f" {n} ")

def any_sinnovate(scan, configured):
    for line in scan["common"]:
        if KEY in norm(line) or any(matches(line, c) for c in configured):
            g = next((c for c in configured if matches(line, c)), None)
            return g or line.strip()
    return "a SINNOVATE group" if scan["joined"] else None

def membership(scan, group, configured):
    if any_sinnovate(scan, configured): return "JOINED"
    if any(matches(c, group) for c in scan["common"]): return "JOINED"
    if scan["see_all"] and not scan["expanded"]: return "UNKNOWN"
    return "NOT_JOINED" if (scan["no_groups"] or scan["end"]) else "UNKNOWN"   # "Add to groups" is not the end

def scan_scrolling(screens, stop_at_add):
    """scrolls collecting lines; the old code stopped when 'Add to groups' was seen"""
    seen = []
    for screen in screens:
        for l in screen:
            if l not in seen: seen.append(l)
        res = analyze(seen)
        if res["joined"] or res["end"]: break
        if stop_at_add and res["add"]: break
    return analyze(seen)

G1, G2 = "SINNOVATE INSTITUTE", "SINNOVATE INSTITUTE GROUP 2"
CONF = [G1, G2]
# the user's screen (WhatsApp Business): Create group with / Add to groups ABOVE "1 Group in common"
SCREENS = [
    ["+255 765 190 123", "Business account", "Notifications", "Media visibility", "Encryption", "Security"],
    ["Security", "Create group with ~ Fillycn", "Add to groups", "1 Group in common"],
    ["Create group with ~ Fillycn", "Add to groups", "1 Group in common", "SINNOVATE INSTITUTE 🎓",
     "Hussein, +255 626 551 349, +255 716 098 589…", "Clear chat", "Block +255 765 190 123", "Report +255 765 190 123"],
]
old = scan_scrolling(SCREENS, stop_at_add=True)
new = scan_scrolling(SCREENS, stop_at_add=False)
ok(not old["common"] and membership(old, G2, CONF) == "UNKNOWN", "old scan stopped at 'Add to groups': the group row below was never read")
ok(membership(new, G2, CONF) == "JOINED", "A057 scan keeps scrolling: group 1 row below 'Add to groups' is read -> JOINED for group 2")
ok(any_sinnovate(new, CONF) == G1, "the group found is reported as SINNOVATE INSTITUTE (emoji ignored)")
ok(membership(new, G1, CONF) == "JOINED", "same for group 1")

class Store:
    def __init__(s, joined=(), invited=()): s.joined, s.invited = set(joined), set(invited)
def person(store):
    """record-level one-group-per-person check"""
    if store.joined: return ("already in group", "already in " + sorted(store.joined)[0] + " – no invite (one group per person)")
    if store.invited: return ("already invited", "invite already sent to " + sorted(store.invited)[0] + " – no invite (one group per person)")
    return None

def run(scan, store, target, force=False):
    """invite the person to `target` (mode A add flow or B invitation) ; returns (outcome, detail, sent)"""
    if force: return ("invite sent", "forced", [target])
    b = person(store)
    if b: return (b[0], b[1], [])
    m = membership(scan, target, CONF)
    if m == "JOINED":
        g = any_sinnovate(scan, CONF) or target
        store.joined.add(g)
        return ("already in group", "already in " + g + " – no invite (one group per person)", [])
    if m == "UNKNOWN": return ("skipped", "couldn't confirm membership", [])
    store.invited.add(target)
    return ("invite sent", target, [target])

# ---- case from the user: ticked 1 and 2, in group 1, target group 2 -> no invite
for path in ["after-reply queue", "automatic", "manual Send invite now", "Couldn't add fallback", "Add to groups path"]:
    st = Store()
    o, d, sent = run(new, st, G2)
    ok(o == "already in group" and not sent, f"{path}: in group 1, target group 2 -> NO invite")
    ok(d == "already in SINNOVATE INSTITUTE – no invite (one group per person)", f"{path}: status 'already in SINNOVATE INSTITUTE – no invite (one group per person)'")
    ok(G1 in st.joined, f"{path}: joined recorded per person so it is never checked again")

# ---- group-1 invite already sent, target group 2
for path in ["after-reply queue", "automatic", "manual Send invite now", "Couldn't add fallback", "Add to groups path"]:
    st = Store(invited=[G1])
    o, d, sent = run(new, st, G2)
    ok(o == "already invited" and not sent, f"{path}: invited to group 1 earlier, target group 2 -> NO invite")
    ok("one group per person" in d, f"{path}: log says '(one group per person)'")

# joined record for group 1 blocks group 2 even when the screen is unreadable
st = Store(joined=[G1]); o, _, sent = run(analyze(["Notifications"]), st, G2)
ok(o == "already in group" and not sent, "recorded as joined in group 1 -> group 2 blocked without reading the screen")

# ---- forced second tap is the only bypass
st = Store(joined=[G1]); o, _, sent = run(new, st, G2, force=True)
ok(o == "invite sent" and sent == [G2], "manual forced second tap still sends")

# ---- in none of the groups -> invite goes out (one group)
st = Store(); none = analyze(["No groups in common", "Clear chat", "Block"])
o, _, sent = run(none, st, G1)
ok(o == "invite sent" and sent == [G1], "not in any SINNOVATE group -> invited to one group")
o, _, sent = run(none, st, G2)
ok(o == "already invited" and not sent, "after that invite, no invite to group 2")

# a configured group without 'sinnovate' in the name still counts
ok(any_sinnovate(analyze(["1 Group in common", "Alumni Club 🎓", "Clear chat"]), ["Alumni Club"]) == "Alumni Club", "configured group without the SINNOVATE keyword counts")
# section below Add to groups, no group there: end reached -> NOT_JOINED
ok(membership(analyze(["Create group with ~ X", "Add to groups", "No groups in common", "Clear chat"]), G2, CONF) == "NOT_JOINED", "No groups in common -> NOT_JOINED")
ok(membership(analyze(["Create group with ~ X", "Add to groups"]), G2, CONF) == "UNKNOWN", "only Add to groups seen (section may be below) -> UNKNOWN, no invite")

# ---- source checks
GC, GF, IG, CS, GAR = R("GroupCheck.kt"), R("GroupFlow.kt"), R("InviteGuard.kt"), R("ChatStore.kt"), R("GroupAddAfterReply.kt")
ok("val done get() = joined || sawEnd" in GF and "joined || sawAdd || sawEnd" not in GF, "scan no longer stops at 'Add to groups'")
ok("fun anySinnovateGroup" in GF and "GroupFlow.anySinnovateGroup(scan, others) != null) return M.JOINED" in IG, "ANY SINNOVATE group in common = joined for every group")
ok("fun invitedGroupName" in CS, "per-person invited record lookup")
ok("private fun personBlock" in GC and GC.count("personBlock(") >= 7, "person-level check on every invite path")
send = GC.split("private fun sendInviteMessage")[1].split("// WhatsApp's own")[0]
ok("personBlock(number, p.name)" in send and "it.take(1)" in send, "send gate: person check + one group link per automatic invite")
ok('deferred.isNotEmpty() || r.outcome in listOf("already in group", "added", "invite sent", "invite pending")' in GC, "multi-group loop stops after the first joined/added/invited group")
ok("const val ONE_GROUP" in IG and '(one group per person)' in IG, "status text '(one group per person)'")
ok("val newGroup = false" in GAR and "store.isJoinedAny(job.number, job.name)" in GAR and "store.invitedGroupName(job.number, job.name) != null" in GAR, "after-reply queue: no retry for a 'new' group; per-person joined/invited")
ok(int(re.search(r"versionCode = (\d+)", (ROOT / "app/build.gradle.kts").read_text()).group(1)) >= 57, "version A057 (code >= 57)")
if FAILED: sys.exit(1)
print("OK")
