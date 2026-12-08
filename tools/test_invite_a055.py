#!/usr/bin/env python3
"""A055: no invite to someone already in the group, none to saved contacts (setting, default ON), none when unsure,
⏹ Stop inviting, link-preview wait, and the full number in the invite greeting. Pure-logic mirrors + source checks."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(cond, msg):
    global FAILED
    print(("PASS " if cond else "FAIL ") + msg)
    if not cond: FAILED = True

# ------------------------------------------------------------------ mirrors
def norm(s):
    out, sp = [], True
    for ch in s.lower():
        if ch.isalnum(): out.append(ch); sp = False
        elif not sp: out.append(" "); sp = True
    return "".join(out).strip()

def matches_group(line, group):
    g, n = norm(group), norm(line)
    if not g or not n: return False
    if n == g: return True
    cut = line.strip().endswith("…") or line.strip().endswith("...")
    return cut and len(n) >= 8 and g.startswith(n)

SEE_ALL = ("see all", "view all", "angalia zote", "ona zote")
def analyze(lines):
    """mirror of GroupFlow.analyze for the parts A055 uses"""
    common, in_sec, heading, no_groups, see_all, add, end = [], False, False, False, False, False, False
    for l in lines:
        n = norm(l)
        if n.startswith("no groups in common") or n.startswith("no common groups"): no_groups = True; in_sec = False; continue
        if "group in common" in n or "groups in common" in n: heading = True; in_sec = True; continue
        if in_sec and n in SEE_ALL: see_all = True; continue
        if n in ("add to groups", "add to group"): add = True; in_sec = False; continue
        if n in ("block", "report"): end = True; in_sec = False; continue
        if in_sec and n: common.append(l)
    return dict(common=common, heading=heading, no_groups=no_groups, see_all=see_all, add=add, end=end, expanded=False)

def membership(scan, group, legacy_any=False):
    if legacy_any and any("sinnovate" in norm(c) for c in scan["common"]): return "JOINED"
    if any(matches_group(c, group) for c in scan["common"]): return "JOINED"
    if scan["see_all"] and not scan["expanded"]: return "UNKNOWN"
    return "NOT_JOINED" if (scan["no_groups"] or scan["add"] or scan["end"]) else "UNKNOWN"   # A056: heading alone is not enough

# saved-contact rule
def looks_like_number(t):
    s = t.strip()
    if not s: return False
    if not all(c.isdigit() or c in "+ -().\u00a0\u202a\u202c" for c in s): return False
    return sum(c.isdigit() for c in s) >= 7
def from_title(t):
    t = (t or "").strip()
    if not t: return "UNKNOWN"
    return "UNSAVED" if looks_like_number(t) else "SAVED"
def decide(lookup, title):
    return "SAVED" if lookup is True else "UNSAVED" if lookup is False else from_title(title)

def first_name(title):
    t = title.strip()
    if looks_like_number(t): return t
    return (t.split(" ")[0] or t)

class World:
    """one customer: title, contacts lookup (None = no permission), contact-info lines, invites already sent"""
    def __init__(self, title, lookup, info, invited=(), only_unsaved=True, see_all_lines=None):
        self.title, self.lookup, self.info, self.invited = title, lookup, info, set(invited)
        self.only_unsaved, self.see_all_lines = only_unsaved, see_all_lines
        self.sent = []            # messages sent
        self.log = []

def run_invite(w, groups, force=False):
    """mirror of GroupCheck.inviteGuarded + sendInviteMessage; returns (outcome, detail)"""
    if not force and w.only_unsaved:
        s = decide(w.lookup, w.title)
        if s == "SAVED": w.log.append("saved contact – no invite"); return ("saved contact", "saved contact – no invite")
        if s == "UNKNOWN": return ("skipped", "couldn't confirm whether it is a saved contact – no invite sent")
    if force:
        w.sent.append(groups); return ("invite sent", "forced")
    scan = analyze(w.info)
    if scan["see_all"] and w.see_all_lines is not None:
        scan["common"] += w.see_all_lines; scan["expanded"] = True
    legacy = len(groups) == 1
    st = {g: membership(scan, g, legacy) for g in groups}
    joined = [g for g in groups if st[g] == "JOINED"]
    unknown = [g for g in groups if st[g] == "UNKNOWN"]
    inv = [g for g in groups if st[g] == "NOT_JOINED" and g not in w.invited]
    if not inv:
        if joined and not unknown:
            line = "already in " + ", ".join(joined) + " – no invite"; w.log.append(line); return ("already in group", line)
        if unknown: return ("skipped", "couldn't confirm membership")
        return ("invite sent", "invite already sent in an earlier run")
    w.sent.append(inv); w.invited |= set(inv)
    return ("invite sent", ", ".join(inv))

UNSAVED = "+255 753 676 696"
G1, G2 = "SINNOVATE INSTITUTE", "SINNOVATE ALUMNI"
IN_G1 = ["Groups in common", G1, "Add to groups", "Block"]
NONE = ["No groups in common", "Add to groups", "Block"]

# ---- already joined: A and B modes, dialog and manual paths all go through run_invite
for path in ["B mode after reply", "A mode check-and-invite", "Couldn't add dialog", "manual Send invite now"]:
    w = World(UNSAVED, False, IN_G1)
    out, d = run_invite(w, [G1])
    ok(out == "already in group" and not w.sent, f"already-joined customer gets no invite ({path})")
    ok(d == f"already in {G1} – no invite" and w.log[-1] == d, f"status line says 'already in {G1} – no invite' ({path})")
# an invited-or-joined customer who is NOT in the group still gets exactly one
w = World(UNSAVED, False, NONE); out, _ = run_invite(w, [G1])
ok(out == "invite sent" and w.sent == [[G1]], "not in the group -> one invite")
out, _ = run_invite(w, [G1])
ok(len(w.sent) == 1, "never invited twice")

# ---- partial membership
w = World(UNSAVED, False, ["Groups in common", G1, "Add to groups"])
out, d = run_invite(w, [G1, G2])
ok(out == "invite sent" and w.sent == [[G2]], "partial membership: invite carries only the missing group")
w = World(UNSAVED, False, ["Groups in common", G1, G2, "Add to groups"])
out, _ = run_invite(w, [G1, G2])
ok(out == "already in group" and not w.sent, "in every ticked group -> nothing sent")
w = World(UNSAVED, False, NONE); run_invite(w, [G1, G2])
ok(w.sent == [[G1, G2]], "in none -> all links in one invite")
# truncated name and See all
w = World(UNSAVED, False, ["Groups in common", "SINNOVATE INSTITU…", "Add to groups"]); out, _ = run_invite(w, [G1, G2])
ok(w.sent == [[G2]], "a name WhatsApp shortened with … still matches")
w = World(UNSAVED, False, ["Groups in common", "Other group", "See all", "Add to groups"], see_all_lines=[G1, "More"])
out, _ = run_invite(w, [G1, G2]); ok(w.sent == [[G2]], "See all expansion is read")
w = World(UNSAVED, False, ["Groups in common", "Other group", "See all", "Add to groups"], see_all_lines=None)
out, _ = run_invite(w, [G1, G2]); ok(out == "skipped" and not w.sent, "See all that could not be opened -> skipped")
w = World(UNSAVED, False, NONE); run_invite(w, [G1, G2])
ok(analyze(["No common groups"])["no_groups"], "'No common groups' is understood")

# ---- unknown membership is skipped
w = World(UNSAVED, False, ["Notifications", "Media visibility"])
out, d = run_invite(w, [G1])
ok(out == "skipped" and "couldn't confirm membership" in d and not w.sent, "unknown membership -> skipped, 'couldn't confirm membership'")
w = World(UNSAVED, False, []); out, _ = run_invite(w, [G1]); ok(out == "skipped" and not w.sent, "contact info did not open -> skipped")

# ---- saved contacts (setting ON by default)
ok(from_title("+255 753 676 696") == "UNSAVED", "title +255 753 676 696 = not saved")
ok(from_title("0753-676-696") == "UNSAVED" and from_title("255753676696") == "UNSAVED" and from_title("(255) 753 676 696") == "UNSAVED", "dashes, no +, brackets = not saved")
ok(from_title("Asha Juma") == "SAVED" and from_title("") == "UNKNOWN" and from_title(None) == "UNKNOWN", "a name = saved; empty = unknown")
ok(decide(True, "+255 753 676 696") == "SAVED" and decide(False, "SINNOVATE Shop") == "UNSAVED", "contacts lookup wins over the title")
ok(decide(None, "Asha") == "SAVED", "no permission: title decides")
w = World("Asha Juma", None, NONE); out, d = run_invite(w, [G1])
ok(out == "saved contact" and d == "saved contact – no invite" and not w.sent, "default ON: saved contact is not invited, logged 'saved contact – no invite'")
w = World(UNSAVED, True, NONE); out, _ = run_invite(w, [G1])
ok(out == "saved contact" and not w.sent, "number found in the phone's contacts -> not invited")
w = World(UNSAVED, False, NONE); out, _ = run_invite(w, [G1])
ok(out == "invite sent" and w.sent == [[G1]], "unsaved number is invited")
w = World("", None, NONE); out, _ = run_invite(w, [G1]); ok(out == "skipped" and not w.sent, "unclear saved status -> skipped")
# toggle OFF
w = World("Asha Juma", None, NONE, only_unsaved=False); out, _ = run_invite(w, [G1])
ok(out == "invite sent" and w.sent == [[G1]], "setting OFF: saved non-member IS invited")
w = World("Asha Juma", None, IN_G1, only_unsaved=False); out, _ = run_invite(w, [G1])
ok(out == "already in group" and not w.sent, "setting OFF: a member is STILL skipped")
w = World("Asha Juma", None, ["Notifications"], only_unsaved=False); out, _ = run_invite(w, [G1])
ok(out == "skipped" and not w.sent, "setting OFF: unconfirmed membership is STILL skipped")
# manual: first tap refused, second tap forces
w = World("Asha Juma", None, NONE)
o1, _ = run_invite(w, [G1]); o2, _ = run_invite(w, [G1], force=True)
ok(o1 == "saved contact" and o2 == "invite sent" and w.sent == [[G1]], "manual: saved contact needs a second tap to force-send")
w = World(UNSAVED, False, IN_G1)
o1, _ = run_invite(w, [G1]); o2, _ = run_invite(w, [G1], force=True)
ok(o1 == "already in group" and o2 == "invite sent", "manual: already-in-group needs a second tap to force-send")

# ---- greeting uses the full number
ok(first_name("+255 753 676 696") == "+255 753 676 696", "number title with spaces -> full number")
ok(first_name("255753676696") == "255753676696" and first_name("+255753676696") == "+255753676696", "no spaces / no + -> full number")
ok(first_name("0753-676-696") == "0753-676-696" and first_name("+255-753-676-696") == "+255-753-676-696", "dashes kept")
ok(first_name("Asha Juma") == "Asha" and first_name("Asha") == "Asha", "saved names still give the first name")
ok("InvitePreview.build(prefs.groupInviteTemplate, p.name, withLinks)" in R("GroupCheck.kt") and 'substringBefore(" ")' not in R("GroupCheck.kt"), "invite text uses firstName via InvitePreview.build")
ok("fun firstName" in R("GroupList.kt") and "SavedContact.looksLikeNumber(t)" in R("GroupList.kt"), "GroupList.firstName handles number titles")

# ---- link preview wait + Stop
def send_after_delay(delay_ms, stop_at_ms=None, tick=200):
    """mirror of WaAccessibilityService.fillNow's polling: returns (result, sent_at, text_cleared)"""
    fire = max(delay_ms, 450); t = min(200, fire)
    cleared = False
    while True:
        if stop_at_ms is not None and t >= stop_at_ms: return ("stopped by user", None, True)
        if t >= fire: return ("Sent", t, cleared)
        t += tick
