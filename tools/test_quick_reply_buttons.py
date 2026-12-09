"""A039: SINNO reply / Reply now / Send course link stay readable and tappable when no chat is open."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
B = (ROOT / "app/src/main/java/tz/sinnovate/messenger/FloatingBubble.kt").read_text()
M = (ROOT / "app/src/main/java/tz/sinnovate/messenger/MainActivity.kt").read_text()
HT = (ROOT / "app/src/main/java/tz/sinnovate/messenger/HelpTexts.kt").read_text()
GR = (ROOT / "app/build.gradle.kts").read_text()

fail = []
def ok(c, m):
    if not c: fail.append(m)

# The old fade-and-disable (alpha 0.4 when no chat) must be gone from these actions
# Isolate the quick-action render, not the 0.4f size-preset comparison
idx = B.find("private fun renderQuick")
chunk = B[idx:B.find("private fun openChatName", idx)]
ok("0.4f" not in chunk, "renderQuick must not fade main actions to 0.4")
ok("styleQuickAction" in chunk and "withOpenChat" in chunk, "new helpers missing in renderQuick")
ok("fun styleQuickAction" in B and "0.85f" in B and "fun withOpenChat" in B and "fun promptAccessibility" in B,
   "styleQuickAction / withOpenChat / promptAccessibility missing")
ok('alpha = if (busy) 0.85f else 1f' in B, "busy state must stay readable (0.85), not 0.4")
ok("v.isEnabled = !busy" in B and "v.isClickable = !busy" in B, "only Writing… disables the pills")

# tap path
ok("promptAccessibility" in B and "Turn on Accessibility for SINNOGRAM so SINNO can see the open chat" in B,
   "Accessibility-off message missing")
ok("ACTION_ACCESSIBILITY_SETTINGS" in B and "Open Accessibility settings" in B,
   "dialog must offer Accessibility settings")
fn = B[B.find("fun withOpenChat"):B.find("private fun promptAccessibility")]
ok(fn.count("readOpenChat()") >= 2, "withOpenChat must re-read the open chat once")
ok("Open a WhatsApp chat first, then tap again" in B, "no-chat toast missing")
ok("No WhatsApp chat open" in B or "LastChat.hint" in B, "muted hint line missing")

# the three buttons go through withOpenChat
ok("withOpenChat { screenReply(courseOnly = false) }" in B, "SINNO reply must use withOpenChat")
ok("withOpenChat { replyNowOpen() }" in B, "Reply now must use withOpenChat")
ok("withOpenChat { screenReply(courseOnly = true) }" in B, "Send course link must use withOpenChat")

# pill contrast: primary is white on GREEN (same as other primary actions)
pill = B[B.find("private fun pill"):B.find("private fun pill")+700]
ok("setTextColor(if (primary) Color.WHITE else GREEN_DARK)" in pill, "pill text colours")
ok("setColor(if (primary) (if (dark) GREEN_DARK else GREEN) else Color.WHITE)" in pill, "pill backgrounds (A066: dark teal only when dark = true)")
# no extra fade inside pill()
ok("alpha" not in pill, "pill() itself must not fade its text")

# no leftover 0.4 fades in MainActivity
ok("0.4f" not in M or "alpha" not in M or "alpha = 0.4f" not in M, "MainActivity must not fade main actions to 0.4")

ok(int(re.search(r"versionCode = (\d+)", GR).group(1)) >= 39, "version at least A039")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_quick_reply_buttons.py")
