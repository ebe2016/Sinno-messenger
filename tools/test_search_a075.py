#!/usr/bin/env python3
"""
File: tools/test_search_a075.py
Purpose: Checks A075 "Search SINNOGRAM" without a phone.
What it does: Mirrors the pure rules in SearchIndex.kt / SearchActivity.kt (match score, phone-number match, message
              snippet, grouping under category headers, last-10 searches) and checks the Kotlin matches; then checks
              the wiring: every place points at a real Settings section tag / tab / screen, the floating button's
              long-press menu and the pull-down panel open the search, results go to the place and show the
              "Back to results" chip, Settings blinks the section, the screen is declared, help texts exist.
Run: python3 tools/test_search_a075.py
Created: 2026-12-12 (A075)
"""
import os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app/src/main/java/tz/sinnovate/messenger")
def rd(n): return open(os.path.join(SRC, n), encoding="utf-8").read()
IDX = rd("SearchIndex.kt"); NAV = rd("SearchNav.kt"); ACT = rd("SearchActivity.kt"); BUB = rd("FloatingBubble.kt")
PULL = rd("UpdatePullPanel.kt"); SET = rd("SettingsActivity.kt"); UI = rd("UiKit.kt"); HELP = rd("HelpTexts.kt")
NAVSHELL = rd("NavShell.kt"); PREFS = rd("Prefs.kt")
MAN = open(os.path.join(ROOT, "app/src/main/AndroidManifest.xml"), encoding="utf-8").read()

fails = []
def ok(c, m):
    if not c: fails.append(m)

def norm(s): return re.sub(r" +", " ", re.sub(r"[^\w+]+", " ", s.lower()).replace("_", " ")).strip()
def digits(s): return "".join(ch for ch in s if ch.isdigit())

def score(q, title, words, syn=()):
    q = norm(q)
    if not q: return 0
    t = norm(title); allw = t + " " + norm(words)
    parts = [p for p in q.split(" ") if p]
    if not all(p in allw for p in parts):
        s = [norm(x) for x in syn if norm(x) and norm(x) != q]
        return 15 if any(x in allw for x in s) else 0
    if t == q: return 100
    if t.startswith(q): return 80
    if any(w.startswith(parts[0]) for w in t.split(" ")) and all(p in t for p in parts): return 60
    if all(p in t for p in parts): return 40
    return 20

ok("t == q -> 100" in IDX and "t.startsWith(q) -> 80" in IDX and "parts.all { t.contains(it) } -> 40" in IDX and "else -> 20" in IDX,
   "score levels match the Kotlin")
ok(score("sleep", "Sleep schedule", "") == 80, "title starts with")
ok(score("quiet hours", "Quiet hours", "") == 100, "exact title")
ok(score("schedule", "Sleep schedule", "") == 60, "a title word starts with it")
ok(score("invite", "Group check", "whatsapp group invite") == 20, "found in its words / help")
ok(score("night", "Sleep schedule", "", ["night", "sleep"]) == 15, "synonym")
ok(score("zebra", "Sleep schedule", "words") == 0, "no match")
ok(score("group invite", "Group check", "invite link") == 20, "every word must be found")
ok(score("group zebra", "Group check", "invite") == 0, "a missing word = no match")

def number_match(q, n):
    q = digits(q)
    if len(q) < 3 or n is None: return False
    n = digits(n)
    return q in n or (q.startswith("0") and q[1:] in n) or (q.startswith("255") and q[3:] in n)
ok(number_match("0757 136", "+255 757 136 106"), "local 0… finds +255")
ok(number_match("255757136106", "+255 757 136 106"), "full international")
ok(number_match("136 106", "+255757136106"), "end of the number")
ok(not number_match("12", "+255757136106"), "needs 3 digits")

def snippet(text, q, width=70):
    flat = re.sub(r"\s+", " ", text).strip()
    first = next((p for p in norm(q).split(" ") if p), None)
    if first is None: return flat[:width]
    i = flat.lower().find(first)
    if i < 0: return flat[:width] + ("…" if len(flat) > width else "")
    start = max(0, i - width // 3); end = min(len(flat), start + width)
    return ("…" if start > 0 else "") + flat[start:end] + ("…" if end < len(flat) else "")
s = snippet("Habari, naomba kujua bei ya kozi ya TRA IDRAS na tarehe ya kuanza mafunzo mwezi ujao tafadhali", "idras")
ok("IDRAS" in s and s.startswith("…"), "snippet shows the found word")

GROUPS = ["Places", "Chats and contacts", "Messages", "Courses"]
ok('val GROUPS = listOf(G_PLACES, G_CHATS, G_MESSAGES, G_COURSES)' in IDX, "category order")
ok("const val MAX_PER_GROUP = 25" in IDX, "25 per category")

def add_recent(lst, q):
    t = q.strip()
    if not t: return lst
    return ([t] + [x for x in lst if x.lower() != t.lower()])[:10]
r = []
for q in ["sleep", "invite", "Sleep", " ", "a1", "a2", "a3", "a4", "a5", "a6", "a7", "a8", "a9"]:
    r = add_recent(r, q)
ok(r[0] == "a9" and len(r) == 10 and r.count("Sleep") + r.count("sleep") <= 1, "recent: newest first, no repeats, 10")

# every place target is real
tags = set(re.findall(r'\.tag = "([a-z_]+)"', SET))
for t in re.findall(r'"settings:([a-z_]+)"', IDX):
    ok(t in tags, "Settings section exists: " + t)
for t in re.findall(r'"tab:" \+ NavShell\.([A-Z_]+)', IDX):
    ok(f"const val {t} =" in NAVSHELL, "tab exists: " + t)
for t in re.findall(r'"screen:([a-z_]+)"', IDX):
    ok(f'"{t}" ->' in NAV, "screen handled: " + t)

# wiring
ok('rows.add("🔍  Search SINNOGRAM" to { SearchActivity.open(host) })' in BUB, "long-press menu row")
ok("SearchActivity.open(installCtx())" in PULL and "content.addView(searchBox" in PULL, "pull-down search box")
ok("SearchNav.go(this, h)" in ACT and "SearchNav.showChip(this, q)" in ACT, "result goes there and shows the chip")
ok("setOnClickListener { hideChip(); SearchActivity.open(c, query) }" in NAV, "chip returns to the same results")
ok("CHIP_MS = 180_000L" in NAV and "Settings.canDrawOverlays(c)" in NAV, "chip 3 minutes, only with overlay permission")
ok(".putExtra(SettingsActivity.EXTRA_HIGHLIGHT, true)" in NAV and "UiKit.flashSection(this, sec)" in SET and "fun flashSection" in UI,
   "Settings scrolls and blinks the section")
ok("main.postDelayed(runSearch, 220)" in ACT and "if (my == seq && !isFinishing)" in ACT, "live, in the background, newest answer only")
ok('android:name=".SearchActivity"' in MAN, "screen declared")
ok('get() = str("search_recent", "")' in PREFS, "recent searches kept")
for k in ["search_open", "search_box", "search_results", "search_recent"]:
    ok(f'"{k}" to "' in HELP, "help text " + k)
for n, s in [("SearchIndex.kt", IDX), ("SearchNav.kt", NAV), ("SearchActivity.kt", ACT)]:
    ok(s.startswith("/*") and "Purpose:" in s[:300] and "Created: 2026-12-12 (A075)" in s[:3000], n + " header")

if fails:
    print("FAIL")
    for m in fails: print(" -", m)
    sys.exit(1)
print("search a075 ok")