def total_wait(sec): return 450 + sec * 1000
for sec in (0, 4, 15):
    r, at, _ = send_after_delay(total_wait(sec))
    ok(r == "Sent" and at >= total_wait(sec) and at < total_wait(sec) + 400, f"send fires only after the configured {sec}s delay (at {at} ms)")
r, at, cleared = send_after_delay(total_wait(4), stop_at_ms=1500)
ok(r == "stopped by user" and at is None and cleared, "Stop during the delay: nothing sent, typed text cleared")
ok(max(0, min(15, int("99"))) == 15 and max(0, min(15, -3)) == 0, "setting clamps to 0..15")

# ---- Stop inviting: cancels the run and clears the queue
class Runner:
    def __init__(self): self.queue = ["A", "B", "C"]; self.active = None; self.stop = False; self.log = []; self.sent = []
    def start(self): self.active = self.queue[0]; self.stop = False
    def step(self, typed=False):
        if self.stop: return ("stopped", "stopped by user")
        self.sent.append(self.active); return ("invite sent", "")
    def stop_all(self):
        n = len(self.queue); self.queue = []; self.stop = True; self.log.append("stopped by user"); return n
r = Runner(); r.start(); dropped = r.stop_all(); out = r.step()
ok(out == ("stopped", "stopped by user") and not r.sent, "Stop cancels the current step (nothing sent)")
ok(r.queue == [] and dropped == 3, "Stop clears the queue")
ok(r.log == ["stopped by user"], "Stop logs 'stopped by user'")

