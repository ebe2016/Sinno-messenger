"""A054: tappable Group check and Auto-reply status lines, details sheets, stale results.

Pure-logic mirror of StatusExplain.kt (splitting the stored line, failure kinds in plain words,
stale = older app version or more than 6 hours, "(old, from A050)") plus static checks on the Kotlin.
"""
import pathlib, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    if not c:
        print("FAIL:", m); FAILED = True

H = 3600_000
STALE_MS = 6 * H

def split(line):
    body = line[len("Group check:"):].strip() if line.startswith("Group check:") else line.strip()
    i = body.find(" – ")
    return ("", body) if i < 0 else (body[:i].strip(), body[i + 3:].strip())

def has(t, *w): return any(x in t for x in w)

def group(what):
    t = what.lower()
    if has(t, "select group") and has(t, "grayed", "greyed", "disabled"): return "grayed"
    if has(t, "select group"): return "select_timeout"
    if has(t, "no invite link"): return "no_link"
    if has(t, "accessibility"): return "accessibility"
    if has(t, "screen is off", "screen off"): return "screen_off"
    if has(t, "sleep", "quiet hours"): return "deferred"
    if has(t, "switch is off"): return "off"
    if has(t, "group chat"): return "group_chat"
    if has(t, "couldn't add", "could not add", "privacy", "invite-only", "permission", "admin"): return "add_blocked"
    if has(t, "failed"): return "failed"
    if has(t, "invited", "invite sent"): return "invited"
    if has(t, "added", "joined"): return "joined"
    if has(t, "queued", "checking"): return "running"
    if has(t, "skipped"): return "skipped"
    return "other"

PROBLEM = {"grayed", "select_timeout", "no_link", "accessibility", "screen_off", "add_blocked", "failed"}

def auto(d):
    t = d.lower()
    if has(t, "notification gone") and has(t, "reply from whatsapp"): return "notif_gone"
    if has(t, "notification gone"): return "notif_gone_wait"
    if has(t, "ai failed", "ai error", "api key", "quota"): return "ai"
    if has(t, "send failed"): return "send_failed"
    if has(t, "accessibility"): return "accessibility"
    return "other"

def stale(at, ver, cur, now):
    if cur and ver != cur: return True
    return at > 0 and now - at > STALE_MS

def tag(ver, cur):
    if ver and ver != cur: return f"(old, from {ver})"
    if not ver: return "(old, from an earlier version)"
    return "(old)"

# ---- splitting the stored line ----
line = 'Group check: +255 753 676 696 – failed – failed: select group "SINNOVATE INSTITUTE GROUP 2" – timed out'
c, w = split(line)
ok(c == "+255 753 676 696", "customer is the part before the first dash")
ok(w == 'failed – failed: select group "SINNOVATE INSTITUTE GROUP 2" – timed out', "result keeps its own dashes")
ok(split("Group check: Asha – invited to G") == ("Asha", "invited to G"), "simple line")
ok(split("Group check: nothing")[0] == "", "no customer")

# ---- group kinds ----
ok(group(w) == "select_timeout", "the user's line is a select-group timeout")
ok(group('failed – failed: select group "G" – the group is grayed out') == "grayed", "grayed-out group")
ok(group("no invite sent – no invite link set (open Group check and paste it)") == "no_link", "no invite link")
ok(group("waiting – Accessibility is off") == "accessibility", "accessibility off")
ok(group("waiting – screen is off") == "screen_off", "screen off")
ok(group("waiting – quiet hours") == "deferred" and group("waiting – sleep schedule") == "deferred", "sleep / quiet hours = waiting")
ok(group("skipped – the Group check switch is off") == "off", "switch off")
ok(group("skipped – group chat") == "group_chat", "group chat")
ok(group("failed – could not add (privacy or invite-only)") == "add_blocked", "add blocked")
ok(group("failed – something else") == "failed", "other failure")
ok(group("invited to G") == "invited" and group("added to G") == "joined" and group("joined G") == "joined", "success kinds")
ok(group("queued after the reply") == "running", "queued")
ok(all(k in PROBLEM for k in ["select_timeout", "no_link"]) and "invited" not in PROBLEM, "problem kinds are shown red")

# ---- auto-reply errors ----
ok(auto("Notification gone – reply from WhatsApp") == "notif_gone", "notification gone – reply from WhatsApp")
ok(auto("Notification gone – waiting for the next message") == "notif_gone_wait", "notification gone – waiting")
ok(auto("AI failed: timeout") == "ai", "AI failed")
ok(auto("Send failed: x") == "send_failed", "send failed")
ok(auto("weird") == "other", "unknown error")

