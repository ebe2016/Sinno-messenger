#!/usr/bin/env python3
"""A070 – Customer quick-action buttons (spec QA-01 … QA-07, 10 Dec 2026).
Mirrors the pure rules in CustomerButtons.kt and checks the wiring in Prefs, ChatStore, the listener, CustomerFlow,
CustomerSender, the Customer buttons screen and the backup rules. Run: python3 tools/test_customer_buttons_a070.py"""
import re, pathlib, sys

root = pathlib.Path(__file__).resolve().parent.parent
src = root / "app/src/main/java/tz/sinnovate/messenger"
CB = (src / "CustomerButtons.kt").read_text()
CF = (src / "CustomerFlow.kt").read_text()
CS = (src / "CustomerSender.kt").read_text()
CA = (src / "CustomerButtonsActivity.kt").read_text()
PR = (src / "Prefs.kt").read_text()
CH = (src / "ChatStore.kt").read_text()
WL = (src / "WaListenerService.kt").read_text()
FB = (src / "FloatingBubble.kt").read_text()
FU = (src / "FullBackup.kt").read_text()
HT = (src / "HelpTexts.kt").read_text()
MF = (root / "app/src/main/AndroidManifest.xml").read_text()
BR = (root / "app/src/main/res/xml/backup_rules.xml").read_text()
DX = (root / "app/src/main/res/xml/data_extraction_rules.xml").read_text()

fails = []
def ok(c, m):
    if not c: fails.append(m)

# ---------- mirror of CustomerButtons.kt ----------
MENU, COURSES, SESSIONS, CONTENT, PAY, REGISTER, LOGIN, OFFICER = "menu", "courses", "sessions", "content", "pay", "register", "login", "officer"
ALL = [MENU, COURSES, SESSIONS, CONTENT, PAY, REGISTER, LOGIN, OFFICER]
DEFAULT_NEW = [MENU, COURSES, SESSIONS, CONTENT, REGISTER, OFFICER]
DEFAULT_EXISTING = [MENU, COURSES, SESSIONS, CONTENT, PAY, LOGIN, OFFICER]
BATCH_OK = {MENU, COURSES, SESSIONS, CONTENT}
LABEL = {MENU: "Main menu", COURSES: "List of courses", SESSIONS: "Next sessions", CONTENT: "View course content",
         PAY: "How to pay", REGISTER: "Register", LOGIN: "Login", OFFICER: "Talk to an officer"}
KW = {MENU: ["menu", "main menu", "menyu"], COURSES: ["courses", "list of courses", "course list", "kozi", "orodha ya kozi"],
      SESSIONS: ["next sessions", "next session", "sessions", "timetable", "ratiba"],
      CONTENT: ["course content", "view course content", "content", "maudhui"],
      PAY: ["how to pay", "pay", "payment", "lipa", "malipo"], REGISTER: ["register", "registration", "jisajili", "usajili"],
      LOGIN: ["login", "log in", "ingia"], OFFICER: ["officer", "talk to an officer", "agent", "afisa", "ongea na afisa"]}

def kt_list(name):
    m = re.search(r"val %s = (?:listOf|setOf)\(([^)]*)\)" % name, CB)
    return [x.strip().lower() for x in m.group(1).split(",")] if m else None

ok(kt_list("ALL") == ALL, "ALL order in CustomerButtons.kt")
ok(kt_list("DEFAULT_NEW") == DEFAULT_NEW, "default set for new customers (Main menu, List of courses, Next sessions, View course content, Register, Talk to an officer)")
ok(kt_list("DEFAULT_EXISTING") == DEFAULT_EXISTING, "default set for existing customers (… How to pay, Login, Talk to an officer)")
ok(set(kt_list("BATCH_OK")) == BATCH_OK, "batch buttons: no payment, login, register or officer")
for k, v in LABEL.items():
    ok('%s -> "%s"' % (k.upper(), v) in CB, "label " + v)