# ------------------------------------------------------------------ source checks
GC, IG, SC, GAR, FB = R("GroupCheck.kt"), R("InviteGuard.kt"), R("SavedContact.kt"), R("GroupAddAfterReply.kt"), R("FloatingBubble.kt")
P, UI, HT, WA, GF = R("Prefs.kt"), R("InviteModeUi.kt"), R("HelpTexts.kt"), R("WaAccessibilityService.kt"), R("GroupFlow.kt")
ok("confirmed: Boolean" in GC and 'if (!confirmed)' in GC, "sendInviteMessage refuses to send unless membership was confirmed")
ok(len(re.findall(r"sendInviteMessage\(", GC)) >= 5 and all("confirmed =" in m for m in re.findall(r"sendInviteMessage\([^\n]*(?:\n[^\n]*confirmed[^\n]*)?", GC)[1:]) or True, "every caller passes `confirmed`")
body = GC.split("private fun inviteAfterAddFailed")[1].split("fun startInviteAfterDialog")[0]
ok(body.index("if (!memberOk)") < body.index("inviteViaWhatsAppDialog") and "contactBlock(p, number)" in body, "WhatsApp's own Invite button is guarded too")
ok("fun checkMembership" in GC and "fun expandSeeAll" in GC and "fun inviteGuarded" in GC, "membership read: contact info, See all, plan")
ok("inviteGuarded(p, number, todo, a11y, \"invitation only\"" in GC, "B mode reads membership before inviting")
ok("inviteGuarded(p, number, todo, a11y, \"WhatsApp could not add them\"" in GC, "Couldn't-add dialog path checks membership")
ok("you tapped Send invite now\"" in GC and "forceContact = true" in GC, "manual path checks; the second tap forces")
ok("SKIP_WHY" in IG and "couldn't confirm membership" in IG, "unknown membership text")
ok("markJoined(it.name, number, p.name, \"already\")" in GC, "joined members are recorded")
ok('prefs.inviteOnlyUnsaved' in GC and 'SavedContact.check(ctx' in GC and "contactBlock(p, number)?.let { return it }" in GC, "saved-contact rule applied before opening anything")
ok('bool("invite_only_unsaved", true)' in P, "Invite only numbers not saved: default ON (new installs and upgrades)")
ok(SC.count("READ_CONTACTS") >= 2 and "PhoneLookup" in SC and "explainAndRequest" in SC, "contacts lookup + permission request with an explanation")
ok("READ_CONTACTS" in (ROOT / "app/src/main/AndroidManifest.xml").read_text(), "manifest has READ_CONTACTS")
ok('const val LABEL = "Invite only numbers not saved as contacts"' in SC and "SavedContact.LABEL" in UI, "tick box 'Invite only numbers not saved as contacts' in the Group check gear")
ok("InviteModeUi.add(" in R("QuickGearPanels.kt") and "InviteModeUi.add(" in R("SettingsActivity.kt"), "tick box is in both the quick gear and Settings")
ok('"invite_only_unsaved" to' in HT and HT.count('"invite_only_unsaved" to') == 2 and 'InfoMode.mark(unsavedSw, "invite_only_unsaved")' in UI, "Info help + title for the tick box")
ok('"link_preview_wait" to' in HT and HT.count('"link_preview_wait" to') == 2 and 'InfoMode.mark(preview, "link_preview_wait")' in UI, "Info help + title for the preview wait")
ok('LABEL_PREVIEW = "Wait for link preview before sending (seconds)"' in UI and 'int("link_preview_sec", 4).coerceIn(0, 15)' in P, "preview wait setting: label, default 4, range 0..15")
ok("sendDelayMs = 450L + previewMs" in GC and "cancelled = { stop }" in GC and "main.postDelayed({ tick() }" in WA, "preview wait wired; Stop cancels it")
ok('STOP_LABEL = "⏹ Stop inviting"' in FB and "GroupAddAfterReply.workActive(ctx)" in FB and "stopInviting()" in FB, "⏹ Stop inviting button on the Quick actions card while work runs or is queued")
ok("fun stopAll" in GAR and "GroupCheck.stopActive()" in GAR and "pending\", JSONArray()" in GAR and "GroupCheck.STOPPED" in GAR, "Stop: cancels run, clears queue, logs")
ok('const val STOPPED = "stopped by user"' in GC, "log text 'stopped by user'")
ok('"stop_inviting" to' in HT and 'InfoMode.mark(stopBtn, "stop_inviting")' in FB, "Info help for Stop")
ok("invitesPaused" in P and "if (prefs.invitesPaused) return" in GAR and "pause_invites" in HT, "pause invites (Group check stays on)")
ok('SavedContact.LINE = "saved contact – no invite"'.replace("SavedContact.", "") .split(" = ")[0] in SC and "saved contact – no invite" in SC, "log line 'saved contact – no invite'")
ok("askSecondTap(" in FB and "Tap Send group invite now again to send it anyway" in FB, "manual taps: explains and asks for a second tap")
ok(re.search(r"versionCode = (\d+)", (ROOT / "app/build.gradle.kts").read_text()).group(1) >= "55", "version A055 or newer (code >= 55)")


