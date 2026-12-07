"""A045: Scan Waiting list, Reply to all now, progress + badges, smaller inline gears."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

# mirrors of WaitScanState
def row_badge(unanswered, state):
    return "✔" if not unanswered else ("⏳" if state == "N" else "❓")
def line(checked, total, still, stopped):
    if not stopped and checked >= total:
        return f"✔ Scan done – {checked} checked, {still} still unanswered"
    return f"⚠ Scan stopped – {total - checked} of {total} not checked ({still} still unanswered so far)"
assert row_badge(False, None) == "✔" and row_badge(True, "N") == "⏳" and row_badge(True, None) == "❓"
assert line(12, 12, 2, False) == "✔ Scan done – 12 checked, 2 still unanswered"
assert line(7, 12, 1, True).startswith("⚠ Scan stopped – 5 of 12 not checked")

# strict judge: in the Waiting scan only known / this chat's greetings are ignored
def judge(msgs, learned, strict):
    last_in = max([i for i, m in enumerate(msgs) if not m[0]], default=-1)
    if last_in < 0: return (False, None, False)
    trailing = msgs[last_in + 1:]
    if not trailing: return (True, msgs[last_in][1], False)
    had = any(m[0] for m in msgs[:last_in])
    g = all(t.lower() in learned for _, t in trailing) or (not strict and not had and len(trailing) <= 3)
    return (True, msgs[last_in][1], True) if g else (False, msgs[last_in][1], False)
chat = [(False, "Hello"), (True, "greeting text")]
assert judge(chat, {"greeting text"}, True)[0] is True          # greeting seen live for this chat: still unanswered
assert judge(chat, set(), True)[0] is False                      # unknown outgoing text = a reply (manual): answered
assert judge([(True, "x")], set(), True)[0] is False             # only our messages visible: answered

W = R("WaitingScan.kt")
for k in ['"Scanning ${i + 1} of $total… ${ch.name}"', "WaitScanState.line(", "strict = true", "store.markReplied(ch.key",
          "store.refreshFromScan(", "fun replyAll(", "replyNowOnScreen(cb, true)", "answerNow(ch.key, cb, approvedByTap = true)",
          "prefs.replyDelayMin", "GroupGuard.canAutoSend", "notChecked"]:
    ok(k in W, "WaitingScan has " + k)
S = R("ChatStore.kt")
ok("fun noteGreeting(" in S and "fun greetingsFor(" in S and "fun refreshFromScan(" in S, "store helpers")
ok("store.noteGreeting(chatKey, m.text)" in R("WaListenerService.kt"), "live auto-greetings remembered per chat")
O = R("ChatOpener.kt")
ok("api.whatsapp.com/send?phone=" in O and "clickSearchIcon" in O and "clickChatsRow" in O, "chat opener: row, number, search")
F = R("FloatingBubble.kt")
ok("waitingTools(b, waitRed.size)" in F and "🔎  Scan Waiting list" in F, "Scan Waiting list button on the Waiting tab")
ok("Rescan all chats (old and new)" in F and "Quick scan (last" in F, "rescan + quick chats-list scan from the Waiting tab")
ok("progressBarStyleHorizontal" in F and "isIndeterminate = p.total <= 0" in F, "determinate progress bar")
ok("▶  Continue (" in F and "▶  Continue scan" in F, "Continue after a stopped scan")
ok("↩  Reply to all now" in F, "Reply to all now")
ok("WaitScanState.rowBadge(" in F, "row badges")
ok("prefs.lastWaitScanLine" in F and "prefs.lastScanLine" in F, "last results stay shown")
for k in ["wait_scan", "reply_all_now", "log_backup"]:
    ok(f'"{k}"' in R("HelpTexts.kt"), "help " + k)
ok(int(re.search(r"versionCode = (\d+)", (ROOT / "app/build.gradle.kts").read_text()).group(1)) >= 45, "version")
print("PASS test_waiting_scan.py")
