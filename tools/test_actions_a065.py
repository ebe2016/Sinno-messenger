#!/usr/bin/env python3
"""A065 – redesign phase 1, step 3: the compact Actions panel (small floating card and half screen).
Mirrors ActionsSheet.kt and checks the wiring in FloatingBubble. Run: python3 tools/test_actions_a065.py"""
import pathlib, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

AS, FB, HT = R("ActionsSheet.kt"), R("FloatingBubble.kt"), R("HelpTexts.kt")

def items(chat_open, running, reply, course):
    out = ["stop"] if running else []
    chat = [x for x, on in (("reply", reply), ("course", course)) if on]
    out += (chat + ["inbox"]) if chat_open else (["inbox"] + chat)
    return out + ["more", "open_app"]

ok(items(True, False, True, True) == ["reply", "course", "inbox", "more", "open_app"], "in a WhatsApp chat: reply and course link first")
ok(items(False, False, True, True) == ["inbox", "reply", "course", "more", "open_app"], "no chat in front: Inbox first, chat actions after")
ok(items(True, True, True, True)[0] == "stop", "running invites: ⏹ Stop inviting always on top")
ok(items(True, False, False, True) == ["course", "inbox", "more", "open_app"], "hidden quick actions stay hidden (existing switches)")
ok(items(False, False, False, False)[-2:] == ["more", "open_app"], "More actions and Open SINNOGRAM always there")

ok("if (invitesRunning) out.add(STOP)" in AS and "if (chatOpen) { out.addAll(chatActions); out.add(INBOX) }" in AS, "ActionsSheet.items matches the model")
ok('if (automatic) "🤖  SINNO reply (sends)" else "🤖  Draft reply"' in AS, "reply label says whether it sends (Automatic) or drafts (Manual)")
ok('fun inboxTab(stored: String?): String = if (stored == NavShell.TAB_OFFICER) NavShell.TAB_OFFICER else NavShell.TAB_WAITING' in AS, "compact Inbox shows Waiting / Officer")

comp = FB.split("private fun renderCompact")[1].split("// A064: Inbox → Handled")[0]
ok("if (!barShown && compactView == ActionsSheet.VIEW_ACTIONS) { renderCompact(b)" in FB, "small card / half screen open on the compact Actions panel (no tab chips)")
for h in ("stopInviting()", "withOpenChat { screenReply(courseOnly = false) }", "withOpenChat { screenReply(courseOnly = true) }", "openFullScreen()"):
    ok(h in comp, "reuses the existing handler: " + h)
ok("compactView = ActionsSheet.VIEW_INBOX" in comp and "compactView = ActionsSheet.VIEW_MORE" in comp, "Inbox and More actions open inside the panel")
ok("v.minHeight = dp(48)" in comp and "contentDescription" in comp, "buttons ≥ 48 dp with spoken names")
ok('chip("‹ Actions", false, mint = true)' in FB and "back.minHeight = dp(44)" in FB, "‹ Actions chip leads back")
ok("compactView = ActionsSheet.VIEW_ACTIONS          // A065" in FB.split("private fun openPanel")[1][:300], "the panel always opens on Actions")
ok("NavShell.TAB_QUICK -> ActionsSheet.VIEW_MORE" in FB, "drawer Quick actions / Officer / Waiting open the matching compact view")
ok("ActionsSheet.VIEW_INBOX -> ActionsSheet.inboxTab(" in FB and "else -> NavShell.TAB_QUICK" in FB, "gear / Info follow the compact view")
ok("barShown = NavShell.showBar(embedded, m)" in FB, "app screen and full-height panel keep the bottom bar (A063/A064 unchanged)")
for k in ("compact_chat", "compact_back", "compact_inbox", "compact_more", "compact_open_app"):
    ok(HT.count('"%s" to' % k) == 2, "help + title for " + k)
ok("it.take(1)" in R("GroupCheck.kt"), "one-group-per-person rule untouched")
sys.exit(1 if FAILED else 0)