for k, words in KW.items():
    ok('%s -> listOf(%s)' % (k.upper(), ", ".join('"%s"' % w for w in words)) in CB, "keywords " + k)

def parse_list(csv):
    ids = {x.strip().lower() for x in (csv or "").split(",")}
    return [i for i in ALL if i in ids]

def set_for(segment, override, new_set, existing_set, available):
    base = override if override is not None else (new_set if segment == "new" else existing_set)
    return [i for i in ALL if i in base and i in available]

def segment_of(stored): return "new" if stored == "new" else "existing"
def menu_items(buttons, login_ok): return [b for b in buttons if b != MENU and (b != LOGIN or login_ok)]
def menu_text(header, items, footer):
    s = header.strip() or "Hello! How can we help you? Reply with a number:"
    for i, b in enumerate(items): s += "\n%d. %s" % (i + 1, LABEL[b])
    if footer.strip(): s += "\n\n" + footer.strip()
    return s
def normalize(t): return re.sub(r"\s+", " ", re.sub(r"[^\w ]|_", " ", t.lower())).strip()
def number_choice(t):
    m = re.match(r"^\s*(\d{1,2})\s*[.)]?\s*$", t)
    return int(m.group(1)) if m else None
def is_recent(at, now, w): return at > 0 and 0 <= now - at <= w
def pick(t, items, at, now, w):
    if not is_recent(at, now, w): return None
    n = number_choice(t)
    return items[n - 1] if n is not None and 1 <= n <= len(items) else None
def keyword_button(t, allowed):
    t = normalize(t)
    if not t: return None
    for i in ALL:
        if (i == MENU or i in allowed) and t in KW[i]: return i
    return None
def fill(tpl, vals, enc):
    for k, v in vals.items(): tpl = tpl.replace("{%s}" % k, enc(v))
    return tpl
def login_allowed(registered, status, tpl, svt_id):
    return registered and status == "matched" and tpl.strip() != "" and ("{svt_id}" not in tpl or bool(svt_id))
def clamp_delay(v): return max(5, min(900, v))
def clamp_cap(v): return max(1, min(100, v))
def delay_ms(a, b, r):
    lo, hi = clamp_delay(min(a, b)), clamp_delay(max(a, b))
    return int((lo + (hi - lo) * max(0.0, min(1.0, r))) * 1000)
def batch_targets(sel, cap):
    out = []
    for s in sel:
        if s not in out: out.append(s)
    return out[:clamp_cap(cap)]
def normalize_phone(s):
    raw = s.strip(); d = "".join(c for c in raw if c.isdigit())
    if len(d) == 10 and d.startswith("0"): return "+255" + d[1:]
    if len(d) == 12 and d.startswith("255"): return "+" + d
    if len(d) == 9 and d[0] in "67": return "+255" + d
    if raw.startswith("+") and 8 <= len(d) <= 15: return "+" + d
    return None
def clean_nida(s):
    d = "".join(c for c in s if c.isdigit())
    return d if len(d) == 20 and not any(c.isalpha() for c in s) else None
def clean_passport(s):
    p = s.strip().upper().replace(" ", "")
    return p if re.fullmatch(r"[A-Z0-9]{6,12}", p) and any(c.isdigit() for c in p) else None
def mask_id(s):
    s = s or ""
    return "••••" if len(s) <= 4 else "•" * min(12, len(s) - 4) + s[-4:]
def looks_like_pin(t): return re.fullmatch(r"\s*\d{4,6}\s*", t) is not None
def mask_digits(t): return re.sub(r"\d{6,}", lambda m: mask_id(m.group(0)), t)
def valid_email(s): return re.fullmatch(r"[^@\s]+@[^@\s]+\.[A-Za-z]{2,}", s.strip()) is not None

