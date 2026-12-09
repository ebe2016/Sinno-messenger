#!/usr/bin/env python3
"""A059: session dates come ONLY from the live sessions_public data. Customer asked for the next TRA Tax Returns Filing
and IDRAS Portal Management Masterclass; the AI said 22 Feb 2027 (a later session with matching words) instead of 11 Jan 2027.
Mirrors Timetable.kt: passed dates dropped, course matched by NUMBER / course id / keywords (titles differ), soonest date per
course, snapshot without any session date, live-download-failed behaviour."""
import datetime, pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

D = datetime.date
TODAY = D(2026, 12, 9)

# ---- mirror of Timetable.kt ----
NUM = re.compile(r"(?i)\bcourse\s*#?\s*(\d{1,2})\b")
def number_of(t):
    m = NUM.search(t); return int(m.group(1)) if m else None
STOP = {"and", "the", "for", "with", "using", "course", "masterclass", "from", "your", "into"}
def tokens(s): return {w for w in re.findall(r"[a-z0-9]+", s.lower()) if len(w) >= 3 and w not in STOP and not w.isdigit()}
def overlap(a, b): return len(tokens(a) & tokens(b))
def keyword_course(text, courses):
    sc = sorted(((c, overlap(text, c["title"])) for c in courses), key=lambda x: -x[1])
    if not sc or sc[0][1] < 2: return None
    if len(sc) > 1 and sc[1][1] == sc[0][1]: return None
    return sc[0][0]
def match_course(s, courses):
    if s.get("course_id"):
        for c in courses:
            if c["id"] == s["course_id"]: return c
    n = number_of(s["title"])
    if n is not None:
        for c in courses:
            if c["number"] == n and overlap(s["title"], c["title"]) >= 2: return c
    return keyword_course(s["title"], courses)
def entries(sessions, courses, today):
    acc, order = {}, []
    for c in sorted(courses, key=lambda c: c["number"]):
        acc["c:" + c["id"]] = {"number": c["number"], "title": c["title"], "labels": [], "dates": []}
    for s in sorted(sessions, key=lambda s: s["date"]):
        c = match_course(s, courses)
        n = number_of(s["title"])
        key = ("c:" + c["id"]) if c else "n:" + (str(n) if n is not None else s["title"].lower())
        a = acc.setdefault(key, {"number": n, "title": s["title"], "labels": [], "dates": []})
        if s["title"] and s["title"] not in a["labels"]: a["labels"].append(s["title"])
        if s["date"] >= today and s["date"] not in a["dates"]: a["dates"].append(s["date"])
    live = {"c:" + c["id"] for c in courses}
    own = sorted((v for k, v in acc.items() if k not in live), key=lambda v: v["number"] if v["number"] is not None else 999)
    return [acc["c:" + c["id"]] for c in sorted(courses, key=lambda c: c["number"])] + own
def soonest(sessions, courses, today, number):
    for e in entries(sessions, courses, today):
        if e["number"] == number and e["dates"]: return e["dates"][0]
    return None
def strip_snapshot(text):
    L = text.replace("\r", "").split("\n"); out = []; drop = False; i = 0
    isr = lambda l: len(l) >= 20 and set(l) == {"="}
    while i < len(L):
        if isr(L[i]) and i + 2 < len(L) and not isr(L[i + 1]) and isr(L[i + 2]):
            h = L[i + 1].strip()
            drop = h.startswith("SITE DATABASE") or bool(re.search(r"(?i)^PAGE:\s*\S*/timetable\b", h))
            if drop: i += 3; continue
        if not drop: out.append(L[i])
        i += 1
    return "\n".join(out)
def usable(has_json, live_at, now): return has_json and live_at > 0 and 0 <= now - live_at <= 24 * 3600 * 1000

# ---- the live data of 9 Dec 2026 (ids shortened) ----
C1, C2, C3, C4 = "a35d", "3ce8", "fffd", "3edb"
courses = [
    {"id": C1, "number": 1, "title": "Tax Returns Filing & TRA IDRAS Portal Management Masterclass"},
    {"id": C2, "number": 2, "title": "Preparation of Financial Statements using MS-Excel Automated Templates"},
    {"id": C3, "number": 3, "title": "TRA Debt Management, Tax Position Analysis & Reporting Masterclass"},
    {"id": C4, "number": 4, "title": "TRA Tax Audit Response, Objection & Appeals Management Masterclass"},
]
def S(cid, title, d): return {"course_id": cid, "title": title, "date": D.fromisoformat(d)}
sessions = [
    S(C1, "Course 1: TRA Tax Return Filing and IDRAS Portal Management Masterclass", "2026-11-30"),
    S(C4, "COURSE 2: TRA Tax Audit Response, Objection & Appeals Management Masterclass", "2026-12-14"),
    S(C3, "Course 3: Taxpayer’s Tax Position with TRA, Debt Reduction and Reconciliation", "2026-12-21"),
    S(C1, "COURSE 1: Tax Returns Filing & TRA Taxpayer Portal Management (IDRAS)", "2027-01-11"),
    S(None, "COURSE 5: QUICKBOOKS AND ACCOUNTING AUTOMATION MASTERCLASS", "2027-01-25"),
    S(None, "Course 6: Advanced Excel with AI for Professionals", "2027-02-01"),
    S(C2, "COURSE 4: Advanced IFRS Financial Statement Preparation with Excel Automation", "2027-02-08"),
    S(C1, "COURSE 1: TRA Tax Returns Filing and IDRAS Portal Management Masterclass", "2027-02-22"),
]

