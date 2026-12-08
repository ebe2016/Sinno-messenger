"""A048: late messages, greeting bursts, re-read on connect, Rescan button, group-invite visibility."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

# ---- mirror of AutoGreeting.isGreeting / continuesBurst ----
W = 60_000
def is_greeting(known, out_t, first_in, new_chat, received_at=None):
    if known: return True
    if not new_chat: return False
    if first_in is not None and -5000 <= out_t - first_in <= W: return True
    return received_at is not None and -W <= out_t - received_at <= W
def burst(prev_g, prev_t, t, chain): return prev_g and 0 <= t - prev_t <= 10_000 and chain < 3

H = 10_000_000
# customer wrote at H, phone only got it 26 min later; Business greeting 26 min later
ok(not is_greeting(False, H + 1_560_000, H, True), "old rule would call it a reply")
ok(is_greeting(False, H + 1_560_000, H, True, H + 1_555_000), "within 60 s of when SINNO saw it = greeting")
ok(not is_greeting(False, H + 1_560_000 + 70_000, H, True, H + 1_555_000), "a real reply later is still a reply")
ok(burst(True, 100, 1100, 1) and not burst(True, 100, 20_000, 1), "burst gap")
ok(not burst(True, 100, 1100, 3) and not burst(False, 100, 1100, 1), "burst cap and needs a greeting first")

# ---- window / dedupe ----
now = 100 * 3_600_000
RECOVER = 6 * 3_600_000
since = now - RECOVER
ok(since == now - 21_600_000, "first look = last 6 h")

A = R("AutoGreeting.kt"); L = R("WaListenerService.kt"); S = R("ChatStore.kt"); C = R("ChatScan.kt")
ok("receivedAt" in A and "continuesBurst" in A, "AutoGreeting has receivedAt + burst")
ok("RECOVER_WINDOW_MS" in L and "recoverActiveNotifications" in L, "listener recovers on connect")
ok(re.search(r"onListenerConnected[\s\S]{0,600}recoverActiveNotifications\(\)", L), "recover called on connect")
ok("repliedAt" in S, "repliedAt stored")

# ---- rescan ----
F = R("FloatingBubble.kt"); H_ = R("HelpTexts.kt")
ok("Rescan all chats (old and new)" in F and "startScan(rescan = true)" in F, "rescan button")
ok("RESCAN_HOURS = 14 * 24" in C and "windowHoursOverride" in C and "RESCAN_MAX_OPENS = 60" in C, "rescan window/opens")
ok('"rescan_all" to' in H_ and H_.count('"rescan_all"') == 2, "help text + title for rescan_all")
ok("pendingSend" in C and "not re-sent" in C, "pending-reply rows are counted, not re-sent")
ok("chats in the last" not in C or "windowLabel" in C, "progress line uses the scan window")

# ---- group invite ----
P = R("Prefs.kt"); G = R("GroupAddAfterReply.kt"); GC = R("GroupCheck.kt")
ok("Habari {name}" in P and "OLD_DEFAULT_INVITE" in P, "invite default is English + Swahili")
ok("no invite link set" in G and "needsInviteLink" in G, "no link = skipped with a visible reason")
ok("InviteGuard.SKIP_WHY" in GC and "couldn't confirm membership" in R("InviteGuard.kt") and "unsure" in G, "A055: unconfirmed membership is skipped, said plainly (no invite)")
ok("&& prefs.checkInviteAfterReply }?.let { line" not in F, "group check status line always visible")
print("OK")