# sets and segments
avail = ALL
ok(set_for("new", None, DEFAULT_NEW, DEFAULT_EXISTING, avail) == DEFAULT_NEW, "new customer gets the new set")
ok(set_for("existing", None, DEFAULT_NEW, DEFAULT_EXISTING, avail) == DEFAULT_EXISTING, "existing customer gets the existing set")
ok(set_for("new", [PAY, MENU], DEFAULT_NEW, DEFAULT_EXISTING, avail) == [MENU, PAY], "per-customer set wins (fixed order)")
ok(set_for("existing", None, DEFAULT_NEW, DEFAULT_EXISTING, [MENU, PAY]) == [MENU, PAY], "only available buttons")
ok(segment_of("") == "existing" and segment_of(None) == "existing" and segment_of("new") == "new", "chats from before A070 = existing")
ok(parse_list(" pay,MENU,bogus,menu") == [MENU, PAY], "parseList keeps known ids in fixed order")

# menu
items = menu_items(DEFAULT_EXISTING, False)
ok(MENU not in items and LOGIN not in items and items[0] == COURSES, "menu omits Main menu itself and Login when not allowed")
ok(LOGIN in menu_items(DEFAULT_EXISTING, True), "Login listed when allowed")
mt = menu_text("Hi", menu_items(DEFAULT_NEW, False), "Reply 0")
ok(mt.startswith("Hi\n1. List of courses\n2. Next sessions\n3. View course content\n4. Register\n5. Talk to an officer"), "numbered menu: " + mt)

# matching: a bare number only while the list is recent
W = 60 * 60_000
ok(pick("2", items, 1000, 1000 + 5 * 60_000, W) == items[1], "number within the window picks the item")
ok(pick("2", items, 1000, 1000 + 61 * 60_000, W) is None, "number after the window is not a choice")
ok(pick("2", items, 0, 5000, W) is None, "no menu sent = number is not a choice")
ok(pick("9", items, 1000, 2000, W) is None, "number off the list is not a choice")
ok(number_choice(" 3. ") == 3 and number_choice("3)") == 3 and number_choice("3 courses") is None and number_choice("2026") is None, "numberChoice")
ok(keyword_button("Register!", DEFAULT_NEW) == REGISTER, "keyword Register")
ok(keyword_button("jisajili", DEFAULT_NEW) == REGISTER and keyword_button("RATIBA", DEFAULT_NEW) == SESSIONS, "Swahili keywords")
ok(keyword_button("lipa", DEFAULT_NEW) is None, "keyword of a button the customer does not have is ignored")
ok(keyword_button("menu", []) == MENU, "Main menu keyword always works")
ok(keyword_button("how do I pay for excel?", DEFAULT_EXISTING) is None, "a normal question still goes to the AI")

# links
enc = lambda v: v.replace(" ", "%20")
ok(fill("https://x/pay?c={course}&p={phone}", {"course": "Excel Course", "phone": "255712"}, enc) == "https://x/pay?c=Excel%20Course&p=255712", "pay template")
ok(not login_allowed(False, "matched", "https://p/{svt_id}", "9"), "login: not registered")
ok(not login_allowed(True, "unmatched", "https://p/{svt_id}", "9"), "login: not matched")
ok(not login_allowed(True, "needs_officer", "https://p/{svt_id}", "9"), "login: needs officer")
ok(not login_allowed(True, "matched", "", "9"), "login: no template")
ok(not login_allowed(True, "matched", "https://p/{svt_id}", ""), "login: template needs the SVT id")
ok(login_allowed(True, "matched", "https://p/{svt_id}", "9") and login_allowed(True, "matched", "https://p/login", ""), "login allowed")

# batch pacing
ok(delay_ms(30, 90, 0.0) == 30000 and delay_ms(30, 90, 1.0) == 90000 and 30000 <= delay_ms(30, 90, 0.5) <= 90000, "30–90 s")
ok(delay_ms(90, 30, 0.0) == 30000 and delay_ms(0, 1, 0.0) == 5000, "delay order / floor")
ok(len(batch_targets([str(i) for i in range(50)], 30)) == 30 and len(batch_targets(["a", "a", "b"], 30)) == 2, "cap 30, no duplicates")
ok(clamp_cap(0) == 1 and clamp_cap(500) == 100, "cap bounds")

