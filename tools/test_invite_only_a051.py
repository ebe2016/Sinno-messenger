"""A051: when adding a customer to the group fails, the invite text + link must be sent in the customer's chat.

Four simulated cases, each must end with the invite sent in the customer's chat:
  (a) WhatsApp's "Couldn't add ... invite them privately" dialog
  (b) the group is grayed out / not selectable in the "Add to groups" picker
  (c) a permission / admin denial
  (d) "select group ... timed out"
Plus: invitation-only mode, the two toggles, the upgrade migration, and the "no invite link" status.
The simulator mirrors InviteRecovery.kt / GroupCheck.kt step for step; the static checks tie it to the Kotlin.
"""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    global FAILED
    if not c:
        print("FAIL:", m); FAILED = True
FAILED = False

G = R("GroupCheck.kt"); IR = R("InviteRecovery.kt"); P = R("Prefs.kt"); POL = R("GroupInvitePolicy.kt")
UI = R("InviteModeUi.kt"); A = R("WaAccessibilityService.kt"); GA = R("GroupAddAfterReply.kt")

# ---------------------------------------------------------------- simulated WhatsApp
NUMBER = "255657084415"
GROUP = "SINNOVATE INSTITUTE GROUP 2"
LINK = "https://chat.whatsapp.com/EXAMPLE"

class WhatsApp:
    """Screens: chat, contact_info, picker, dialog. back() pops one screen."""
    def __init__(self, case, other_chat_after_back=False):
        self.case = case
        self.stack = ["chat"]
        self.chat_number = NUMBER
        self.other_chat_after_back = other_chat_after_back
        self.sent = []           # (number, text)
        self.log = []
    @property
    def screen(self): return self.stack[-1]
    def back(self):
        if len(self.stack) > 1: self.stack.pop()
        if self.other_chat_after_back and self.screen == "chat":
            self.chat_number = "255700000000"       # a different chat is on screen
    def open_by_number(self, n):
        self.stack = ["chat"]; self.chat_number = n
    def send_in_open_chat(self, text):
        assert self.screen == "chat"
        self.sent.append((self.chat_number, text))

    # the add flow up to the failing step
    def run_add_flow(self):
        self.stack = ["chat", "contact_info", "picker"]
        c = self.case
        if c == "a_dialog":
            self.stack.append("dialog"); return ("blocked", "Couldn't add +255 657 084 415 to 1 group. You can invite them privately to join.")
        if c == "b_grayed":
            return ("grayed", "")
        if c == "c_permission":
            self.stack.append("dialog"); return ("blocked", "Only admins can add participants")
        if c == "d_timeout":
            return ("timeout", "")
        raise ValueError(c)

def dialog_matches(t):
    t = t.lower().replace("\u2019", "'")
    return any(p in t for p in ["invite them privately", "invite privately"]) or \
        (any(c in t for c in ["couldn't add", "could not add", "can't add"]) and "invite" in t)

def permission_denial(t):
    t = t.lower()
    return any(k in t for k in ["only admins", "not an admin", "permission", "not allowed"])

# mirror of GroupCheck.sendInviteMessage (navigation part) + addFailed / maybeInvite
def recover(wa, invited, link_saved, dialog_open, is_dialog_case):
    if invited: return "invite already sent"
    if is_dialog_case and dialog_open:
        wa.back()                                        # dismiss the dialog (Cancel / back)
    # leave picker / contact info
    while wa.screen != "chat" and len(wa.stack) > 1:
        wa.back()
    if not link_saved:
        return "no invite link"
    reached = wa.screen == "chat" and wa.chat_number == NUMBER
    for _ in range(2):
        if reached: break
        wa.open_by_number(NUMBER)
        reached = wa.screen == "chat" and wa.chat_number == NUMBER
    if not reached: return "failed"
    wa.send_in_open_chat(f"Hello, please join our group: {LINK}")
    invited.add(NUMBER)
    return "invite sent"

def run_case(case, link_saved=True, other_chat=False):
    wa = WhatsApp(case, other_chat)
    invited = set()
    kind, text = wa.run_add_flow()
    if kind == "blocked":
        # step 6 detects the dialog / denial and calls maybeInvite
        detected = dialog_matches(text) or permission_denial(text)
        assert detected, case
        return recover(wa, invited, link_saved, dialog_open=(wa.screen == "dialog"), is_dialog_case=True), wa
    # grayed / timeout: addFailed -> inviteAfterAddFailed
    return recover(wa, invited, link_saved, dialog_open=False, is_dialog_case=False), wa

CASES = {
    "a_dialog": "test_case_a_couldnt_add_dialog",
    "b_grayed": "test_case_b_grayed_out_group",
    "c_permission": "test_case_c_permission_or_admin_denial",
    "d_timeout": "test_case_d_select_group_timed_out",
}
results = {}
for case, name in CASES.items():
    outcome, wa = run_case(case)
    sent_here = [t for n, t in wa.sent if n == NUMBER]
    passed = outcome == "invite sent" and len(sent_here) == 1 and LINK in sent_here[0] and wa.screen == "chat"
    results[name] = passed
    ok(passed, name)
    # the same person is never invited twice
    again = recover(wa, {NUMBER}, True, False, False)
    ok(again == "invite already sent", name + " (no second invite)")

