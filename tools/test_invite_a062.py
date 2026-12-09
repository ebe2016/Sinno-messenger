#!/usr/bin/env python3
"""A062: group invite text problems.
 1. the Preview did not follow what was typed (it ignored the link box and used the link saved earlier)
 2. the Save button did not show saved / edited (the overlay "Save group options" had no state; validation errors were silent)
 3. the sent message still had old text: WhatsApp's "Follow this link to join my WhatsApp group: <url>" sentence had been pasted
    into the link box and went out inside every invitation; an old open copy of a panel could also write old text back.
Mirrors GroupList.cleanLink / GroupList.withLiveLink / InvitePreview. Run: python3 tools/test_invite_a062.py"""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

GL, IP, PR, SA, QG, FB, SS, GC = (R(n) for n in ("GroupList.kt", "InvitePreview.kt", "Prefs.kt", "SettingsActivity.kt",
                                                  "QuickGearPanels.kt", "FloatingBubble.kt", "SectionSave.kt", "GroupCheck.kt"))

# ---- models --------------------------------------------------------------------------------------------------------
URL = re.compile(r"https?://[^\s<>\"']+", re.I)
def clean_link(raw):
    t = raw.strip()
    m = URL.search(t)
    if not m: return t
    u = m.group(0).rstrip(".,;:)]!?")
    if "://chat.whatsapp.com/" in u.lower(): u = u.split("?")[0].split("#")[0]
    return u

def invite_text(tpl, name, groups):
    links = [(n, clean_link(l)) for (n, l) in groups if l.strip()]
    links = [(n, l) for (n, l) in links if l]
    if not links: lt = ""
    elif len(links) == 1: lt = links[0][1]
    else: lt = "".join("\n• %s: %s" % (n, l) for n, l in links)
    return tpl.replace("{name}", name).replace("{link}", lt)

def with_live(all_groups, ticked, live):
    primary = next((g for g in all_groups if g["sel"] and g["name"]), None) or (all_groups[0] if all_groups else None)
    if not ticked: return [] if not live.strip() else [("", live)]
    return [(g["name"], live if primary and g["id"] == primary["id"] else g["link"]) for g in ticked]

SHARE = "Follow this link to join my WhatsApp group: https://chat.whatsapp.com/E8Xu9tn5tTl8bokwRESUsR?s=sh&p=a&iam=2"
CODE = "https://chat.whatsapp.com/E8Xu9tn5tTl8bokwRESUsR"
TPL = "Hello {name}, You're welcome to join the SINNOVATE INSTITUTE WhatsApp group.:\n\n{link}"

ok(clean_link(SHARE) == CODE, "WhatsApp's share sentence is cut down to the group address")
ok(clean_link(CODE) == CODE and clean_link("  " + CODE + "  ") == CODE, "a plain link is kept (spaces trimmed)")
ok(clean_link(CODE + "?mode=ems_copy_c") == CODE, "tracking query of a chat.whatsapp.com link is dropped")
ok(clean_link("https://example.org/join?x=1") == "https://example.org/join?x=1", "another site's link keeps its query")
ok(clean_link("") == "" and clean_link("no link yet") == "no link yet", "blank / no web address stays as typed (Save then refuses it)")
ok(clean_link("Join: " + CODE + ".") == CODE, "a trailing full stop is not part of the link")
# the sentence of the bug report
msg = invite_text(TPL, "+255 753 676 696", [("Group 2", SHARE)])
ok("Follow this link" not in msg and msg.endswith("\n\n" + CODE), "the sent text never carries 'Follow this link to join my WhatsApp group:'")
ok(msg.startswith("Hello +255 753 676 696, You're welcome"), "the saved template is the text that is sent")

# ---- live preview ----------------------------------------------------------------------------------------------------
g1 = {"id": "g1", "name": "Group 2", "link": SHARE, "sel": True}
shown = invite_text(TPL, "x", with_live([g1], [g1], SHARE))
typed = invite_text(TPL, "x", with_live([g1], [g1], CODE))
ok("Follow this link" not in typed and typed.endswith(CODE), "typing in the link box changes the preview at once")
typed2 = invite_text(TPL, "x", with_live([g1], [g1], "https://chat.whatsapp.com/NEW"))
ok(typed2.endswith("https://chat.whatsapp.com/NEW"), "every new character of the link shows in the preview")
ok(with_live([], [], "") == [] and with_live([], [], CODE) == [("", CODE)], "no group yet: the link box alone makes the preview")
g2 = {"id": "g2", "name": "Group 1", "link": "https://chat.whatsapp.com/OTHER", "sel": True}
lv = with_live([g1, g2], [g1, g2], CODE)
ok(lv[0][1] == CODE and lv[1][1] == "https://chat.whatsapp.com/OTHER", "only the first ticked group takes the link box text")