# registration answers
ok(normalize_phone("0712 345 678") == "+255712345678" and normalize_phone("255712345678") == "+255712345678"
   and normalize_phone("712345678") == "+255712345678" and normalize_phone("+254712345678") == "+254712345678"
   and normalize_phone("12") is None, "phone")
ok(clean_nida("19900101-12345-00001-23") == "19900101123450000123", "NIDA 20 digits with dashes")
ok(clean_nida("1234") is None and clean_nida("A9900101123450000123") is None, "bad NIDA")
ok(clean_passport("ab 123456") == "AB123456" and clean_passport("ABCDEFG") is None, "passport")
ok(mask_id("19900101123450000123") == "••••••••••••0123" and mask_id("12") == "••••", "maskId keeps only the last 4")
ok(looks_like_pin("1234") and looks_like_pin(" 123456 ") and not looks_like_pin("1") and not looks_like_pin("1234567"), "PIN-like")
ok("19900101123450000123" not in mask_digits("my id 19900101123450000123"), "ID masked in logs")
ok(valid_email("a.b@gmail.com") and not valid_email("ab@gmail") and not valid_email("a b@x.com"), "email")

# ---------- wiring checks ----------
# safe defaults: nothing changes on update until switched on
for key, default in [("cb_on", "false"), ("cb_auto_menu", "false"), ("cb_svt_hook_on", "false")]:
    ok('bool("%s", %s)' % (key, default) in PR, key + " defaults to " + default)
ok('str("cb_pay_template", "")' in PR and 'str("cb_login_template", "")' in PR, "link templates empty by default")
ok('int("cb_delay_min", CustomerButtons.DELAY_MIN_DEFAULT)' in PR and "DELAY_MIN_DEFAULT = 30" in CB and "DELAY_MAX_DEFAULT = 90" in CB and "CAP_DEFAULT = 30" in CB, "pacing defaults 30–90 s, cap 30")
ok('bool("qa_$id", true)' in PR, "operator quick actions (qa_*) unchanged")
ok(not re.search(r'"qa_[a-z_]*"', CB + CF + CS + CA), "customer buttons never use qa_* keys")
cb_keys = set(re.findall(r'"(cb_[a-z_]+)"', PR))
ok(len(cb_keys) >= 14 and all(k.startswith("cb_") for k in cb_keys), "new settings use the cb_ prefix")

# segment stored once at first contact
ok("val fresh = !all.has(chatKey)" in CH and 'if (fresh) o.put("segment", CustomerButtons.SEG_NEW).put("firstContactAt"' in CH, "segment stored at first contact")
ok('CustomerButtons.segmentOf(o.optString("segment"))' in CH, "missing segment = existing")

# listener: gated, masked before logging, first contact known before the record is made
i_first = WL.find("val firstContact = store.chat(chatKey) == null")
i_mask = WL.find("CustomerFlow.maskForLog(this, chatKey, t)")
i_log = WL.find('items.forEach { (t, time) ->\n            store.log(chatName, "IN", t)')
i_note = WL.find("store.noteIncoming(chatKey, chatName, pkg, isGroup, items)")
ok(0 < i_first < i_mask < i_log < i_note, "listener: first contact, then masking, then logging")
i_skip = WL.find("val why = skipReason(chatKey, chatName, isGroup)\n        if (why != null) {\n            store.log(chatName, \"SKIP\", why)")
i_cb = WL.find("if (!isGroup && prefs.cbOn && customerButtons(chatKey, chatName, pkg, lastRaw, firstContact)) return")
ok(0 < i_skip < i_cb, "customer buttons only when on, never for groups, after sleep/quiet/pause/limits")
ok("if (action == null || inputs.isNullOrEmpty()) return false" in WL, "no Reply button: normal path")
ok("store.noteOfficer(chatKey, chatName, pkg, CustomerButtons.maskDigits(text), r.text)" in WL and "pausedUntil[chatKey] = System.currentTimeMillis() + mins * 60_000L" in WL, "Talk to an officer: Officer list + AI paused")