# the chat that is on screen after backing out is someone else's: reopen the customer's chat by number
outcome, wa = run_case("d_timeout", other_chat=True)
ok(outcome == "invite sent" and all(n == NUMBER for n, _ in wa.sent), "wrong chat on screen -> reopen customer by number")

# no link saved: clear status, nothing sent
outcome, wa = run_case("a_dialog", link_saved=False)
ok(outcome == "no invite link" and not wa.sent, "no link -> 'no invite link', nothing sent")

# ---------------------------------------------------------------- static checks: the Kotlin does the same
ok("InviteRecovery" in IR and "SEND_INVITE_TEXT_WITH_LINK" in IR and "OPEN_CUSTOMER_CHAT_BY_NUMBER" in IR, "InviteRecovery steps")
for k in ["addFailed(p, number, group, a11y", "the group is grayed out", "rowDisabledExact", "inviteAfterAddFailed"]:
    ok(k in G, "GroupCheck: " + k)
sel = G.split("// Step 4: pick the default group")[1].split("// Step 6")[0]
ok("return fail(" not in sel, "no add-flow step in the picker returns a plain 'failed' any more")
ok("if (blocked) return maybeInvite" in G, "dialog / denial after the tick -> maybeInvite")
ok("only admins" in G and "permission" in G, "permission / admin denial recognised")
send = G.split("private fun sendInviteMessage")[1].split("// WhatsApp's own")[0]
ok("backToChat(a11y)" in send and "WaOpen.open(ctx, number" in send and "thisChat()" in send
   and "fillAndSend(msg" in send and "markInvited" in send, "send path: back out, open customer chat by number, verify, send, record")
ok(send.index("backToChat(a11y)") < send.index("WaOpen.open(ctx, number"), "closes picker before opening the chat")
ok("fun rowDisabledExact" in A, "grayed-out row detection")
ok("waRoots()" in A, "dialog windows read")
ok('"no invite link"' in G and "no invite link set" in GA, "no-link outcome and status text")
ok("Failed or not added" in GA and 'if (noLink)' in GA, "status line avoids 'failed' for missing link")

# ---------------------------------------------------------------- invitation-only mode
ok('LINK to "Send group invitation only"' in POL, "old dropdown label renamed")
ok("invitation only" in G and "prefs.inviteIfNotJoined == GroupInvitePolicy.LINK && !forceAdd" in G, "invitation-only skips add flow")
# A055: invitation-only still never taps Add to groups, but now READS Groups in common first (inviteGuarded)
early = G.split("// Invitation only (B).")[1].split("if (ticked.size == 1) return processOne")[0]
ok("inviteGuarded(" in early and "clickChatHeader" not in early and "clickExactText(GroupFlow.addToGroupsLabels" not in early, "A055: invitation-only reads membership, never taps Add to groups")

# ---------------------------------------------------------------- toggles
ok('const val TRY_ADD = "Try to add first, send link if it fails"' in UI, "toggle label 1")
ok('const val INVITE_ONLY = "Send group invitation only (don\'t try to add)"' in UI, "toggle label 2")
ok("addSw.isChecked = newMode == GroupInvitePolicy.ADD" in UI and "onlySw.isChecked = newMode == GroupInvitePolicy.LINK" in UI,
   "turning one on turns the other off")
ok("else addSw.isChecked = prefs.inviteIfNotJoined" in UI and "else onlySw.isChecked = prefs.inviteIfNotJoined" in UI,
   "turning the active one off is refused")
# A053: the Quick actions card only shows the state; the tick boxes are inside its gear panel
for f in ["QuickGearPanels.kt", "SettingsActivity.kt"]:
    ok("InviteModeUi.add(" in R(f), f + " uses the two toggles")
    ok("UiKit.dropdown(ctx, GroupInvitePolicy.MODE_OPTIONS" not in R(f) and "UiKit.dropdown(this, GroupInvitePolicy.MODE_OPTIONS" not in R(f),
       f + " no longer shows the dropdown")

# mirror of the migration: untouched "add" -> invite only; user-chosen add kept
def migrate(user_set, stored):
    return "link" if (not user_set and (stored or "").lower() == "add") else stored
ok(migrate(False, "add") == "link", "upgrade from old default -> invitation only")
ok(migrate(True, "add") == "add", "user chose add -> kept")
ok(migrate(False, "mark") == "mark" and migrate(False, "link") == "link", "other modes untouched")
ok("migrateInviteOnlyA051()" in P and 'put("invite_mode_user_set", true)' in P and "switchUntouchedToInviteOnly" in POL, "migration wired")
ok('str("invite_if_not_joined", GroupInvitePolicy.LINK)' in P, "new installs default to invitation only")

for n, r in results.items():
    print(("PASS " if r else "FAIL ") + n)
if FAILED: sys.exit(1)
print("OK")
