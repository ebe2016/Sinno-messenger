"""A044: a WhatsApp Business auto-greeting is not a reply, and quiet hours queue instead of drop."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

# ---- mirror of AutoGreeting ----
KNOWN = ["pay a visit to our website", "thank you for contacting", "thanks for contacting", "thank you for your message",
         "thanks for your message", "we will get back to you", "we'll get back to you", "we are currently away",
         "we're currently away", "currently away", "asante kwa kuwasiliana", "tutakujibu", "tutawasiliana nawe"]
norm = lambda s: re.sub(r"\s+", " ", s.lower()).strip()[:160]
def known(t, learned=()):
    n = norm(t)
    return bool(n) and (any(k in n for k in KNOWN) or n in learned)
def is_greeting(t, out_t, first_in, new_chat, learned=()):
    if known(t, learned): return True
    return new_chat and first_in is not None and -5000 <= out_t - first_in <= 60000

H = 1_000_000
assert is_greeting("Please pay a visit to our website: www.svt.ac.tz", H + 90_000, H, False)        # known text, any time
assert is_greeting("TRA audit course blurb", H + 1000, H, True)                                      # within 60 s of first message
assert is_greeting("TRA audit course blurb", H + 60_000, H, True)
assert not is_greeting("TRA audit course blurb", H + 61_000, H, True)                                # a real reply later
assert not is_greeting("Karibu, nitakusaidia", H + 5_000, H, False)                                  # established chat: a real reply
assert not is_greeting("Karibu", H + 5_000, None, True)
assert is_greeting("Our hours: 9-5", H + 3_000, H, True, {"our hours: 9-5"})
assert not known("")

G = R("AutoGreeting.kt")
for k in ["pay a visit to our website", "WINDOW_MS = 60_000L", "fun isGreeting(", "fun noteCandidate(", "keys.size >= 2"]:
    ok(k in G, "AutoGreeting has " + k)

# ---- the listener: a greeting must not clear the customer's message or mark the chat answered ----
W = R("WaListenerService.kt")
i = W.index("AutoGreeting.isGreeting(m.text")
j = W.index("userTookOver(chatKey, chatName, \"you replied yourself\")", i)
block = W[i:j]
ok("continue" in block and "Ignored a WhatsApp auto-greeting" in block, "greeting is skipped before takeover/markReplied")
ok(W.index("val newChat") < i and "stored?.pending?.minOfOrNull" in W, "first customer time comes from the stored pending list too")
ok("incoming.clear()" in W[j:j + 900], "a real reply still clears earlier messages")
ok("n.category == Notification.CATEGORY_MESSAGE && readMessages(ex).isNotEmpty()" in W, "chat notifications without a Reply button are still read")
ok("if (action != null) latestAction[chatKey] = action" in W, "no Reply action is never stored")
ok('it.contains("quiet") || it.contains("sleep")' in W and "deferStored(chatKey, chatName, isGroup, pkg, why)" in W, "quiet hours / sleep queue the reply")
ok("AutoGreeting.matchesKnown(neu" in R("ManualReplyWatch.kt"), "manual-reply watch ignores known greetings")
ok(re.search(r"versionCode = (\d+)", (ROOT / "app/build.gradle.kts").read_text()).group(1) >= "44", "version at least 44")
print("PASS test_auto_greeting.py")
