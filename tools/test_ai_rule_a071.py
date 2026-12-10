#!/usr/bin/env python3
"""A071 – Audience gear → AI rule: polish options, receiver AI (prompt / instruction) or Customers (pools).
Mirrors the pure rules in AiRule.kt and AudiencePools.kt and checks the wiring. Run: python3 tools/test_ai_rule_a071.py"""
import re, pathlib, sys

root = pathlib.Path(__file__).resolve().parent.parent
src = root / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (src / n).read_text()
AR, AP, AA, CW, CS, PR, HT = R("AiRule.kt"), R("AudiencePools.kt"), R("AiRuleActivity.kt"), R("CampaignWorkspace.kt"), R("CustomerSender.kt"), R("Prefs.kt"), R("HelpTexts.kt")
MF = (root / "app/src/main/AndroidManifest.xml").read_text()
fails = []
def ok(c, m):
    if not c: fails.append(m)

# ---------- mirror of AiRule.kt ----------
FORMATS = ["prompt", "instruction", "response", "message"]
TONES = ["polite", "professional", "casual", "friendly"]
ok('val FORMATS = listOf("prompt", "instruction", "response", "message")' in AR, "formats Prompt, Instruction, Response, Message")
ok('val TONES = listOf("polite", "professional", "casual", "friendly")' in AR, "tones Polite, Professional, Casual, Friendly")
def clean_mode(m): return "manual" if m == "manual" else "auto"
def clean_format(f): return f if f in FORMATS else "message"
def clean_tone(t): return t if t in TONES else "polite"
def option_line(m, f, t):
    return "Polish: Auto (AI picks format and tone)" if clean_mode(m) == "auto" else "Polish: %s · %s" % (clean_format(f).capitalize(), clean_tone(t).capitalize())
ok(option_line("x", "", "") == "Polish: Auto (AI picks format and tone)" and '"Polish: Auto (AI picks format and tone)"' in AR, "unknown mode = Auto")
ok(option_line("manual", "prompt", "casual") == "Polish: Prompt · Casual", "manual line")
ok(clean_format("bogus") == "message" and clean_tone(None) == "polite", "safe fallbacks")
RULE_HEADER = "\n\nADDED RULE:"
ok('const val RULE_HEADER = "\\n\\nADDED RULE:"' in AR, "rule header")
def applied(cur, text, target): return text.strip() if target == "prompt" else cur.rstrip() + RULE_HEADER + " " + text.strip()
ok(applied("Be kind.  \n", " Reply in Swahili. ", "instruction") == "Be kind.\n\nADDED RULE: Reply in Swahili.", "instruction is added at the end")
ok(applied("Be kind.", " New prompt ", "prompt") == "New prompt", "prompt replaces")
ok('if (target == AI_PROMPT) t else current.trimEnd() + RULE_HEADER + " " + t' in AR, "applied() in Kotlin")
ok("Your AI instructions will be REPLACED." in AR and "will be ADDED at the end of your AI instructions" in AR, "confirmation says what changes")

def clean_output(raw):
    t = raw.strip()
    if t.startswith("```"):
        t = t[3:]; t = t.split("\n", 1)[1] if "\n" in t else t
        t = t[:-3] if t.endswith("```") else t; t = t.strip()
    first = t.split("\n", 1)[0]
    if "\n" in t and re.fullmatch(r"(?i)(here is|here's|polished)[^\n]*:\s*", first): t = t.split("\n", 1)[1].strip()
    if len(t) >= 2 and ((t[0] == '"' and t[-1] == '"') or (t[0] == "“" and t[-1] == "”")): t = t[1:-1].strip()
    return t
ok(clean_output('Here is the polished text:\n"Hello all"') == "Hello all", "cleanOutput preamble + quotes")
ok(clean_output("```\nRule one\n```") == "Rule one", "cleanOutput fence")
ok(clean_output("Plain") == "Plain", "cleanOutput plain")

sys_auto = AR[AR.find("fun polishSystem"):AR.find("fun cleanOutput")]
ok("infer the intention" in sys_auto and "never invent" in sys_auto and "Return ONLY the polished text" in sys_auto, "auto polish instruction")
ok("Keep the same language" in sys_auto, "language kept")

# ---------- mirror of AudiencePools.kt ----------
def normalize_phone(s):
    raw = s.strip(); d = "".join(c for c in raw if c.isdigit())
    if len(d) == 10 and d.startswith("0"): return "+255" + d[1:]
    if len(d) == 12 and d.startswith("255"): return "+" + d
    if len(d) == 9 and d[0] in "67": return "+255" + d
    if raw.startswith("+") and 8 <= len(d) <= 15: return "+" + d
    return None
def clean_number(raw):
    n = normalize_phone(raw)
    if n: return n[1:]
    d = "".join(c for c in raw if c.isdigit())
    return d if 8 <= len(d) <= 15 else None
def same(a, b):
    x, y = clean_number(a), clean_number(b)
    if not x or not y: return False
    return x == y or (len(x) >= 9 and len(y) >= 9 and x[-9:] == y[-9:])
