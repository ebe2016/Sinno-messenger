#!/usr/bin/env python3
"""A060: Reply review (Claude). Every sent AI reply is recorded; each ended Tanzania hour is reviewed by Claude in one
call (strict JSON: ok / minor / material); material findings go to the 🔔 bell with a notification; a daily report at
21:00 Tanzania time aggregates the hours (counts, mistakes, patterns, 1-5 instruction lines); a line is added to the
instructions ONLY on the "Add to instructions" tap; no Claude key = "Connect Claude in AI setup" and review off by
default; the reviewer never sends anything to customers. Mirrors ReplyReviewLogic.kt and checks the wiring."""
import datetime, json, pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

# ---- mirror of ReplyReviewLogic.kt ----
EAT = 3 * 3600 * 1000; HOUR = 3600 * 1000; DAY = 24 * HOUR
VERDICTS = ["ok", "minor", "material"]
CATS = ["date", "fee", "link", "name", "agenda", "language", "tax_advice", "officer_handover", "invite_group",
        "contradicts_knowledge", "tone_safety", "other"]
NO_KEY = "Connect Claude in AI setup"
def enabled(sw, has): return True if sw == 1 else False if sw == 0 else has
def job_status(on, has, last):
    if not has: return NO_KEY
    if not on: return "Off"
    return last or "On · the first review runs within the hour"