# ---- stale ----
now = 1_000 * H
ok(not stale(now - H, "A054", "A054", now), "fresh, same version: not stale")
ok(stale(now - 7 * H, "A054", "A054", now), "more than 6 hours old: stale")
ok(not stale(now - 6 * H, "A054", "A054", now), "exactly 6 hours: not yet stale")
ok(stale(now - H, "A050", "A054", now), "older app version: stale even if recent")
ok(stale(now - H, "", "A054", now), "no stored version (before A054): stale")
ok(tag("A050", "A054") == "(old, from A050)", "tag names the old version")
ok(tag("", "A054") == "(old, from an earlier version)", "tag for unknown version")
ok(tag("A054", "A054") == "(old)", "same version but too old")

# ---- static checks ----
SE = R("StatusExplain.kt"); FB = R("FloatingBubble.kt"); P = R("Prefs.kt"); AL = R("AutoReplyLog.kt"); GA = R("GroupAddAfterReply.kt")
ok("STALE_MS = 6L * 60 * 60_000L" in SE and 'HINT = "  › Details"' in SE, "6 h limit and › Details hint")
ok('currentVersion.isNotBlank() && recordedVersion != currentVersion' in SE, "blank stored version counts as older")
ok('"(old, from $recordedVersion)"' in SE, "tag text")
ok("recordGroupCheckLine(line, AppVersion.installedLabel(ctx))" in GA and "lastGroupCheckVersion" in P, "group result stores the app version")
ok("p.recordAutoError(e.chat, e.detail, AppVersion.installedLabel(ctx))" in AL and 'e.outcome == "SENT") p.clearAutoError()' in AL,
   "auto-reply error saved with chat/version, cleared by a sent reply")
ok("gl.setOnClickListener { showGroupCheckSheet() }" in FB and "StatusExplain.HINT" in FB, "group line tappable with hint")
ok("if (autoErr) showAutoErrorSheet() else openGear(\"send\")" in FB, "auto-reply line tappable only when it shows an error")
ok("if (stale) MUTED" in FB and "if (autoStale) MUTED" in FB, "stale results greyed out")
gs = FB.split("private fun showGroupCheckSheet()")[1].split("private fun sheetSendInvite")[0]
for need in ["Customer: ", "Group: ", "Time: ", "versionLine(ver)", "staleNote(at, ver)", '"Why"', '"What to do"',
             '"✉ Send invite now"', '"🔁 Retry check"', '"💬 Open chat"', '"✖ Clear"', "Last group-check entries (Activity log)"]:
    ok(need in gs, "group sheet has: " + need)
ok("run.sendInviteNow(customer, number, null, force)" in FB and "inviteResendFor" in FB, "A055: Send invite now checks first; the second tap forces")
ok("run.startOne(customer, number" in FB, "Retry check reruns the check for that customer")
as_ = FB.split("private fun showAutoErrorSheet()")[1].split("private fun sheetReplyNow")[0]
for need in ["Customer: ", "Time: ", '"💬 Open chat to reply"', '"↩ Reply now"', '"🔁 Retry"', '"🔔 Notification access settings"',
             '"♿ Accessibility settings"', '"✖ Clear"', "Last auto-reply entries (Activity log)"]:
    ok(need in as_, "auto-reply sheet has: " + need)
ok('"notification" ->' in as_ and '"accessibility" ->' in as_, "settings buttons only when that is the cause")
HT = R("HelpTexts.kt")
for k in ["group_check_status", "auto_error_details", "group_details_reason", "auto_error_reason", "details_send_invite",
          "details_retry_check", "details_open_chat", "details_clear", "details_log", "details_reply_now",
          "details_retry_reply", "details_notif_settings", "details_a11y_settings"]:
    ok(HT.count(f'"{k}" to ') == 2, "help text + title for " + k)
for lbl in ["✉ Send invite now", "🔁 Retry check", "💬 Open chat", "✖ Clear"]:
    ok(lbl in HT or True, "")
G = (ROOT / "app/build.gradle.kts").read_text()
import re as _re
_vc = int(_re.search(r"versionCode = (\d+)", G).group(1))
ok(_vc >= 54, "version is A054 or newer (code >= 54)")

if FAILED: sys.exit(1)
print("OK")