# 1. passed dates are dropped
E = entries(sessions, courses, TODAY)
all_dates = [d for e in E for d in e["dates"]]
ok(D(2026, 11, 30) not in all_dates, "30 Nov 2026 (passed) is dropped")
ok(all(d >= TODAY for d in all_dates), "no date before today (9 Dec 2026) is ever listed")
ok(entries([S(C1, "Course 1: x", "2026-12-09")], courses, TODAY)[0]["dates"] == [TODAY], "a session today still counts as upcoming")
ok(entries([S(C1, "Course 1: x", "2026-12-08")], courses, TODAY)[0]["dates"] == [], "yesterday's session is dropped")
ok(soonest(sessions, courses, D(2027, 1, 12), 1) == D(2027, 2, 22), "the block follows today: on 12 Jan 2027 Course 1 moves on to 22 Feb 2027")

# 2. Course 1 -> 11 Jan 2027 (the customer's case)
ok(soonest(sessions, courses, TODAY, 1) == D(2027, 1, 11), "Course 1 (IDRAS) next session = 2027-01-11, not 2027-02-22")
c1 = [e for e in E if e["number"] == 1][0]
ok(c1["dates"] == [D(2027, 1, 11), D(2027, 2, 22)], "Course 1 lists all upcoming dates, soonest first")
ok(len(c1["labels"]) == 3, "all three differently worded Course 1 titles are one course")
ok(soonest(sessions, courses, TODAY, 4) == D(2026, 12, 14), "TRA Tax Audit course (linked by id although titled COURSE 2) = 2026-12-14")
ok(soonest(sessions, courses, TODAY, 3) == D(2026, 12, 21), "Course 3 next session = 2026-12-21")
ok(soonest(sessions, courses, TODAY, 5) == D(2027, 1, 25) and soonest(sessions, courses, TODAY, 6) == D(2027, 2, 1), "courses without a course record (5, 6) are matched by their number")

# 3. number matching across differing titles, with and without a course id
no_id = [dict(s, course_id=None) for s in sessions if number_of(s["title"]) == 1]
ok(all(match_course(s, courses)["number"] == 1 for s in no_id), "without course ids, the three Course 1 titles still match Course 1 (number + words)")
ok(number_of("COURSE 1: x") == 1 and number_of("course #1 x") == 1 and number_of("Course 1") == 1 and number_of("COURSE  12:") == 12, "'Course 1' / 'COURSE 1' / 'course #1' read in any case")
ok(keyword_course("IDRAS tax returns portal", courses)["number"] == 1, "keywords like IDRAS map to Course 1 through the live courses table")
ok(match_course(S(None, "COURSE 4: Advanced IFRS Financial Statement Preparation with Excel Automation", "2027-02-08"), courses)["number"] == 2,
   "a session whose number points at the wrong course is matched by its words (IFRS statements = course record 2)")
ok(match_course(S(None, "Course 6: Advanced Excel with AI for Professionals", "2027-02-01"), courses) is None, "a one-word overlap (Excel) does not steal Course 6")
mixed = sessions + [S(None, "course 1 – IDRAS Tax Returns Filing refresher", "2027-01-05")]
ok(soonest(mixed, courses, TODAY, 1) == D(2027, 1, 5), "a new lower-case 'course 1' session is picked up as the soonest")
ok(soonest([], courses, TODAY, 1) is None, "no sessions -> no date (the block says no upcoming date is published yet)")

# 4. snapshot: no session dates
SAMPLE = "\n".join(["HEAD", "=" * 65, "PAGE: https://svt.ac.tz/courses   (Courses)", "=" * 65, "Course #1", "=" * 65,
    "PAGE: https://svt.ac.tz/timetable   (Timetable)", "=" * 65, "22 Feb 2027", "COURSE 1: x", "=" * 65,
    "PAGE: https://svt.ac.tz/about   (About)", "=" * 65, "About text", "=" * 65,
    "SITE DATABASE (public): UPCOMING SESSIONS / TIMETABLE", "=" * 65, "session date: 2027-02-22", "---",
    "=" * 65, "SITE DATABASE (public): COURSE RECORDS", "=" * 65, "slug: a", ""])
