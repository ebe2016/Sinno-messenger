"""Mirror of GroupFlow.kt (norm, analyze, selectedOf) tested on the screens Ismail described."""
import re

def norm(s):
    out, space = [], True
    for ch in s.lower():
        if ch.isalnum(): out.append(ch); space = False
        elif not space: out.append(' '); space = True
    return ''.join(out).strip()

ADD = ["add to groups", "add to group", "ongeza kwenye vikundi", "ongeza kwenye kikundi"]
NOG = ["no groups in common", "hakuna vikundi", "hakuna kikundi"]
TERM = ["create group with", "unda kikundi", "add to group", "ongeza kwenye", "clear chat", "futa gumzo", "block", "zuia", "report", "ripoti"]
END = ["clear chat", "futa gumzo", "block", "zuia", "report", "ripoti"]
HEAD = re.compile(r"^(\d+ )?groups? in common( \d+)?$")

def starts(n, ws): return any(n == w or n.startswith(w + " ") for w in ws)

def analyze(lines):
    sec = joined = nog = head = add = end = False
    joined_group = None
    for raw in lines:
        n = norm(raw)
        if not n: continue
        if any(n.startswith(x) for x in NOG): nog = True; sec = False; continue
        if HEAD.match(n) or (n.startswith("vikundi") and ("pamoja" in n or "mnavyo" in n)): head = True; sec = True; continue
        if starts(n, ADD): add = True; sec = False; continue
        if starts(n, TERM):
            if any(n.startswith(e) for e in END): end = True
            sec = False; continue
        if sec and "sinnovate" in n:
            joined = True
            if joined_group is None: joined_group = raw.strip()
    return dict(joined=joined, noGroups=nog, head=head, add=add, end=end, group=joined_group)

def selected_of(lines):
    for raw in lines:
        m = re.search(r"(\d+) (of|kati ya) (\d+)", norm(raw))
        if m: return int(m.group(1))
    return None

# Screen 2: contact info, not joined
s2 = ["Notifications", "Media visibility", "Security", "Chat lock", "Translate messages",
      "No groups in common", "Create group with ~ Amina", "Add to groups",
      "Add this contact to groups you're in.", "Clear chat", "Block +255 754 856 363", "Report +255 754 856 363"]
r = analyze(s2); assert not r["joined"] and r["noGroups"] and r["add"] and r["end"], r

# Contact in a SINNOVATE group
s2j = ["Notifications", "Security", "1 group in common", "SINNOVATE INSTITUTE 🎓", "You, Amina",
       "Create group with ~ Amina", "Add to groups", "Clear chat", "Block x", "Report x"]
r = analyze(s2j); assert r["joined"] and r["head"] and not r["noGroups"] and r["group"] == "SINNOVATE INSTITUTE 🎓", r

# Named GROUP 2 under Groups in common
r = analyze(["1 group in common", "SINNOVATE INSTITUTE GROUP 2", "Add to groups"])
assert r["joined"] and r["group"] == "SINNOVATE INSTITUTE GROUP 2", r

# Joined via GROUP 2, mixed case
r = analyze(["Groups in common", "sinnovate institute group 2", "Add to groups"]); assert r["joined"]

# Groups in common but only other groups -> not joined, proceed
r = analyze(["2 groups in common", "Family", "Church choir", "Add to groups", "Block y"])
assert r["head"] and not r["joined"] and r["add"], r

# A SINNOVATE-looking contact name outside the section must not count
r = analyze(["No groups in common", "Create group with ~ Sinnovate Staff", "Add to groups"])
assert not r["joined"], r

# Swahili
r = analyze(["Hakuna vikundi vya pamoja", "Ongeza kwenye vikundi", "Futa gumzo"])
assert r["noGroups"] and r["add"] and r["end"], r

# Heading seen but list continues below the screen: not done until Add/end seen
r = analyze(["Notifications", "Groups in common"]); assert not r["joined"] and r["head"] and not r["add"]

# Group matching is exact: GROUP 1 vs GROUP 2 never collide, emoji ignored, My status excluded
g1, g2 = "SINNOVATE INSTITUTE", "SINNOVATE INSTITUTE GROUP 2"
rows = ["My status", "SINNOVATE INSTITUTE 🎓", "SINNOVATE INSTITUTE GROUP 2"]
assert [x for x in rows if norm(x) == norm(g2)] == ["SINNOVATE INSTITUTE GROUP 2"]
assert [x for x in rows if norm(x) == norm(g1)] == ["SINNOVATE INSTITUTE 🎓"]
assert norm("My status") == "my status"

# Picker counter
assert selected_of(["Add to groups", "0 of 10 selected"]) == 0
assert selected_of(["Add to groups", "1 of 10 selected"]) == 1
assert selected_of(["Notifications", "Add to groups"]) is None
assert selected_of(["0 kati ya 10 zimechaguliwa"]) == 0
print("group flow tests passed")