# flow: no network, no SVT calls, no PIN request, ID never echoed
for code, name in [(CF, "CustomerFlow"), (CS, "CustomerSender"), (CB, "CustomerButtons"), (CA, "CustomerButtonsActivity")]:
    ok(not re.search(r"HttpURLConnection|openConnection|URL\(|OkHttp|Socket\(", code), name + " makes no network call")
ok(not re.search(r"pepmis|new\.svt|api\.svt|svt\.ac\.tz/api", CF + CS + CA + CB), "no SVT system endpoint")
ok("object SvtMatchHook" in CF and '"off" else "no SVT matching service is connected (nothing was sent)"' in CF, "SVT hook is a placeholder that sends nothing")
ok(not re.search(r'\$\{?f\.optString\("idNumber"\)', CF) and "NIDA number: received" in CF and "Passport number: received" in CF, "summary never repeats the ID number")
pin_strings = [x for x in re.findall(r'"([^"\n]*)"', CF) if re.search(r"(?i)\b(pin|password)\b", x) and "PIN-like" not in x]
ok(pin_strings and all(re.search(r"(?i)\bnever\b", x) for x in pin_strings), "never asks for a PIN or password: " + repr(pin_strings))
ok("never send it in WhatsApp" in CF and "Please never send your PIN or password here" in CF, "PIN warning")
ok('CustomerButtons.loginAllowed(true, r.matchStatus, prefs.cbLoginTemplate, r.svtId)' in CF, "Login only for registered + matched")
ok('"Pay for ${courseName(c)}:\\n$link' in CF and "use the course page" in CF, "How to pay: template link, else the course page (no confirmation step)")
ok("Timetable.entries(" in CF and "Timetable.usable(" in CF, "Next sessions from the live timetable (A059)")
ok('PRIVATE_DIR = "customer_private"' in CF, "registrations in customer_private")

# sender: batch rules
ok("!CustomerButtons.batchAllowed(buttonId)" in CS and "CustomerButtons.batchTargets(keys" in CS, "batch: allowed buttons and cap")
ok("SleepSchedule.inQuietHours(prefs)" in CS and "fun stopNow()" in CS and "CustomerButtons.delayMs(prefs.cbDelayMin, prefs.cbDelayMax" in CS, "batch: quiet hours, Stop, random wait")
ok("CustomerFlow.loginAllowed(ctx, prefs, key)" in CS, "single-chat Login checks registration + match")
ok("restricted or banned" in CA, "ban-risk warning shown")
ok("CustomerButtons.maskId(r.idNumber)" in CA, "ID masked on screen")

# privacy of backups
ok('<exclude domain="file" path="customer_private" />' in BR and DX.count('<exclude domain="file" path="customer_private" />') == 2, "auto backup leaves registrations out")
ok('SKIP_DIRS = setOf("imports", "customer_private")' in FU, "SINNOGRAM backup file leaves registrations out")

# entry point and help
ok('android:name=".CustomerButtonsActivity"' in MF, "screen registered")
ok("CustomerButtonsActivity::class.java" in FB and 'InfoMode.mark(cbBtn, "customer_buttons")' in FB, "Actions → Customer buttons")
for k in ["customer_buttons", "cb_on", "cb_auto_menu", "cb_available", "cb_sets", "cb_menu_text", "cb_links", "cb_send", "cb_override", "cb_pacing", "cb_registrations", "cb_svt_hook"]:
    ok(HT.count('"%s" to "' % k) == 2, "help text + title for " + k)

# one group per person stays enforced
GC = (src / "GroupCheck.kt").read_text()
ok("val withLinks = GroupList.withLink(groups).let { if (forceContact) it else it.take(1) }" in GC, "one group per person")

if fails:
    print("FAIL")
    for f in fails: print(" -", f)
    sys.exit(1)
print("PASS test_customer_buttons_a070.py")