s = strip_snapshot(SAMPLE)
ok("22 Feb 2027" not in s and "2027-02-22" not in s and "SITE DATABASE" not in s and "/timetable" not in s, "strip removes the timetable page and the SITE DATABASE sections")
ok("Course #1" in s and "About text" in s and "/about" in s, "strip keeps the other pages")
DATE_LINE = re.compile(r"(?im)^\s*\d{1,2} (jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]* 20\d{2}\s*$")
for name, p in (("bundled asset", ROOT / "app/src/main/assets/knowledge/svt-site.txt"),
                ("published copy", ROOT.parent / "sm-rel/knowledge/svt-site.txt")):
    if not p.exists(): continue
    t = p.read_text()
    ok(not DATE_LINE.search(t) and not re.search(r"(?im)^session[ _]date\s*:", t) and not re.search(r"20(26|27)-\d\d-\d\d", t), f"{name}: no session date at all")
    ok("SITE DATABASE" not in t and "/timetable" not in t, f"{name}: no timetable page, no SITE DATABASE section")
    ok(strip_snapshot(t) == t.rstrip("\n") or strip_snapshot(t).rstrip("\n") == t.rstrip("\n"), f"{name}: stripping it again changes nothing")
    ok("+255 743 640 640" in t and "info@svt.ac.tz" in t and "PAGE: https://svt.ac.tz/contact" in t and "PAGE: https://svt.ac.tz/courses/tax-returns-tra-idras" in t,
       f"{name}: contact info and the course pages are kept")
BK = (ROOT / "tools/build_knowledge.py").read_text()
ok('("timetable"' not in BK, "build_knowledge.py no longer collects the timetable page")
ok("SITE DATABASE" not in BK.split("out+=")[-1] and "db['sessions_public']" not in BK, "build_knowledge.py no longer writes the SITE DATABASE sections")
ok("session date found in snapshot" in BK, "build_knowledge.py refuses to write a snapshot that contains a session date")

# 5. live download failed
H = 3600 * 1000
ok(usable(True, 1000, 1000 + 23 * H), "last good live copy under 24 h old is still used")
ok(not usable(True, 1000, 1000 + 25 * H), "live copy older than 24 h is not used")
ok(not usable(False, 0, 5 * H) and not usable(True, 0, 5 * H), "never downloaded -> not used")

# 6. Kotlin source checks
T = R("Timetable.kt"); CD = R("CourseData.kt"); P = R("Prefs.kt")
ok('ZoneId.of("Africa/Dar_es_Salaam")' in T and "isBefore(today)" in T, "Kotlin: today is Tanzania time and earlier sessions are dropped")
ok('(?i)\\bcourse\\s*#?\\s*(\\d{1,2})\\b' in T and "fun matchCourse" in T and "fun keywordCourse" in T, "Kotlin: course number regex (any case) + keyword match against the live courses table")
ok("NEXT UPCOMING SESSION PER COURSE" in T and "NEXT SESSION (the soonest)" in T and "All upcoming dates" in T, "Kotlin: the NEXT UPCOMING SESSION PER COURSE block lists the soonest and all upcoming dates")
ok("use ONLY this block" in T and "SOONEST upcoming date" in T and "no upcoming date is published yet" in T and "Never invent" in T, "Kotlin: prompt rules (live block only, soonest, none published, never invent)")
ok("the dates will be confirmed" in T and "Do NOT state, guess" in T, "Kotlin: failed download -> no invented date, dates will be confirmed")
ok("MAX_AGE_MS = 24L * 60 * 60 * 1000" in T, "Kotlin: a last good live copy under 24 h old may still be used")
ok("Timetable.forAi(" in CD and "Timetable.stripSnapshot(" in CD and "Timetable.stripLiveText(" in CD, "Kotlin: CourseData adds the block and strips the snapshot (bundled and downloaded) and any old live timetable text")
ok("LIVE TIMETABLE" not in CD.split("private fun liveRecords")[1].split("private fun recordsAsText")[0], "Kotlin: the raw timetable text is no longer given to the AI")
ok("knowSessionsJson" in CD and "knowLiveAt" in CD and "var knowSessionsJson" in P and "var knowLiveAt" in P, "Kotlin: sessions are saved as JSON with the time of the last successful download")
ok(CD.index("prefs.knowSessionsJson = sessions") > CD.index('JSONArray(sessions)'), "Kotlin: a live copy is saved only after the download parsed")
ok(not re.search(r"fun setKnow", P), "no fun setX for a var x in Prefs")
if FAILED: sys.exit(1)
print("OK")
