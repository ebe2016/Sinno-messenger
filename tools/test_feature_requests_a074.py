#!/usr/bin/env python3
"""
File: tools/test_feature_requests_a074.py
Purpose: Checks A074 "Suggest a feature" and the Quick actions ⚙ editor without a phone.
What it does: Mirrors the pure rules (shake = 3 jolts in 1.2 s with a 5 s pause, jolt spacing, shake strengths,
              phone-screenshot file test, "how written" label, Quick actions list merge / move / remove / limits)
              and checks the Kotlin source matches; then checks the wiring: Settings card and switches, the service
              starts / stops the watchers, the receiver URL and code are filled in, the screen is declared, ML Kit is
              a dependency, the sheet menu has its ⚙ and reads the saved list, "Close" stays last, help texts exist,
              and the receiver script keeps its secret out of the file.
Run: python3 tools/test_feature_requests_a074.py
Created: 2026-12-11 (A074)
"""
import json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app/src/main/java/tz/sinnovate/messenger")
def rd(n): return open(os.path.join(SRC, n), encoding="utf-8").read()

FR = rd("FeatureRequests.kt"); FG = rd("FeatureGestures.kt"); ACT = rd("FeatureRequestActivity.kt")
HW = rd("HandwritingPad.kt"); QA = rd("QuickActionsConfig.kt"); QAA = rd("QuickActionsActivity.kt")
BUB = rd("FloatingBubble.kt"); SET = rd("SettingsActivity.kt"); SVC = rd("WaListenerService.kt")
HELP = rd("HelpTexts.kt"); PREFS = rd("Prefs.kt")
MAN = open(os.path.join(ROOT, "app/src/main/AndroidManifest.xml"), encoding="utf-8").read()
GRADLE = open(os.path.join(ROOT, "app/build.gradle.kts"), encoding="utf-8").read()
GS = open(os.path.join(ROOT, "tools/feature_requests_receiver.gs"), encoding="utf-8").read()

fails = []
def ok(c, m):
    if not c: fails.append(m)

# ---------------- shake ----------------
def shake_step(peaks, now, last_shake):
    kept = [p for p in peaks + [now] if now - p <= 1200][-6:]
    is_shake = len(kept) >= 3 and now - last_shake >= 5000
    return ([] if is_shake else kept, is_shake)

ok('val kept = (peaks + now).filter { now - it <= 1_200L }.takeLast(6)' in FR, "shake window 1.2 s")
ok('val isShake = kept.size >= 3 && now - lastShake >= 5_000L' in FR, "3 jolts, 5 s pause")
p, s = shake_step([], 10_000, 0); ok(not s, "one jolt is not a shake")
p, s = shake_step(p, 10_300, 0); ok(not s, "two jolts are not a shake")
p, s = shake_step(p, 10_600, 0); ok(s and p == [], "three jolts in 0.6 s = a shake")
p, s = shake_step([20_000, 20_200], 20_400, 17_000); ok(not s, "no second shake within 5 s")
p, s = shake_step([30_000], 31_500, 0); ok(p == [31_500] and not s, "old jolts drop out")
ok('gForce >= threshold && now - lastPeak >= 120L' in FR, "jolts closer than 120 ms count once")
ok('0 -> 2.6f' in FR and '2 -> 1.7f' in FR and 'else -> 2.1f' in FR, "shake strengths firm / light / normal")
ok("if (pm != null && !pm.isInteractive) return" in FG, "no shake action with the screen off")
ok("if (busy || FeatureRequestActivity.isOpen) return" in FG, "no shake while the screen is already open")
ok("a11y.screenshotBase64()" in FG and FG.index("screenshotBase64") < FG.index("FeatureRequestActivity.openWith"),
   "screenshot is taken before the screen opens")

# ---------------- screenshots ----------------
def is_shot(path, name):
    p = (path or "").lower(); n = (name or "").lower()
    return "screenshot" in p or n.startswith("screenshot") or "screen_shot" in n or "screencap" in n
ok(is_shot("Pictures/Screenshots/", "Screenshot_20261211-194200.png"), "Pictures/Screenshots")
ok(is_shot("DCIM/Screenshots/", "IMG.jpg"), "DCIM/Screenshots")
ok(is_shot(None, "Screenshot_2026.jpg"), "file name only")
ok(not is_shot("DCIM/Camera/", "IMG_2026.jpg"), "a camera photo is not a screenshot")
ok(not is_shot("WhatsApp/Media/WhatsApp Images/", "IMG-2026-WA0001.jpg"), "a WhatsApp photo is not a screenshot")
ok("ImageUtil.access(c) == ImageUtil.Access.FULL" in FG, "watcher only with full photo access")
ok("System.currentTimeMillis() - added < 20_000L" in FG and "if (id == lastSeenShot) return" in FG, "only fresh, once")
ok("setAutoCancel(true)" in FG and "FLAG_IMMUTABLE" in FG, "notification offer, immutable intent")

# ---------------- requests ----------------
def method_label(m):
    return " + ".join(x for x in ["typed", "voice", "handwriting"] if x in m) or "typed"
ok(method_label({"voice", "typed"}) == "typed + voice", "label order")
ok(method_label(set()) == "typed", "empty = typed")
ok('const val KEEP = 50' in FR, "keeps 50")
ok('"Content-Type", "application/json; charset=utf-8"' in FR and 'c.instanceFollowRedirects = true' in FR,
   "posts JSON and follows the Apps Script redirect")