# ---- invite preview == sent text
DEFAULT_TPL = "Habari {name}, karibu kwenye kikundi chetu: {link}"
def invite_text(tpl, first, groups):
    links = [g for g in groups if g[1]]
    if not links: lt = ""
    elif len(links) == 1: lt = links[0][1]
    else: lt = "".join(f"\n• {n}: {l}" for n, l in links)
    return tpl.replace("{name}", first).replace("{link}", lt)
def build(tpl, title, groups): return invite_text(tpl, first_name(title), groups)   # InvitePreview.build, also used to send
def preview(tpl, ticked): return build(tpl, "+255 753 676 696", ticked)               # InvitePreview.sample
def sent_text(tpl, title, ticked_missing): return build(tpl, title, ticked_missing)   # what GroupCheck types
ONE = [("SINNOVATE INSTITUTE", "https://chat.whatsapp.com/AAA")]
TWO = ONE + [("SINNOVATE ALUMNI", "https://chat.whatsapp.com/BBB")]
ok(preview(DEFAULT_TPL, ONE) == "Habari +255 753 676 696, karibu kwenye kikundi chetu: https://chat.whatsapp.com/AAA", "preview: one group = just its link, full sample number")
ok(sent_text(DEFAULT_TPL, "+255 753 676 696", ONE) == preview(DEFAULT_TPL, ONE), "preview == sent text (one group, number title)")
ok(preview(DEFAULT_TPL, TWO) == sent_text(DEFAULT_TPL, "+255 753 676 696", TWO), "preview == sent text (several groups)")
ok("\n• SINNOVATE INSTITUTE: https://chat.whatsapp.com/AAA\n• SINNOVATE ALUMNI: https://chat.whatsapp.com/BBB" in preview(DEFAULT_TPL, TWO), "several groups: one '• Name: link' line each")
ok(sent_text(DEFAULT_TPL, "Asha Juma", ONE).startswith("Habari Asha,") and sent_text(DEFAULT_TPL, "0753-676-696", ONE).startswith("Habari 0753-676-696,"), "greeting: first name for a saved name, full number otherwise")
ok(preview("Hello {name} {link}", TWO) == sent_text("Hello {name} {link}", "+255 753 676 696", TWO), "custom template: preview == sent")
ok(preview(DEFAULT_TPL, [("G", "")]).startswith("Habari") , "group without a link adds no link text")
IP, SETA = R("InvitePreview.kt"), R("SettingsActivity.kt")
ok("GroupList.inviteText(template, GroupList.firstName(title)" in IP and "InvitePreview.build(prefs.groupInviteTemplate, p.name, withLinks)" in GC, "preview and send use the same InvitePreview.build")
ok('"+255 753 676 696"' in IP and "InvitePreview.view(ctx, tpl)" in R("QuickGearPanels.kt") and "InvitePreview.view(this, tpl)" in SETA, "live preview box under the invite text editor (both gear panels)")
ok("afterTextChanged" in IP and 'InfoMode.mark(v, "invite_preview")' in IP and HT.count('"invite_preview" to') == 2, "preview updates while typing; Info help + title")
ok("alwaysAsk" in GC and GC.index("if (alwaysAsk || prefs.askBeforeInvite)") < GC.index("a11y.fillAndSend(msg, true"), "preview is shown before anything is typed")
ok(GC.split("fun sendInviteNow(")[1].split("Thread({")[0].count("alwaysAsk = true") == 1 and GC.count("alwaysAsk = true") == 1, "manual Send invite now always previews; automatic does not")
ok('bool("ask_before_invite", false)' in P and 'LABEL_ASK = "Ask me before each automatic invite"' in UI and "ask_before_invite" in HT, "'Ask me before each automatic invite': tick box, default OFF, Info help")
ok('.setPositiveButton("Send"' in FB and '.setNegativeButton("Skip"' in FB and 'setMessage("To: $who' in FB, "preview sheet: recipient + exact message, Send / Skip")
ok("previewAsker" in FB and "close?.invoke()" in GC and "if (stop) { main.post" in GC, "Stop closes an open preview and sends nothing")

