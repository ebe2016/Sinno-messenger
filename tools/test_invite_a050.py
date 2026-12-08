"""A050: WhatsApp's "Couldn't add ... invite them privately" dialog -> our invite message; manual Send group invite now."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

# ---- mirror of InviteDialog.matches / numberIn ----
PH = ["invite them privately", "invite privately", "invite him privately", "invite her privately",
      "mwalike faraghani", "mwalike kwa faragha", "alika faraghani", "alika kwa faragha"]
CA = ["couldn't add", "could not add", "can't add", "haikuweza kumwongeza", "haikuweza kuongeza",
      "imeshindwa kuongeza", "imeshindikana kuongeza"]
IW = ["invite", "alika", "mwalike", "mwaliko"]
def matches(t):
    t = t.lower().replace("\u2019", "'")
    return any(p in t for p in PH) or (any(c in t for c in CA) and any(w in t for w in IW))
def number_in(t):
    m = re.search(r"\+\s*\d[\d\s\-]{7,16}\d", t)
    if not m: return None
    d = "".join(c for c in m.group(0) if c.isdigit())
    return d if 9 <= len(d) <= 15 else None

D = "Couldn\u2019t add +255 717 448 412 to 1 group. You can invite them privately to join. Cancel Invite"
ok(matches(D), "the reported dialog (curly apostrophe) matches")
ok(matches("couldn't add +255717448412 to 1 group. you can invite them privately to join."), "plain apostrophe")
ok(matches("Invite them privately to join"), "loose: invite them privately alone")
ok(matches("Haikuweza kumwongeza +255717448412 kwenye kikundi 1. Unaweza kumwalike faraghani."), "Swahili")
ok(not matches("Add to groups  Add this contact to groups you're in.  1 of 10 selected"), "the picker is not the dialog")
ok(not matches("Your business uses a secure service from Meta to manage this chat"), "contact page is not the dialog")
ok(not matches("Invite to WhatsApp"), "plain invite text alone is not enough")
ok(number_in(D) == "255717448412", "number parsed from the dialog")
ok(number_in("no number here") is None, "no number -> null")

I = R("InviteDialog.kt"); G = R("GroupCheck.kt"); A = R("WaAccessibilityService.kt"); P = R("Prefs.kt")
F = R("FloatingBubble.kt"); H = R("HelpTexts.kt"); Q = R("QuickGearPanels.kt")
for k in ['"invite them privately"', '"mwalike faraghani"', "couldn't add", "numberRe", "GroupCheck.busy", "checkInviteAfterReply",
          "startInviteAfterDialog", "DEBOUNCE_MS"]:
    ok(k in I, "InviteDialog has " + k)
ok("wpkg == WaListenerService.WA || wpkg == WaListenerService.WAB" in A and "InviteDialog.onWindow(" in A
   and "TYPE_WINDOW_STATE_CHANGED" in A.split("InviteDialog.onWindow(")[0][-400:], "hooked for WhatsApp and Business window changes")
# default = our message; WhatsApp's own button only by setting or when no link
ok("inviteViaWhatsAppButton" in P and 'bool("invite_via_wa_button", false)' in P, "setting defaults to OFF (our message)")
body = G.split("private fun inviteAfterAddFailed")[1].split("fun startInviteAfterDialog")[0]
ok("prefs.inviteViaWhatsAppButton || !hasLink" in body, "WhatsApp's button only when asked or no link")
ok(body.rfind("sendInviteMessage(p, number, groups, a11y, why, confirmed = memberOk)") > body.find("inviteViaWhatsAppDialog"), "our message is the final fallback (no more stopping at failed)")
ok('listOf("cancel", "ghairi")' in body, "dialog dismissed before sending")
send = G.split("private fun sendInviteMessage")[1].split("// WhatsApp's own")[0]
ok("InvitePreview.build" in send and "withLinks" in send and "markInvited" in send and "fillAndSend" in send and "groupInviteTemplate" in send,
   "same send path: template + link, recorded")
ok("store.isInvited(it, number, name)" in G.split("fun startInviteAfterDialog")[1].split("fun sendInviteNow")[0], "never twice (per group)")
ok("InviteDialog.matches(w)" in G, "Group check run also recognises the dialog")
# switch respected + visible
ok("!prefs.checkInviteAfterReply" in I and "GroupAddAfterReply.status" in I and "AutoReplyLog.record" in I, "switch respected, result on the status line + log")
# manual action
ok("Send group invite now" in F and "sendGroupInviteNow" in F and "sendInviteNow(" in G and "force" in G, "manual button")
ok('"group_invite_now" to' in H and H.count('"group_invite_now"') == 2 and H.count('"invite_via_whatsapp"') == 2, "help texts + titles")
ok("invite_via_whatsapp" in Q, "setting shown in Group check panel")
print("OK")