ok("RECEIVER_URL_PLACEHOLDER" not in FR and "RECEIVER_CODE_PLACEHOLDER" not in FR, "receiver URL and code filled in")
ok('const val RECEIVER_URL = "https://script.google.com/macros/s/' in FR, "receiver is an Apps Script web app")
ok("PropertiesService.getScriptProperties().getProperty('SINNOGRAM_TOKEN')" in GS and "MAX_PER_HOUR = 40" in GS,
   "receiver: secret in Script Properties, 40 an hour")
ok("ids.indexOf(id) >= 0" in GS, "receiver: same id never twice (Retry is safe)")
ok("return /^[=+\\-@]/.test(s)" in GS, "receiver: no formulas from the app")

# ---------------- quick actions ----------------
BUILTIN = ["reply", "course", "post", "sender", "more", "floating"]
ok('val BUILTIN = listOf(REPLY, COURSE, POST, SENDER, MORE, FLOATING)' in QA, "built-in rows")
ok('const val MAX_CUSTOM = 8' in QA, "8 added actions")
ACTIONS = ["reply", "course", "invite", "customer", "text", "inbox", "open_app"]
def parse(raw):
    if not raw: return [{"id": b, "on": True} for b in BUILTIN]
    rows = []
    try: a = json.loads(raw)
    except Exception: return [{"id": b, "on": True} for b in BUILTIN]
    for o in a:
        i = o.get("id", "")
        if not i or any(r["id"] == i for r in rows): continue
        if i in BUILTIN: rows.append({"id": i, "on": o.get("on", True)}); continue
        if o.get("action") not in ACTIONS: continue
        if sum(1 for r in rows if r["id"] not in BUILTIN) >= 8: continue
        rows.append(dict(o))
    for b in BUILTIN:
        if not any(r["id"] == b for r in rows): rows.append({"id": b, "on": True})
    return rows
r = parse('[{"id":"more","on":false},{"id":"qa1","action":"text","arg":"Hi","label":"Hi"},{"id":"reply"}]')
ok([x["id"] for x in r] == ["more", "qa1", "reply", "course", "post", "sender", "floating"], "saved order kept, missing built-ins appended")
ok(r[0]["on"] is False, "hidden row stays hidden")
r = parse('[{"id":"qaX","action":"rocket"}]')
ok([x["id"] for x in r] == BUILTIN, "unknown action dropped")
r = parse(json.dumps([{"id": f"q{i}", "action": "text", "arg": "x", "label": "x"} for i in range(12)]))
ok(sum(1 for x in r if x["id"] not in BUILTIN) == 8, "at most 8 added actions")
ok("fun remove(rows: List<Row>, id: String): List<Row> = rows.filterNot { it.id == id && it.custom }" in QA,
   "built-in rows can be hidden, not deleted")
ok("for (r in QuickActionsConfig.visible(QuickActionsConfig.parse(prefs.qaRows)))" in BUB, "menu follows the saved list")
ok('QuickActionsActivity.open(workspaceContext())' in BUB and 'InfoMode.mark(gear, "qa_gear")' in BUB, "⚙ in the menu title")
i_close = BUB.index('box.addView(menuItem("Close", "nav_actions") {})')
i_loop = BUB.index("for (r in QuickActionsConfig.visible(")
ok(i_close > i_loop, "Close stays last")
ok('QuickActionsConfig.REPLY -> if (prefs.quickAction("reply"))' in BUB, "Reply row keeps its old switch")
ok('runAction(r.action, r.arg, r.send, r.label)' in BUB, "added rows run like floating buttons")
ok('prefs.qaRows = ""' in QAA, "Restore = original list")

# ---------------- wiring ----------------
ok('android:name=".FeatureRequestActivity"' in MAN and 'android:name=".QuickActionsActivity"' in MAN, "screens declared")
ok('implementation("com.google.mlkit:digital-ink-recognition:18.1.0")' in GRADLE, "ML Kit digital ink")
ok("FeatureGestures.sync(this)   // A074" in SVC and "FeatureGestures.stop(this)" in SVC, "service starts / stops watchers")
ok('FeatureRequestActivity.open(this)' in SET and 'prefs.frShake = on' in SET and 'prefs.frShotWatch = on' in SET,
   "Settings: open, shake switch, screenshot switch")
ok('if (requestCode == 7) FeatureGestures.sync(this)' in SET, "watcher starts once photos are allowed")
ok('get() = bool("fr_shake", false)' in PREFS, "shake is off until turned on")
ok("RecognizerIntent.ACTION_RECOGNIZE_SPEECH" in ACT and '"sw-TZ"' in ACT, "voice in English or Kiswahili")
ok("DigitalInkRecognition.getClient" in HW and "mgr.download(model" in HW, "handwriting on the phone, model downloads once")
ok("parent?.requestDisallowInterceptTouchEvent(true)" in HW, "writing does not scroll the page")
for k in ["fr_settings", "fr_text", "fr_lang", "fr_voice", "fr_hand", "fr_shot", "fr_send", "fr_share", "fr_list",
          "fr_shake", "fr_shake_level", "fr_shot_watch", "qa_gear", "qa_builtin", "qa_custom", "qa_on", "qa_edit",
          "qa_order", "qa_delete", "qa_add", "qa_restore"]:
    ok(f'"{k}" to "' in HELP, "help text " + k)
for n, s in [("FeatureRequests.kt", FR), ("FeatureGestures.kt", FG), ("FeatureRequestActivity.kt", ACT),
             ("HandwritingPad.kt", HW), ("QuickActionsConfig.kt", QA), ("QuickActionsActivity.kt", QAA)]:
    ok(s.startswith("/*") and "Purpose:" in s[:300] and "Created: 2026-12-11 (A074)" in s[:2500], n + " header")

if fails:
    print("FAIL")
    for m in fails: print(" -", m)
    sys.exit(1)
print("feature requests + quick actions a074 ok")