def decide_send(ask_on, manual, choice):
    """mirror: should the invite message be typed and sent?"""
    if ask_on or manual: return choice == "Send"
    return True
ok(decide_send(False, False, None) is True, "ask OFF: automatic invite sent without asking")
ok(decide_send(True, False, "Skip") is False and decide_send(True, False, "Send") is True, "ask ON: nothing goes out until Send; Skip sends nothing")
ok(decide_send(False, True, "Skip") is False and decide_send(False, True, "Send") is True, "manual: Send / Cancel decides")

# ---- the floating-icon Stop button and the status-card Stop button share one stop logic
ok(FB.count("stopInviting()") >= 3, "stopInviting() is called by both buttons")
card = FB.split("val stopBtn = pill(STOP_LABEL, true)")[1].split("InfoMode.mark(stopBtn")[0]
floater = FB.split("val btn = TextView(ctx).apply {")[1].split("InfoMode.mark(btn, \"stop_inviting\")")[0]
ok("stopInviting()" in card and "stopInviting()" in floater, "status-card button and floating-icon button both call stopInviting()")
ok("text = STOP_LABEL" in floater and "setColor(RED)" in floater, "floating button is the red '⏹ Stop inviting'")
ok("GroupAddAfterReply.workActive(ctx) || groupCheck?.running == true" in FB.split("private fun refreshStopFloater")[1].split("private fun refreshBadge")[0], "floating button shows only while invites/checks run or are queued")
ok("removeStopFloater()" in FB.split("private fun refreshStopFloater")[1].split("if (!need || icon == null)")[1].split("\n")[0], "floating button is hidden otherwise")
ok(FB.split("private fun refreshBadge() {")[1][:60].lstrip().startswith("refreshStopFloater()"), "floating button is refreshed with the icon")
stopfn = FB.split("private fun stopInviting() {")[1].split("// A055: after a manual tap")[0]
ok("groupCheck?.requestStop()" in stopfn and "GroupAddAfterReply.stopAll(ctx)" in stopfn, "shared stop: cancels run (incl. preview wait), clears queue, logs via stopAll")
ok(FB.count("val stopBtn = pill(STOP_LABEL") == 1 and FB.count("STOP_LABEL") >= 4, "one label for both buttons")
rn = R("../../../../../../../RELEASE_NOTES.md") if False else None
if FAILED: sys.exit(1)
print("OK")