def setup_needs_claude(sw, has): return sw == 1 and not has
def hour_start(t): return ((t + EAT) // HOUR) * HOUR - EAT
def day_start(t): return ((t + EAT) // DAY) * DAY - EAT
def day_key(t): return (datetime.date(1970, 1, 1) + datetime.timedelta(days=(t + EAT) // DAY)).isoformat()
def due(item_t, now): return hour_start(item_t) < hour_start(now)
def report_end(day, mins): return (datetime.date.fromisoformat(day) - datetime.date(1970, 1, 1)).days * DAY - EAT + mins * 60000
def report_start(day, mins): return report_end(day, mins) - DAY
def latest_due_day(now, mins): return day_key(now - mins * 60000)
def next_report_at(now, mins):
    t = day_start(now) + mins * 60000
    return t if t > now else t + DAY
def parse_verdicts(raw):
    t = raw.replace("```json", "").replace("```", "").strip()
    a, b = t.find("{"), t.find("[")
    if b >= 0 and (a < 0 or b < a): arr = json.loads(t[b:t.rfind("]") + 1])
    else:
        if a < 0: raise ValueError("no JSON")
        arr = json.loads(t[a:t.rfind("}") + 1])["reviews"]
    out = []
    for o in arr:
        if not isinstance(o, dict): continue
        i = str(o.get("id", "")).strip(); v = str(o.get("verdict", "")).strip().lower()
        if not i or v not in VERDICTS: continue
        c = str(o.get("category", "")).strip().lower().replace(" ", "_").replace("-", "_")
        out.append(dict(id=i, verdict=v, category=c if c in CATS else "other", why=o.get("explanation", "").strip(),
                        corrected=o.get("corrected_reply", "").strip(), suggestion=o.get("suggested_instruction", "").strip()[:300]))
    return out
def rings_bell(v): return v["verdict"] == "material"
def norm(s): return re.sub(r"[^a-z0-9]+", " ", s.lower()).strip()
def aggregate(day, items, mins):
    s, e = report_start(day, mins), report_end(day, mins)
    w = sorted([x for x in items if s <= x["t"] < e], key=lambda x: x["t"])
    rev = [x for x in w if x["v"]]
    mat = [x for x in rev if x["v"] == "material"]; mino = [x for x in rev if x["v"] == "minor"]
    counts = {}
    for x in mat + mino: counts[x["cat"]] = counts.get(x["cat"], 0) + 1
    patterns = sorted([(k, n) for k, n in counts.items() if n >= 2], key=lambda p: (-p[1], p[0]))
    ranked = sorted(mat, key=lambda x: -counts[x["cat"]]) + sorted(mino, key=lambda x: -counts[x["cat"]])
    seen, sugg = set(), []
    for x in ranked:
        t = x["sug"].strip()
        if not t or norm(t) in seen: continue
        seen.add(norm(t)); sugg.append(t)
        if len(sugg) == 5: break
    return dict(total=len(w), reviewed=len(rev), ok=sum(1 for x in rev if x["v"] == "ok"), minor=len(mino),
                material=len(mat), not_reviewed=len(w) - len(rev), patterns=patterns, suggestions=sugg)
def with_suggestion(prompt, line):
    l = line.strip()
    if not l or norm(l) in norm(prompt): return prompt
    return prompt.rstrip() + "\n" + l
def eat(y, mo, d, h, mi=0): return int(datetime.datetime(y, mo, d, h, mi, tzinfo=datetime.timezone(datetime.timedelta(hours=3))).timestamp() * 1000)

# 1. JSON parsing
good = '{"reviews":[{"id":"a1","verdict":"material","category":"date","explanation":"22 Feb is not the soonest; 11 Jan 2027 is.","corrected_reply":"The next session starts 11 January 2027.","suggested_instruction":"Always give the soonest upcoming session date from the live block."},{"id":"a2","verdict":"OK","category":"","explanation":"","corrected_reply":"","suggested_instruction":""}]}'
v = parse_verdicts(good)
ok(len(v) == 2 and v[0]["verdict"] == "material" and v[0]["category"] == "date" and v[1]["verdict"] == "ok", "strict JSON parsed, verdict case-insensitive")
ok(len(parse_verdicts("```json\n" + good + "\n```")) == 2, "code fences around the JSON are tolerated")
ok(len(parse_verdicts('Here you go: [{"id":"b","verdict":"minor","category":"Tone Safety"}]')) == 1 and parse_verdicts('[{"id":"b","verdict":"minor","category":"tone safety"}]')[0]["category"] == "tone_safety", "bare array + category normalised")
ok(parse_verdicts('{"reviews":[{"id":"c","verdict":"terrible"},{"verdict":"ok"},{"id":"d","verdict":"minor","category":"weird"}]}') == [dict(id="d", verdict="minor", category="other", why="", corrected="", suggestion="")],
   "unknown verdicts and missing ids are dropped (stay unreviewed); unknown category -> other")
try: parse_verdicts("Sorry, I cannot help."); ok(False, "no JSON -> error")
except ValueError: ok(True, "no JSON -> error (reported on the AI failure bell)")

# 2. material -> bell
ok([rings_bell(x) for x in v] == [True, False] and not rings_bell(dict(verdict="minor")), "only material verdicts ring the bell")
RV = R("ReplyReview.kt"); RL = R("ReplyReviewLogic.kt"); UI = R("ReplyReviewUi.kt"); AU = R("AiAlertsUi.kt")
ok("if (ReplyReviewLogic.ringsBell(v))" in RV and "addFinding(app, ReplyReviewLogic.apply(b, v, at))" in RV, "Kotlin: a material verdict is added to the bell at once")
af = RV.split("private fun addFinding")[1].split("fun dismissFinding")[0]
ok("AiAlerts.changed()" in af and "notifyFinding(ctx, item)" in af, "Kotlin: the bell repaints and an Android notification is posted")
ok("AiAlerts.count(ctx) + ReplyReview.bellCount(ctx)" in AU and AU.count("ReplyReviewUi.bellSection(act, b)") == 2, "Kotlin: the 🔔 count and list include reply-review findings and new reports")
ok('fun ringsBell(v: Verdict): Boolean = v.verdict == "material"' in RL, "Kotlin: ringsBell = material only")
ok("putExtra(extra, value)" in RV and "ReplyReviewUi.handleIntent(this)" in R("MainActivity.kt"), "Kotlin: tapping the notification opens the finding / report")
fs = UI.split("fun showFinding")[1].split("fun showReport")[0]
ok(all(k in fs for k in ['"Customer wrote', '"SINNOGRAM replied"', '"Why it is wrong"', '"Better reply"', '"Open WhatsApp chat"']), "Kotlin: finding sheet shows message, reply, why, better reply and Open WhatsApp chat")
ok("WaOpen.open(act, m.number, m.pkg, null)" in fs, "Kotlin: Open WhatsApp chat opens the chat without typing anything")

# 3. daily aggregation
D = "2026-12-09"; M = 21 * 60
def it(t, vv, cat="", sug=""): return dict(t=t, v=vv, cat=cat, sug=sug)
items = [
    it(eat(2026, 12, 8, 20, 59), "material", "date", "outside window (before 21:00 the day before)"),
    it(eat(2026, 12, 8, 21, 0), "ok"),
    it(eat(2026, 12, 9, 9), "material", "date", "Always give the soonest upcoming session date."),
    it(eat(2026, 12, 9, 10), "material", "date", "always give the SOONEST upcoming session date"),
    it(eat(2026, 12, 9, 11), "material", "language", "Reply in the language of the customer's latest message."),
    it(eat(2026, 12, 9, 12), "minor", "link", "Add the course link when the customer asks about a course."),
    it(eat(2026, 12, 9, 13), "minor", "link", "Keep replies under 80 words."),
    it(eat(2026, 12, 9, 14), "ok"), it(eat(2026, 12, 9, 15), "ok"),
    it(eat(2026, 12, 9, 20, 30), ""),
    it(eat(2026, 12, 9, 21, 0), "material", "fee", "outside window (after 21:00)"),
]
a = aggregate(D, items, M)
ok((a["total"], a["reviewed"], a["ok"], a["minor"], a["material"], a["not_reviewed"]) == (9, 8, 3, 2, 3, 1), "counts: window 21:00 Dec 8 – 21:00 Dec 9 Tanzania time")
ok(a["patterns"] == [("date", 2), ("link", 2)], "recurring patterns = categories seen at least twice")
ok(a["suggestions"][0] == "Always give the soonest upcoming session date." and len(a["suggestions"]) == 4, "suggestions: material first, duplicates removed")
many = [it(eat(2026, 12, 9, 10, i), "material", "fee", f"Line {i}") for i in range(8)]
ok(len(aggregate(D, many, M)["suggestions"]) == 5, "at most 5 suggested instruction lines")
ok(aggregate(D, [], M)["total"] == 0, "empty day -> zero report")
ok("No AI replies were sent in this period." in RL and "Recurring patterns:" in RL and "Suggested instruction lines for ChatGPT:" in RL, "Kotlin: report text has counts, mistakes, patterns, suggestions (shareable)")
ok("KEEP_REPORTS_DAYS = 40" in RL and "Intent.ACTION_SEND" in UI and "fun showReports" in UI, "Kotlin: reports kept 40 days, viewable and shareable as text")

# 4. suggestion applied only on tap
p0 = "Be polite."
ok(with_suggestion(p0, "Always give the soonest date.") == "Be polite.\nAlways give the soonest date.", "Add to instructions appends the line")
ok(with_suggestion("Be polite.\nAlways give the soonest date.", "always give the SOONEST date") == "Be polite.\nAlways give the soonest date.", "the same line is never added twice")
calls = [(n, t.count("withSuggestion(")) for n, t in (("ReplyReview.kt", RV), ("ReplyReviewUi.kt", UI))]
ok(calls == [("ReplyReview.kt", 0), ("ReplyReviewUi.kt", 1)], "withSuggestion is used only in the UI")
tap = UI.split("add.setOnClickListener {")[1].split("dismiss.setOnClickListener")[0]
ok("ReplyReviewLogic.withSuggestion(before, s.text)" in tap and "prefs.setSystemPromptNow(updated)" in tap, "the instructions change only inside the Add to instructions tap")
ok("setSystemPromptNow" not in RV and "systemPrompt =" not in RV and UI.count("setSystemPromptNow") == 1, "the reviewer itself never changes the instructions")
ok('setSuggestion(act, day, i, "added")' in tap and '"dismissed"' in UI, "Add / Dismiss state is kept per suggestion")

# 5. no-key state
ok(enabled(-1, False) is False and enabled(-1, True) is True and enabled(1, False) is True and enabled(0, True) is False, "default: on only when a Claude key exists; the user's switch wins")
ok(job_status(True, False, "x") == NO_KEY and job_status(False, True, "") == "Off" and job_status(True, True, "Last review ok") == "Last review ok", "job row: no key -> 'Connect Claude in AI setup'")
ok(setup_needs_claude(1, False) and not setup_needs_claude(-1, False) and not setup_needs_claude(0, False) and not setup_needs_claude(1, True), "setup check lists Claude (optional) only when review was turned on")
P = R("Prefs.kt"); SS = R("SetupScan.kt")
ok('int("review_switch", -1)' in P and "ReplyReviewLogic.enabled(reviewSwitch, apiKey(\"claude\").isNotBlank())" in P, "Kotlin: switch stored as -1 until tapped (no automatic setting change)")
writes = [n for n in SRC.glob("*.kt") if "reviewSwitch =" in n.read_text()]
ok([w.name for w in writes] == ["ReplyReviewUi.kt"] and "prefs.reviewSwitch = if (v) 1 else 0" in UI, "Kotlin: the switch is written only by the user's tap")
ok('Check("review_claude", "Claude for Reply review (optional)", false, false' in SS, "Kotlin: setup check row is optional (required = false)")
ok("if (key.isBlank()) { prefs.reviewLastLine = ReplyReviewLogic.NO_KEY; return ReplyReviewLogic.NO_KEY }" in RV, "Kotlin: no key -> nothing is sent to Claude")
ok("if (!prefs.reviewOn || reply.isBlank()) return@execute" in RV, "Kotlin: replies are only recorded while review is on")

# 6. Tanzania-time scheduling
now = eat(2026, 12, 9, 10, 2)
ok(hour_start(now) == eat(2026, 12, 9, 10), "hour boundaries are Tanzania hours")
ok(due(eat(2026, 12, 9, 9, 59), now) and not due(eat(2026, 12, 9, 10, 1), now), "a reply is reviewed once its Tanzania hour has ended")
ok(next_report_at(now, M) == eat(2026, 12, 9, 21) and next_report_at(eat(2026, 12, 9, 21, 0), M) == eat(2026, 12, 10, 21), "next report: 21:00 Tanzania time (18:00 UTC)")
ok(datetime.datetime.fromtimestamp(next_report_at(now, M) / 1000, datetime.timezone.utc).hour == 18, "21:00 EAT = 18:00 UTC")
ok(latest_due_day(eat(2026, 12, 9, 20, 59), M) == "2026-12-08" and latest_due_day(eat(2026, 12, 9, 21, 0), M) == "2026-12-09", "the day's report is due from 21:00")
ok(day_key(eat(2026, 12, 10, 0, 30)) == "2026-12-10" and day_key(eat(2026, 12, 10, 0, 30) - EAT) == "2026-12-09", "day changes at Tanzania midnight, not UTC midnight")
ok("const val EAT_MS = 3L * 60 * 60 * 1000" in RL and "Math.floorDiv(t + EAT_MS, HOUR_MS)" in RL, "Kotlin: same Tanzania-time arithmetic")
ok("PeriodicWorkRequest.Builder(ReplyReviewWorker::class.java, 1, TimeUnit.HOURS)" in RV and "NetworkType.CONNECTED" in RV, "Kotlin: WorkManager every hour, waits for internet (catches up)")
ok("ReplyReviewLogic.nextReportAt(now, prefs.reviewReportMinutes)" in RV and "ExistingWorkPolicy.KEEP" in RV, "Kotlin: daily report work at the report time")
ok('implementation("androidx.work:work-runtime:' in (ROOT / "app/build.gradle.kts").read_text(), "WorkManager dependency added")
ok("ReplyReview.schedule(this)" in R("App.kt"), "scheduled when the app starts")

# 7. reviewer prompt, one call per hour, never sends to customers
ok("NEXT UPCOMING SESSION PER COURSE" in RL and "AiClient.systemFor(prefs, \"the customer\", false, emptyList())" in RV, "Claude gets the replier's own instructions + knowledge (incl. live timetable block)")
for w in ["wrong or invented date", "language", "tax advice", "hand-over to the Officer", "one group per person", "contradicting", "rude or unsafe"]:
    ok(w in RL, f"material definition mentions: {w}")
ok("MAX_PER_CALL = 20" in RL and "groupBy { ReplyReviewLogic.hourStart(it.time) }" in RV and "chunked(ReplyReviewLogic.MAX_PER_CALL)" in RV, "one Claude call per hour (split only above 20 replies)")
ok('DEFAULT_MODEL = "claude-haiku-5-5"' in RL and "prefs.reviewModel" in RV and "UiKit.dropdown(act, ReplyReviewLogic.MODELS" in UI, "cheap Claude model by default, selectable")
ok("maxTokens = 8000" in RV and "put(\"max_tokens\", maxTokens)" in R("AiClient.kt"), "the review call can return a long JSON answer")
for n in ("ReplyReview.kt", "ReplyReviewUi.kt", "ReplyReviewLogic.kt"):
    t = R(n)
    ok(not any(k in t for k in ("fillAndSend", "actionIntent.send", "RemoteInput", "askWithFallback")), f"{n}: never sends anything to a customer")
ok('AiAlerts.failedMessage("claude", key, "Reply review: Claude\'s answer was not valid JSON")' in RV and 'AiClient.askDirect("claude"' in RV, "failures use the existing AI failure bell")

# 8. every sent AI reply is recorded
W = R("WaListenerService.kt"); FB = R("FloatingBubble.kt"); UA = R("UnansweredActivity.kt")
ok(W.count("ReplyReview.record(") == 2 and FB.count("ReplyReview.record(") == 1 and UA.count("ReplyReview.record(") == 1, "auto-reply (notification + on screen), quick reply and sent drafts are recorded")
ok(W.index("val reviewHist = ReplyReview.historyFor(store, p.chatKey)") < W.index('ReplyReview.record(this, p.chatName, ch?.number'), "the customer's messages are captured before the reply is stored")
ok('"reply_review" to' in R("HelpTexts.kt") and 'InfoMode.mark(head, "reply_review")' in UI, "Info help for the AI jobs row")

if FAILED: sys.exit(1)
print("OK")