def merge(pool, add):
    out = list(pool)
    for name, num in add:
        n = clean_number(num)
        if not n: continue
        if not any(same(o[1], n) for o in out): out.append(((name.strip() or "+" + n), n))
    return out
def batch(pool, cap): return merge([], pool)[:max(1, min(100, cap))]
ok(clean_number("0712 345 678") == "255712345678" and clean_number("+44 7700 900123") == "447700900123" and clean_number("123") is None, "cleanNumber")
p = merge([], [("Asha", "0712345678"), ("Asha again", "+255 712 345 678"), ("Bad", "12"), ("", "0755000111")])
ok(p == [("Asha", "255712345678"), ("+255755000111", "255755000111")], "merge: no repeats, bad numbers dropped: %r" % (p,))
ok(len(batch([("x", "07%08d" % i) for i in range(50)], 30)) == 30, "batch cap 30")
ok("fun remove(pool: List<Member>, number: String)" in AP and "fun rename(" in AP and "fun delete(" in AP and "fun savePool(" in AP, "pools: remove, save, rename, delete")
ok('const val FILE = "audience_pools.json"' in AP, "pools file")

# ---------- wiring ----------
# separate gear on the Audience header opening a menu with AI rule
ok('UiKit.gear(ctx, "Audience tools") { audienceTools(ctx) }' in CW and 'InfoMode.mark(gear, "audience_gear")' in CW, "Audience header gear")
ok("AiRuleActivity::class.java" in CW and "AI rule" in CW, "gear menu → AI rule")
ok('android:name=".AiRuleActivity"' in MF and 'android.permission.READ_CONTACTS' in MF, "activity + contacts permission")
# polish uses the existing AI client; nothing about keys is shown
ok("AiClient.askWithFallback(prefs, system, listOf(AiClient.Msg(\"user\", text)))" in AA, "uses the AI reply provider")
ok("AutoReplyLog.scrub(" in AA and not re.search(r"apiKey\([^)]*\)\s*[,)]?\s*\+|toast\([^)]*apiKey", AA), "errors scrubbed, key never shown")
ok('UiKit.gear(this, "Polish options") { polishOptions() }' in AA, "gear on the polished section")
# AI target: saved only after Apply + confirm
i_apply = AA.find('"Apply to the AI…"'); i_conf = AA.find("AiRule.changeSummary(current, text, target)"); i_save = AA.find("prefs.setSystemPromptNow(AiRule.applied(current, text, target))")
ok(0 < i_apply < i_conf < i_save, "Apply → confirmation → save")
ok(AA.count("setSystemPromptNow") == 1 and "systemPrompt =" not in AA, "instructions changed in one place only")
# contacts asked only on use, graceful when denied
ok("requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)" in AA and "fun openContacts()" in AA, "contacts permission requested on use")
ok("Contacts not allowed – you can still add people from your chats" in AA and "catch (_: SecurityException)" in AA, "contacts denied handled")
for code in (AR, AP, AA):
    ok(not re.search(r"HttpURLConnection|openConnection|svt\.ac\.tz", code), "no direct network or svt.ac.tz")
# sending uses the A070 paced sender
ok("fun startText(ctx: Context, text: String, people: List<AudiencePools.Member>)" in CS and "AudiencePools.batch(people, prefs.cbBatchCap)" in CS, "pool send uses the batch cap")
rt = CS[CS.find("private fun runText"):CS.find("private fun sleep")]
ok("SleepSchedule.inQuietHours(prefs)" in rt and "CustomerButtons.delayMs(prefs.cbDelayMin, prefs.cbDelayMax" in rt and "if (stop) return@forEachIndexed" in rt, "pool send: quiet hours, random wait, Stop")
ok("CustomerSender.startText(this, text, targets)" in AA and "restricted or banned" in AA and "CustomerSender.stopNow()" in AA, "confirm + ban warning + Stop")
# safe defaults
for k, d in [("ar_polish_mode", "AiRule.AUTO"), ("ar_format", "AiRule.DEFAULT_FORMAT"), ("ar_tone", "AiRule.DEFAULT_TONE"),
             ("ar_receiver", "AiRule.TO_AI"), ("ar_ai_target", "AiRule.AI_INSTRUCTION"), ("ar_draft", '""'), ("ar_polished", '""')]:
    ok('str("%s", %s)' % (k, d) in PR, "default " + k)
# help texts
for k in ["audience_gear", "ar_input", "ar_polished", "ar_polish_gear", "ar_polish", "ar_copy", "ar_receiver", "ar_ai_apply",
          "ar_pool", "ar_add_chats", "ar_add_contacts", "ar_save_pool", "ar_saved_pools", "ar_send", "ar_stop"]:
    ok(HT.count('"%s" to "' % k) == 2, "help text + title " + k)

if fails:
    print("FAIL"); [print(" -", f) for f in fails]; sys.exit(1)
print("PASS test_ai_rule_a071.py")