ok("fun cleanLink(raw: String): String" in GL and "fun withLiveLink(" in GL, "GroupList.cleanLink / withLiveLink exist")
ok("cleanLink(it.link)" in GL.split("fun inviteText")[1].split("fun summary")[0], "inviteText (preview AND sender) cleans every link")
ok("link = cleanLink(link)" in GL and "cleanLink(link), true)" in GL, "adding / editing a group stores only the address")
ok("GroupList.cleanLink(v)" in PR.split("var groupInviteLink")[1].split("var groupInviteTemplate")[0], "Prefs.groupInviteLink stores only the address")
ok("InvitePreview.build(prefs.groupInviteTemplate" in GC, "the sender reads the saved template at send time (single key group_invite_tpl)")
ok(len(re.findall(r'"group_invite_tpl"', PR)) == 2 and 'group_invite_tpl' not in (SA + QG + FB + GC), "one key for the message, no second copy")
ok("link: EditText? = null" in IP and "link?.addTextChangedListener(watcher)" in IP and "override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { paint() }" in IP,
   "InvitePreview repaints on every key in the message box AND the link box")
ok("InvitePreview.view(this, tpl, { GroupList.selected(prefs.inviteGroups) }, link, { prefs.inviteGroups })" in SA, "Settings preview follows the link box")
ok("InvitePreview.view(ctx, tpl, { GroupList.selected(prefs.inviteGroups) }, link, { prefs.inviteGroups })" in FB, "bubble group panel has the live preview")
ok("GroupList.selected(prefs.inviteGroups) }))" in QG and "GroupList.selected(groups) })" not in QG.split("InvitePreview.HEADING")[1][:200], "gear preview reads the current groups, not a copy from when the panel was built")

# ---- saved / edited state --------------------------------------------------------------------------------------------
ok('save.button {' in FB.split("private fun groupPicker")[1] and 'pill("Save group options"' not in FB, "bubble 'Save group options' is a SectionSave button now (grey Saved ✓ / green when edited)")
seg = FB.split("private fun groupPicker")[1].split("val g = prefs.groupCheckName")[0]
for k in ('"name"', '"link"', '"tpl"', '"dmin"', '"dmax"'):
    ok(".watch(%s" % k in seg, "bubble panel watches %s" % k)
ok('save.set("which"' in seg, "bubble panel: changing the default group radio makes Save green")
sec = SA.split("private fun addGroupCard")[1].split("// ---- A024")[0]
for k in ('.watch("link"', '.watch("tpl"', '.watch("dmin"', '.watch("dmax"', '.watch("name"'):
    ok(k in sec, "Settings group card watches " + k)
ok("fun fail(why: String)" in SS and "showStatus(why, ok = false)" in SS, "SectionSave.fail shows the reason in red under the button")
ok("track.fail(" in sec and "save.fail(" in seg, "a refused save says why (no more silent green button / 'Fix this section first')")
ok("hideKeyboard()" in SS and "alreadySaved" in SS and "Saved ✓" in SS, "keyboard closes, 'already saved' and 'Saved ✓' are kept from A061")

# model of the save decision incl. unchanged-box rule
def save(state_boxes, init, stored):
    out = dict(stored)
    for k, v in state_boxes.items():
        if v != init[k]: out[k] = v
    return out
stored_new = {"link": CODE, "tpl": "NEW TEXT"}      # saved elsewhere meanwhile
old_open = save({"link": "https://chat.whatsapp.com/X", "tpl": "OLD TEXT"}, {"link": SHARE, "tpl": "OLD TEXT"}, stored_new)
ok(old_open["tpl"] == "NEW TEXT" and old_open["link"].endswith("/X"), "an older open copy only writes the box that was changed (never puts old text back)")
for src, name in ((sec, "Settings"), (seg, "bubble")):
    ok("!= linkInit" in src and "!= tplInit" in src, name + " save writes only changed link / message")
ok("!= tplInit" in QG, "gear panel save writes the message only when changed")
ok("link.setText(prefs.groupInviteLink)" in sec and "link.setText(prefs.groupInviteLink)" in seg, "after Save the link box shows exactly what is stored")

# ---- one group per person is untouched --------------------------------------------------------------------------------
ok("val withLinks = GroupList.withLink(groups).let { if (forceContact) it else it.take(1) }" in GC, "one-group-per-person: automatic invite still carries ONE group link")
ok("personBlock(number, p.name)" in GC and "InviteGuard.SKIP_WHY" in GC, "A055-A058 gate (sendInviteMessage) unchanged")
sys.exit(1 if FAILED else 0)
