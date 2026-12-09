#!/usr/bin/env python3
"""A064 – redesign phase 1, step 2: the Inbox (Waiting · Officer · Handled) built from the existing records.
Mirrors InboxLogic.kt / NavShell.kt changes and checks the wiring. Run: python3 tools/test_inbox_a064.py"""
import pathlib, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

IL, NS, CS, FB, UA, TS, HT = (R(n) for n in ("InboxLogic.kt", "NavShell.kt", "ChatStore.kt", "FloatingBubble.kt", "UnansweredActivity.kt", "TabSettings.kt", "HelpTexts.kt"))
DAY = 86_400_000

def handled(chats, unanswered, now, hide_groups, days=7):
    frm = now - days * DAY
    out = []
    for c in chats:
        if hide_groups and c["group"]: continue
        at = max(c["repliedAt"], c["officerDoneAt"])
        if at <= 0 or at < frm or at > now + DAY: continue
        if unanswered(c["key"]): continue
        how = "Officer resolved" if c["officerDoneAt"] >= c["repliedAt"] and c["officerDoneAt"] > 0 else (c["reason"] or "Replied / marked handled")
        out.append((c["key"], at, how))
    return sorted(out, key=lambda x: -x[1])[:50]

def ago(now, t):
    if t <= 0: return ""
    m = (now - t) // 60000
    return "just now" if m < 1 else "%d min ago" % m if m < 60 else "%d h ago" % (m // 60) if m < 1440 else "yesterday" if m < 2880 else "%d days ago" % (m // 1440)

NOW = 1_800_000_000_000
def ch(k, rep=0, off=0, group=False, reason=""): return dict(key=k, repliedAt=rep, officerDoneAt=off, group=group, reason=reason)
chats = [ch("a", NOW - 3600_000, reason="replied by you"), ch("b", NOW - 8 * DAY), ch("c", NOW - 60_000), ch("d", 0, NOW - 120_000),
         ch("e", NOW - 600_000, group=True), ch("f", 0, 0), ch("g", NOW - 5 * DAY, NOW - 2 * DAY)]
h = handled(chats, lambda k: k == "c", NOW, True)
ok([x[0] for x in h] == ["d", "a", "g"], "Handled: last 7 days, newest first, not waiting again, groups hidden when Waiting hides them")
ok(dict((x[0], x[2]) for x in h) == {"d": "Officer resolved", "a": "replied by you", "g": "Officer resolved"}, "Handled wording: Officer resolved / the recorded reason")
ok([x[0] for x in handled(chats, lambda k: False, NOW, False)][:2] == ["c", "d"], "a group chat shows when groups are not hidden")
ok(len(handled([ch(str(i), NOW - i * 1000) for i in range(80)], lambda k: False, NOW, False)) == 50, "Handled shows at most 50")
ok(ago(NOW, NOW - 30_000) == "just now" and ago(NOW, NOW - 5 * 60_000) == "5 min ago" and ago(NOW, NOW - 3 * 3600_000) == "3 h ago"
   and ago(NOW, NOW - 30 * 3600_000) == "yesterday" and ago(NOW, NOW - 3 * DAY) == "3 days ago", "time ago wording")

# sources
ok("val at = maxOf(c.repliedAt, c.officerDoneAt)" in IL and "if (unanswered(c.key)) return@mapNotNull null" in IL and "HANDLED_MAX = 50" in IL and "HANDLED_DAYS = 7" in IL, "InboxLogic.handled matches the model")
ok('val officerDoneAt: Long = 0L' in CS and 'o.optLong("officerDoneAt")' in CS and 'put("officerDoneAt", System.currentTimeMillis())' in CS, "officerDoneAt is an additive field written on Resolve")
ok("fun handledRecent(" in CS, "ChatStore.handledRecent reads the existing chats.json (no new list)")
ok("val INBOX_TABS = listOf(TAB_WAITING, TAB_OFFICER, TAB_HANDLED)" in NS and "TAB_OFFICER, TAB_WAITING, TAB_HANDLED -> INBOX" in NS, "Inbox lists: Waiting · Officer · Handled")
ok("if (lastInbox == TAB_OFFICER || lastInbox == TAB_HANDLED) lastInbox else TAB_WAITING" in NS, "Inbox reopens the list used last")
ok("TAB_HANDLED -> TAB_WAITING" in NS, "small card / half screen: a stored Handled tab shows Waiting (three chips kept there)")
ok('else if (tab == "handled") FILTER_WAITING' in TS and '"handled" -> "tab_handled"' in TS, "Handled gear / Info mapping")
ok("store.handledRecent()" in FB and "renderHandled(b, handled)" in FB, "Handled list rendered")
ok('"Open chat" to { ManualReplyWatch.open(host, ch) }' in FB and 'UnansweredActivity.openDraft(host, ch.key)' in FB and 'clearLabel = "Mark handled"' in FB and "store.noteAnswered(ch.key)" in FB,
   "Waiting: Open chat (existing flow), Draft reply (existing AI draft), Mark handled (existing noteAnswered)")
ok('clearLabel = "Resolve"' in FB and "store.officerDone(o.key); renderBody() })" in FB and "UnansweredActivity.openDraft(host, o.key, officer = true)" in FB,
   "Officer: Open chat, Draft reply, Resolve (existing officerDone)")
ok("ConfirmClear.bind(c, prefs, clearLabel" in FB, "Mark handled / Resolve honour 'confirm before clearing'")
ok("minHeight = dp(48)" in FB.split("private fun inboxActions")[1].split("private fun renderHandled")[0], "Inbox buttons ≥ 48 dp")
ok("EXTRA_DRAFT_KEY" in UA and "if (ch != null) draft(ch)" in UA, "UnansweredActivity starts the same draft flow for one chat")
for k in ("tab_handled", "inbox_open", "inbox_draft", "inbox_done", "inbox_resolve"):
    ok(HT.count('"%s" to' % k) == 2, "help + title for " + k)
ok("it.take(1)" in R("GroupCheck.kt"), "one-group-per-person rule untouched")
sys.exit(1 if FAILED else 0)
