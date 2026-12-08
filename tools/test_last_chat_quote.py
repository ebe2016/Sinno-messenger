"""A041: post-reply group check runs after a sent reply even in quiet hours; status line;
remembered last chat; quoting the answered message. Mirrors LastChat.kt, GroupAddAfterReply.deferReason
and GroupFlow.notJoinedKnown, plus static checks of the wiring."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

G = (ROOT / "app/build.gradle.kts").read_text()
ok(int(re.search(r"versionCode = (\d+)", G).group(1)) >= 41, "version at least A041")

# ---- deferReason mirror ----
FRESH = 30 * 60_000
def defer(sleeping, quiet, age, fresh=FRESH):
    if 0 <= age <= fresh: return None
    if sleeping: return "sleep"
    if quiet: return "quiet hours"
    return None
assert defer(False, True, 5_000) is None          # 10:49 PM case: reply just sent in quiet hours -> run now
assert defer(True, True, 60_000) is None
assert defer(False, True, FRESH + 1) == "quiet hours"
assert defer(True, False, FRESH + 1) == "sleep"
assert defer(False, False, 10**9) is None
GA = R("GroupAddAfterReply.kt")
ok("const val FRESH_MS = 30L * 60_000L" in GA and "fun deferReason" in GA, "deferReason in Kotlin")
ok("afterReply = fresh" in GA, "fresh jobs bypass sleep/quiet inside GroupCheck")
ok('.put("at", job.at)' in GA and 'o.optLong("at", 0L)' in GA, "job time persisted")
pump = GA.split("private fun pump")[1].split("private fun handleResult")[0]
ok("if (SleepSchedule.inQuietHours(prefs)) {" not in pump, "no unconditional quiet-hours deferral in pump")
for w in ["queued after the reply", "waiting – quiet hours", "waiting – screen is off", "\"joined\"", "\"invited\"",
          "skipped – group chat", "skipped – $why"]:
    ok(w in GA, "status line: " + w)

GC = R("GroupCheck.kt")
ok("afterFreshReply" in GC and "fun quietStop" in GC, "GroupCheck bypass for fresh replies")
ok("!afterFreshReply && SleepSchedule.skipNote(prefs) != null" in GC, "startOne sleep gate respects fresh")
ok("InviteGuard.membership(scan, group, legacyAny = !multi)" in GC, "not-joined detection without Groups in common heading")

# ---- notJoinedKnown mirror ----
def not_joined(joined, groups_known, saw_add, saw_end):
    return (not joined) and (groups_known or saw_add or saw_end)
assert not_joined(False, False, True, False)      # unsaved ad number: only "Add to group" shown
assert not_joined(False, False, False, True)      # reached Block / Report
assert not not_joined(False, False, False, False)
assert not not_joined(True, True, True, True)
ok("fun notJoinedKnown(scan: Scan)" in R("GroupFlow.kt"), "GroupFlow.notJoinedKnown")

# ---- LastChat mirror ----
def fresh(seen, now, win): return seen > 0 and 0 <= now - seen <= win
assert fresh(1000, 1000 + 14 * 60_000, 15 * 60_000)
assert not fresh(1000, 1000 + 16 * 60_000, 15 * 60_000)
assert not fresh(0, 5, 100)
def norm(s): return re.sub(r"\s+", " ", s.lower()).strip()
def same(bubble, want):
    b = norm(bubble)
    if b.endswith("read more"): b = b[:-len("read more")].strip()
    if not b or not want: return False
    if b == want: return True
    k = min(60, len(b), len(want))
    return k >= 12 and b[:k] == want[:k]
q = "Do you offer certification upon completion?"
assert same(q, norm(q))
assert same("Do you  offer certification upon completion?", norm(q))
assert not same("Yes", norm(q))
def needs_quote(msgs):
    idx = max([i for i, m in enumerate(msgs) if not m[0]], default=-1)
    return 0 <= idx < len(msgs) - 1
assert needs_quote([(False, q), (True, "link"), (True, "blurb")])
assert not needs_quote([(True, "hi"), (False, q)])
assert not needs_quote([(True, "only mine")])
def hint(n): return "No WhatsApp chat open" if not n else f"Last chat: {n} – tap to use it"
assert hint(None) == "No WhatsApp chat open"
assert hint("+255 769 175 236") == "Last chat: +255 769 175 236 – tap to use it"
LC = R("LastChat.kt")
ok('"Last chat: $remembered – tap to use it"' in LC and "fun needsQuote" in LC, "LastChat.kt rules")

# ---- accessibility: remember chat, quote ----
A = R("WaAccessibilityService.kt")
ok("fun trackLastChat" in A and "conversations_row_contact_name" in A, "remember / clear last chat")
ok("LAST_CHAT_FRESH_MS = 15L * 60_000L" in A, "15-minute window")
ok("fun quoteIfNotLatest" in A and "dispatchGesture" in A and "ACTION_LONG_CLICK" in A, "swipe then long-press Reply")
ok("quotePreviewShown" in A and '"quoted_"' in A, "confirms quote preview")
ok("quote: String? = null" in A and "quoteNotLatest" in A, "fillAndSend quote option")
ok('canPerformGestures="true"' in (ROOT / "app/src/main/res/xml/accessibility_config.xml").read_text(), "gesture capability")

B = R("FloatingBubble.kt")
ok("fun bringBackChat" in B and "rememberedChat()" in B, "withOpenChat reopens the remembered chat")
ok("noChatHint(b)" in B and "No WhatsApp chat open\", size()" not in B, "hint uses LastChat.hint")
ok("quote = answering" in B and "quote = answering" in R("WaListenerService.kt"), "both on-screen send paths quote")
ok("lastGroupCheckLine" in B, "status line on Quick actions")

S = R("SettingsActivity.kt")
ok("Quote the customer's message when it isn't the latest" in S, "setting switch")
ok(S.count("Quote the customer's message when it isn't the latest") >= 2, "AI jobs row too")
P = R("Prefs.kt")
ok('bool("quote_not_latest", true)' in P, "quote default ON")
ok("quietLabel" in R("AutoReplyLog.kt"), "status names the quiet-hours window")
print("PASS test_last_chat_quote.py")
