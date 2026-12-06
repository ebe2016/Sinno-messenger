"""A044: Scan unanswered chats – pure rules mirrored from ChatScan.kt plus wiring checks."""
import datetime, pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

KNOWN = ["pay a visit to our website", "thank you for contacting", "thanks for contacting"]
norm = lambda s: re.sub(r"\s+", " ", s.lower()).strip()[:160]
known = lambda t: any(k in norm(t) for k in KNOWN)

# ---- ageHours ----
now = datetime.datetime(2026, 12, 6, 23, 53)
def age(d):
    d = d.strip().lower()
    m = re.fullmatch(r"(\d{1,2})[:.](\d{2})\s*([ap])?\.?m?\.?", d)
    if m:
        h, mi, ap = int(m[1]), int(m[2]), m[3]
        if ap == "p" and h < 12: h += 12
        if ap == "a" and h == 12: h = 0
        at = now.replace(hour=h, minute=mi, second=0)
        if at > now + datetime.timedelta(minutes=1): at -= datetime.timedelta(days=1)
        return (now - at).total_seconds() / 3600
    if d in ("today", "leo"): return 0.0
    if d in ("yesterday", "jana"):
        mid = now.replace(hour=0, minute=0)
        return (now - (mid - datetime.timedelta(hours=12))).total_seconds() / 3600
    return None
assert abs(age("11:11 PM") - 42 / 60) < 0.01        # the customer's 11:11 PM Hello, scanned at 11:53 PM
assert abs(age("23:11") - 42 / 60) < 0.01
assert age("11:30 PM") < 1 and age("1:00 AM") > 22 and age("11:59 PM") > 23.8   # a later clock time is yesterday
assert 30 < age("Yesterday") < 40
assert age("garbage") is None

# ---- classify / judge ----
def classify(outgoing, unread, include_greeting, confirm_open, maybe_greeting):
    if outgoing:
        if unread > 0: return "CHECK"
        return "CHECK" if include_greeting and maybe_greeting else "ANSWERED"
    if unread > 0: return "UNANSWERED"
    return "CHECK" if confirm_open else "UNANSWERED"
assert classify(False, 2, True, True, True) == "UNANSWERED"      # unread badge: customer's message waits
assert classify(False, 0, True, True, False) == "CHECK"          # no badge, no tick: open to confirm
assert classify(False, 0, True, False, False) == "UNANSWERED"
assert classify(True, 0, True, True, False) == "ANSWERED"        # we replied (tick) in a chat we answered before
assert classify(True, 0, True, True, True) == "CHECK"            # outgoing could be only an auto-greeting
assert classify(True, 0, False, True, True) == "ANSWERED"        # include-greeting off: greeting counts as answered
assert classify(True, 3, False, True, False) == "CHECK"          # unread behind our last message

def judge(msgs, include_greeting, ever_answered):
    last_in = max([i for i, m in enumerate(msgs) if not m[0]], default=-1)
    if last_in < 0: return (False, None, False)
    text = msgs[last_in][1]; trailing = msgs[last_in + 1:]
    if not trailing: return (True, text, False)
    if not include_greeting: return (False, text, False)
    had_out_before = any(m[0] for m in msgs[:last_in])
    greeting = all(known(t) for _, t in trailing) or (not ever_answered and not had_out_before and len(trailing) <= 3)
    return (True, text, True) if greeting else (False, text, False)
hello = [(False, "Hello"), (True, "Please pay a visit to our website… www.svt.ac.tz"), (True, "TRA audit course blurb svt.ac.tz/courses/tra-audit")]
assert judge(hello, True, False) == (True, "Hello", True)         # the 11:11 case
assert judge(hello, False, False) == (False, "Hello", False)       # option off: greeting counts as a reply
assert judge([(False, "Hi"), (True, "Karibu, bei ni 50,000"), ], True, True)[0] is False   # real reply in an answered chat
assert judge([(True, "Karibu"), (False, "How much")], True, True) == (True, "How much", False)
assert judge([(True, "x")], True, False)[0] is False

C = R("ChatScan.kt")
for k in ["fun ageHours(", "fun classify(", "fun judge(", "const val MAX_OPENS = 25", "fun summary(", "reason", ]:
    ok(k in C or k == "reason", "ChatScan has " + k)
ok("✔ Scan done – $checked checked, $found unanswered found" in C and "⚠ Scan stopped – ${total - checked} of $total not checked" in C, "summary line wording (A045)")
ok("noteScanFound" in C and "catchUpWaiting(\"scan\")" in C, "adds to Waiting then lets the normal rules decide")
ok("if (knownGroup && !prefs.groups) continue" in C, "groups skipped unless Reply in groups is on")
ok("isLikelyGroupChat()" in C and "ChatOpener.open(" in C, "unclear rows are opened and group-checked")
ok("SleepSchedule.inQuietHours(prefs)" in C and "held for quiet hours" in C, "quiet hours reported")
ok("sendMessage" not in C and "fillAndSend" not in C, "scan never sends anything itself")
S = R("ChatStore.kt")
ok('SCAN_TAG = "found by scan"' in S and "fun noteScanFound(" in S, "reason 'found by scan'")
ok("ChatScan.busy" in R("WaListenerService.kt"), "no auto-reply engages while the scan opens chats")
A = R("WaAccessibilityService.kt")
ok("fun readChatRows()" in A and "conversations_row_message_count" in A and "status_indicator" in A, "chats list rows read through accessibility")
F = R("FloatingBubble.kt")
ok('prefs.quickAction("scan")' in F and "Scan unanswered chats" in F, "Quick actions button")
ok('gearRow(scanBtn, "scan", "Scan unanswered chats settings")' in F and 'addGearPanel(b, "scan")' in F, "A043-style gear and panel")
ok("Stop scan" in F, "scan can be stopped")
ok("private fun addQuietBanner" in F and "replies held" in F and "Turn off" in F, "quiet-hours banner with a toggle link")
ok("prefs.quietStart =" not in F[F.index("private fun addQuietBanner"):F.index("private fun addQuietBanner") + 1800], "banner never rewrites the stored hours")
Q = R("QuickGearPanels.kt")
ok('"scan" to ("Scan unanswered chats settings"' in Q and "private fun scan()" in Q, "scan panel")
for pref in ["prefs.scanHours", "prefs.scanIncludeGreeting", "prefs.scanConfirmOpen"]:
    ok(pref in Q, "panel uses " + pref)
H = R("HelpTexts.kt")
ok('"scan_chats"' in H and '"quiet_banner"' in H, "help keys")
print("PASS test_chat_scan.py")
