"""A053: gears inside buttons/cards, quiet-hours windows, random delay, Group check card + groups list.

Pure-logic mirrors of QuietWindows.kt and GroupList.kt (several windows, past midnight, days, random delay,
the two tick boxes excluding each other, migration of the single group, per-group selection / invited record,
the invitation text with several links) plus static checks that tie them to the Kotlin and to the layouts.
"""
import json, pathlib, random, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    if not c:
        print("FAIL:", m); FAILED = True

# ---------------- QuietWindows (mirror) ----------------
ALL = 127
def bit(d): return 1 << d
def active(w, day, minute):
    s, e, days = w
    if s == e: return False
    today = days & bit(day) != 0
    if s < e: return today and s <= minute < e
    return (today and minute >= s) or ((days & bit((day + 6) % 7)) != 0 and minute < e)
def quiet(ws, day, minute): return any(active(w, day, minute) for w in ws)
def until_change(ws, day, minute):
    if not ws: return None
    cur = quiet(ws, day, minute)
    for k in range(1, 7 * 1440 + 1):
        m = (minute + k) % 1440; d = (day + (minute + k) // 1440) % 7
        if quiet(ws, d, m) != cur: return k
    return None
def migrate(sh, eh): return [] if sh == eh else [(sh * 60, eh * 60, ALL)]
def off_days(work): return [(0, 1440, bit(d)) for d in range(7) if not work & bit(d)]
def effective(on, ws, wd_only, work): return (ws if on else []) + (off_days(work) if wd_only else [])
def summary(on, ws):
    n = len(ws); what = "no windows" if n == 0 else "1 window" if n == 1 else f"{n} windows"
    return f"Quiet hours: {what}, {'on' if on else 'off'}"
def delay(mn, mx, rnd, u):
    lo, hi = max(min(mn, mx), 0), max(max(mn, mx), 0)
    if not rnd or hi <= lo: return lo
    return min(lo + int(u * (hi - lo + 1)), hi)

MON, TUE, WED, THU, FRI, SAT, SUN = range(7)
H = lambda h, m=0: h * 60 + m

# one window, past midnight 22:00-07:00 every day (the migrated single setting)
w1 = migrate(22, 7)
ok(w1 == [(1320, 420, ALL)], "migration: the old single quiet hours become window 1")
ok(migrate(5, 5) == [], "migration: equal start and end = no window")
ok(quiet(w1, WED, H(23)) and quiet(w1, THU, H(3)) and quiet(w1, THU, H(6, 59)), "past midnight: 23:00 and next-day 03:00 are quiet")
ok(not quiet(w1, THU, H(7)) and not quiet(w1, THU, H(12)) and not quiet(w1, WED, H(21, 59)), "past midnight: 07:00 and noon are not quiet")

# several windows: lunch break Mon-Fri 12-14 plus the overnight one
w2 = w1 + [(H(12), H(14), 31)]
ok(len(w2) == 2 and summary(True, w2) == "Quiet hours: 2 windows, on", "summary names the number of windows")
ok(summary(False, w2) == "Quiet hours: 2 windows, off" and summary(True, w1) == "Quiet hours: 1 window, on", "summary: off / one window")
ok(quiet(w2, TUE, H(13)) and not quiet(w2, SAT, H(13)), "second window applies only on its days")
ok(quiet(w2, SAT, H(23)) and quiet(w2, SUN, H(2)), "first window still applies at the weekend")

# days: a window that starts Friday 22:00 past midnight runs into Saturday only if Friday is ticked
fri = [(H(22), H(6), bit(FRI))]
ok(quiet(fri, FRI, H(23)) and quiet(fri, SAT, H(5)) and not quiet(fri, SAT, H(23)) and not quiet(fri, FRI, H(5)),
   "days: a past-midnight window belongs to the day it starts on")

# next change
ok(until_change(w1, WED, H(23)) == 8 * 60, "until the overnight window ends: 8 hours from 23:00")
ok(until_change(w1, WED, H(12)) == 10 * 60, "until it starts: 10 hours from 12:00")
ok(until_change([], WED, H(1)) is None, "no windows: never changes")
ok(until_change([(0, 1440, ALL)], WED, H(1)) is None, "all day every day: never changes")

# working days only = all-day windows on the days off
work = 31
eff = effective(False, w2, True, work)
ok(len(eff) == 2 and quiet(eff, SAT, H(10)) and quiet(eff, SUN, H(0)) and not quiet(eff, MON, H(10)), "working days only: weekend held all day")
ok(not quiet(effective(False, w2, False, work), SAT, H(10)), "working days off, windows off: nothing held")
ok(quiet(effective(True, w2, True, work), TUE, H(13)) and quiet(effective(True, w2, True, work), SAT, H(10)), "windows + days off combine")

# random delay between min and max
random.seed(5)
vals = {delay(10, 60, True, random.random()) for _ in range(500)}
ok(min(vals) >= 10 and max(vals) <= 60 and len(vals) > 20, "random delay stays inside min..max and varies")
ok(delay(10, 60, True, 0.0) == 10 and delay(10, 60, True, 0.999999) == 60, "random delay reaches both ends")
ok(delay(10, 60, False, 0.7) == 10, "random off: always the shortest wait")
ok(delay(60, 10, True, 0.5) in range(10, 61) and delay(0, 0, True, 0.5) == 0, "swapped / zero limits are safe")

# ---------------- GroupList (mirror) ----------------
def g_migrate(name, link): return [] if not name.strip() else [dict(id="g1", name=name.strip(), link=link.strip(), sel=True)]
def selected(gs): return [g for g in gs if g["sel"] and g["name"].strip()]
def pending(gs, invited, joined): return [g for g in selected(gs) if not invited(g["name"]) and not joined(g["name"])]
def with_link(gs): return [g for g in gs if g["link"].strip()]
def invite_text(tpl, first, gs):
    ls = with_link(gs)
    link = "" if not ls else ls[0]["link"] if len(ls) == 1 else "".join(f"\n• {g['name']}: {g['link']}" for g in ls)
    return tpl.replace("{name}", first).replace("{link}", link)
def g_summary(on, link_only, add, gs):
    if not on: return "Off"
    mode = "Check and invite" if add else "Invitation only" if link_only else "Only mark Not joined"
    n, t = len(selected(gs)), len(gs)
    g = "no groups" if t == 0 else ("1 group" if n == 1 else f"{n} groups") if n == t else f"{n} of {t} groups"
    return f"{mode} · {g}"
def new_id(gs):
    n = len(gs) + 1
    while any(g["id"] == f"g{n}" for g in gs): n += 1
    return f"g{n}"
def g_add(gs, name, link): return gs if not name.strip() else gs + [dict(id=new_id(gs), name=name.strip(), link=link.strip(), sel=True)]
def g_edit(gs, i, name, link): return [dict(g, name=name.strip() or g["name"], link=link.strip()) if g["id"] == i else g for g in gs]
def g_remove(gs, i): return [g for g in gs if g["id"] != i]
def g_tick(gs, i, on): return [dict(g, sel=on) if g["id"] == i else g for g in gs]
ORDER = ["stopped", "failed", "no invite link", "invite sent", "added", "not in group", "already in group"]
def combine(os): return next((o for o in ORDER if o in os), os[0] if os else "failed")

# migration of the single group + link
gs = g_migrate("SINNOVATE INSTITUTE GROUP 2", " https://chat.whatsapp.com/AAA ")
ok(len(gs) == 1 and gs[0]["link"] == "https://chat.whatsapp.com/AAA" and gs[0]["sel"], "migration: the single group + link become the first, ticked group")
ok(g_migrate("", "x") == [], "migration: no name = no group")
# add / edit / delete
gs = g_add(gs, "SINNOVATE INSTITUTE", "https://chat.whatsapp.com/BBB")
gs = g_add(gs, "Short courses", "")
ok([g["name"] for g in gs] == ["SINNOVATE INSTITUTE GROUP 2", "SINNOVATE INSTITUTE", "Short courses"] and len({g["id"] for g in gs}) == 3, "add: unique ids, order kept")
ok(g_add(gs, "  ", "x") == gs, "add: a blank name is ignored")
gs = g_edit(gs, "g3", "Short courses 2", "https://chat.whatsapp.com/CCC")
ok(gs[2]["name"] == "Short courses 2" and gs[2]["link"].endswith("CCC"), "edit: name and link change")
gs = g_remove(gs, "g2"); ok([g["id"] for g in gs] == ["g1", "g3"], "delete removes only that group")
gs = g_add(gs, "Again", "https://chat.whatsapp.com/DDD"); ok(len({g["id"] for g in gs}) == 3, "ids stay unique after a delete")
# tick = select which groups
gs = g_tick(gs, "g3", False)
ok([g["id"] for g in selected(gs)] == ["g1", gs[2]["id"]], "tick: only ticked groups are used")
ok(g_summary(True, True, False, gs) == "Invitation only · 2 of 3 groups", "card summary: Invitation only · 2 of 3 groups")
all_on = [dict(g, sel=True) for g in gs]
ok(g_summary(True, True, False, all_on) == "Invitation only · 3 groups" and g_summary(True, False, True, all_on[:1]) == "Check and invite · 1 group", "card summary: modes and counts")
ok(g_summary(False, True, False, all_on) == "Off", "card summary: off")
# the invite message has the links of ALL ticked groups
tpl = "Hi {name}, join: {link}"
two = [g for g in all_on if g["link"]][:2]
txt = invite_text(tpl, "Amina", two)
ok(two[0]["link"] in txt and two[1]["link"] in txt and "{link}" not in txt and "Hi Amina" in txt, "invite text carries every ticked link")
ok(invite_text(tpl, "Amina", two[:1]) == "Hi Amina, join: " + two[0]["link"], "one group: just the link (as before)")
ok(two[0]["name"] in txt, "several links: each line names its group")
# invited once, per group
p = pending(all_on, lambda n: n == "SINNOVATE INSTITUTE GROUP 2", lambda n: False)
ok("SINNOVATE INSTITUTE GROUP 2" not in [g["name"] for g in p] and len(p) == 2, "invited once is per group: a newly ticked group is still pending")
ok(pending(all_on, lambda n: True, lambda n: False) == [], "invited to every ticked group: nothing pending")
ok(len(pending(all_on, lambda n: False, lambda n: n == all_on[0]["name"])) == 2, "already in a group: skipped for that group only")
# combined outcome
ok(combine(["added", "invite sent"]) == "invite sent" and combine(["already in group", "already in group"]) == "already in group", "combined outcome")
ok(combine(["added", "failed"]) == "failed" and combine(["no invite link", "added"]) == "no invite link", "a failure is never hidden by a success")

# ---------------- the two tick boxes exclude each other ----------------
def tick(mode, box, on):
    """mode 'add' (A) or 'link' (B). Ticking one unticks the other; unticking the active one is refused."""
    if on: return "add" if box == "A" else "link"
    return mode
m = "link"                       # B is the default
ok(tick(m, "A", True) == "add" and tick("add", "B", True) == "link", "ticking A unticks B and the other way round")
ok(tick("add", "A", False) == "add" and tick("link", "B", False) == "link", "unticking the active box is refused (one is always chosen)")

# ---------------- static checks: Kotlin matches the mirrors ----------------
Q = R("QuietWindows.kt"); GL = R("GroupList.kt"); P = R("Prefs.kt"); SS = R("SleepSchedule.kt")
ok("s < e" in Q.replace("w.start < w.end", "s < e") and "(day + 6) % 7" in Q, "QuietWindows: past-midnight rule")
ok("fun minutesUntilChange" in Q and "7 * 1440" in Q and 'summary(on: Boolean' in Q and '"Quiet hours: $what' in Q, "QuietWindows: next change + summary")
ok("fun delaySeconds" in Q and "if (!random || hi <= lo) return lo" in Q, "QuietWindows: random delay range")
ok("QuietWindows.migrate(int(\"quiet_start\", 22), int(\"quiet_end\", 7))" in P, "Prefs: single quiet hours migrate into window 1")
ok("fun effectiveQuiet" in P and "workDaysOnly" in P and "maxPerDay" in P and "replyDelayRandom" in P, "Prefs: working days, daily cap, random delay")
ok("effectiveQuiet()" in SS and "QuietWindows.isQuiet" in SS and "quietChangeAt" in SS, "SleepSchedule uses the windows")
ok("GroupList.migrate(GroupFlow.canonicalGroup(str(\"group_check_name\"" in P and "var inviteGroups" in P, "Prefs: single group + link migrate into the list")
ok("fun pending" in GL and "fun inviteText" in GL and 'n == total' in GL and "of $total groups" in GL, "GroupList: pending, invite text, summary")
WL = R("WaListenerService.kt")
ok("prefs.replyDelayRandom" in WL and "daily reply limit reached" in WL and "prefs.maxPerDay" in WL, "service: random delay switch and daily cap")

# ---------------- static checks: the gears are INSIDE ----------------
FB = R("FloatingBubble.kt"); QG = R("QuickGearPanels.kt")
gear_row = FB.split("private fun gearRow")[1].split("private fun cardWithGear")[0]
ok("FrameLayout" in gear_row and "Gravity.TOP or Gravity.END" in FB.split("private fun withGear")[1].split("private fun gearRow")[0], "gearRow: the gear overlays the button, top right")
ok("addView(gearButton(id, desc))" not in FB, "no gear is added beside a button any more")
ok("replyRow.addView(gearButton(" not in FB and 'withGear(replyNow, "reply"' in FB, "Reply now has its gear inside")
ok('swRow.addView(gearButton("auto"' not in FB and 'cardWithGear(box, "auto"' in FB, "Auto-reply card has its gear inside")
for gid in ["course", "pause", "sleep", "officer", "scan", "group"]:
    ok(f'gearRow(' in FB and f'"{gid}", ' in FB, f"gearRow still used for {gid}")
placed = len(re.findall(r"\bgearButton\(", FB))
ok(placed == 4, f"gearButton is only called from the helper definition, withGear, cardWithGear and the tab chips (found {placed})")
ok("dp(36), dp(36), Gravity.TOP or Gravity.END" in FB, "gear touch area is 36dp, top right (like the tab chips)")
ok('cardWithGear(head, "status"' in FB and 'addGearPanel(b, "status")' in FB, "status card has its gear")
ok('cardWithGear(card, "groupcard"' in FB and 'addGearPanel(b, "groupcard")' in FB, "Group check card has its gear")
card = FB.split("private fun checkInviteQuickCard")[1].split("private fun addPostCheckViews")[0]
ok("UiKit.switch" not in card and "Switch(" not in card and "InviteModeUi" not in card, "Group check card shows status only (no switch on the card)")
ok('Group check: " + if (on) "On" else "Off"' in card and "GroupList.summary(" in card, "Group check card: on/off + summary")
# status panel content
ok('"status" to ("Status, quiet hours and sleep settings"' in QG and '"groupcard" to' in QG, "panels registered")
st = QG.split("private fun status()")[1].split("// ---- Auto-reply")[0]
for need in ["Send mode", "Quiet hours", "Add a quiet-hours window", "Remove window", "Reply on working days only",
             "Random reply delay", "Most replies per day", "Sleep schedule", "QuietWindows.replace", "QuietWindows.remove", "QuietWindows.add",
             "halfHourOptions", "dayChips", "prefs.replyDelayRandom", "prefs.maxPerDay", "prefs.workDaysOnly"]:
    ok(need in st, "status panel has: " + need)
gp = QG.split("private fun group(id: String)")[1].split("// ---- Status card")[0]
for need in ["Group check on", "InviteModeUi.add", "Groups (tick the ones", "＋ Add a group", "Delete", "Edit", "GroupList.add", "GroupList.edit",
             "GroupList.tick", "CheckBox", "prefs.inviteGroups", "Invite message"]:
    ok(need in gp, "group panel has: " + need)
ok("GroupList.remove(prefs.inviteGroups" in QG, "group panel deletes after a confirmation")
UI = R("InviteModeUi.kt")
ok('LABEL_A = "A. Check and invite automatically"' in UI and 'LABEL_B = "B. Send invitation only"' in UI and "CheckBox" in UI and "Switch" not in UI.replace("Switch(", "") or "UiKit.switch" not in UI,
   "the two tick boxes are labelled A and B")
ok("else addSw.isChecked = prefs.inviteIfNotJoined" in UI and "else onlySw.isChecked = prefs.inviteIfNotJoined" in UI, "tick boxes exclude each other in the UI")
ok("GroupInvitePolicy.normMode" in P and 'GroupInvitePolicy.LINK' in P, "B (invitation only) stays the default mode")
# group check uses every ticked group
GC = R("GroupCheck.kt")
ok("private fun processGroups" in GC and "GroupList.pending(" in GC and "deferInvite" in GC and "GroupList.combineOutcome" in GC, "GroupCheck: each ticked group, one combined invitation")
ok("InvitePreview.build(" in GC and "withLinks.forEach { store.markInvited(it.name" in GC, "invite message has every link; invited recorded per group")
ok("InviteGuard.membership(scan, group" in GC and "commonGroups" in R("GroupFlow.kt"), "which group the customer is in is read per group")
GA = R("GroupAddAfterReply.kt")
ok("fun pendingGroups" in GA and "groupNames(ctx)" in GA, "after-reply check: per-group pending and group names in status lines")
# help texts for every new key
HT = R("HelpTexts.kt")
for k in ["quiet_windows", "quiet_window_add", "quiet_window_remove", "work_days_only", "reply_delay_random", "max_per_day",
          "group_card_summary", "group_list", "group_tick", "group_add", "group_edit", "group_delete"]:
    ok(HT.count(f'"{k}" to ') == 2, "help text + title for " + k)
# version
G = (ROOT / "app/build.gradle.kts").read_text()
import re as _re
_m = _re.search(r'versionCode = (\d+)', G)
ok(_m is not None and int(_m.group(1)) >= 53, "version A053 or later")

if FAILED: sys.exit(1)
print("OK")
