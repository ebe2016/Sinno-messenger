#!/usr/bin/env python3
"""Mirrors DateMatch.kt (keep in sync). Run: python3 tools/test_date_match.py"""
from datetime import date
from calendar import monthrange
import re

EN = "january february march april may june july august september october november december".split()
SW = "januari februari machi aprili mei juni julai agosti septemba oktoba novemba desemba".split()
MONTHS = {}
for i, n in enumerate(EN, 1):
    MONTHS[n] = i
    MONTHS[n[:3]] = i
for i, n in enumerate(SW, 1):
    MONTHS[n] = i
MONTHS["disemba"] = 12
MONTH_ALT = "|".join(sorted(MONTHS, key=len, reverse=True))

def safe(y, m, d):
    try:
        return date(y, m, d)
    except ValueError:
        return None

def year_or_none(s):
    if not s:
        return None
    n = int(s)
    return 2000 + n if n < 100 else n

def resolve(month, day, year, today):
    if month < 1 or month > 12:
        return None
    if year is not None:
        return safe(year, month, day)
    this = safe(today.year, month, day)
    if this is None:
        return None
    return this if this >= today else date(today.year + 1, month, day)

def parse_dates(text, today):
    found = []
    def add(d):
        if d and d not in found:
            found.append(d)
    for m in re.finditer(r"\b(20\d{2})-(\d{1,2})-(\d{1,2})\b", text, re.I):
        add(safe(int(m.group(1)), int(m.group(2)), int(m.group(3))))
    for m in re.finditer(rf"(?i)\b(\d{{1,2}})(?:st|nd|rd|th)?\s+(?:of\s+)?({MONTH_ALT})\.?(?:\s*,?\s*(20\d{{2}}|\d{{2}}))?\b", text):
        add(resolve(MONTHS[m.group(2).lower().strip(".")], int(m.group(1)), year_or_none(m.group(3) or ""), today))
    for m in re.finditer(rf"(?i)\b({MONTH_ALT})\.?\s+(\d{{1,2}})(?!\d)(?:st|nd|rd|th)?(?:\s*,?\s*(20\d{{2}}|\d{{2}}))?\b", text):
        add(resolve(MONTHS[m.group(1).lower().strip(".")], int(m.group(2)), year_or_none(m.group(3) or ""), today))
    for m in re.finditer(rf"(?i)\btarehe\s+(\d{{1,2}})\s+({MONTH_ALT})\.?(?:\s*,?\s*(20\d{{2}}|\d{{2}}))?\b", text):
        add(resolve(MONTHS[m.group(2).lower().strip(".")], int(m.group(1)), year_or_none(m.group(3) or ""), today))
    for m in re.finditer(r"\b(\d{1,2})[/\-.](\d{1,2})(?:[/\-.](\d{2,4}))?\b", text):
        a, b = int(m.group(1)), int(m.group(2))
        y = year_or_none(m.group(3) or "")
        if a > 12 and 1 <= b <= 12:
            month, day = b, a
        elif b > 12 and 1 <= a <= 12:
            month, day = a, b
        else:
            month, day = b, a  # day/month
        add(resolve(month, day, y, today))
    return found

def parse_sessions(knowledge):
    hits, seen = [], set()
    def add(d, title, details):
        t = title.strip().rstrip(".")
        if not d or not t:
            return
        k = f"{d.isoformat()}|{t.lower()}"
        if k in seen:
            return
        seen.add(k)
        hits.append((d, t, details.strip()))
    for block in re.split(r"\n---\s*\n", knowledge):
        dm = re.search(r"(?im)^session[ _]?date\s*:\s*(\d{4}-\d{2}-\d{2})\s*$", block)
        tm = re.search(r"(?im)^title\s*:\s*(.+)\s*$", block)
        if dm and tm:
            add(safe(*map(int, dm.group(1).split("-"))), tm.group(1), block)
    line_date = re.compile(rf"(?im)^\s*(\d{{1,2}})\s+({MONTH_ALT})\.?\s+(20\d{{2}})\s*$")
    lines = knowledge.split("\n")
    for i, line in enumerate(lines):
        m = line_date.search(line)
        if not m:
            continue
        d = resolve(MONTHS[m.group(2).lower().strip(".")], int(m.group(1)), year_or_none(m.group(3)), date(2000, 1, 1))
        rest = [x.strip() for x in lines[i + 1 :] if x.strip()]
        if not rest:
            continue
        title = rest[0]
        if title.lower() in ("details", "register") or title.lower().startswith(("fee", "http", "home")) or len(title) < 8:
            continue
        fee = next((x for x in rest[1:] if x.lower().startswith("fee")), None)
        add(d, title, "\n".join(x for x in (title, fee) if x))
    return hits

def matches(message, knowledge, today):
    sessions = parse_sessions(knowledge)
    out = {}
    for d in parse_dates(message, today):
        out[d] = [s for s in sessions if s[0] == d]
    return out

TODAY = date(2026, 12, 5)
KNOWLEDGE = """
14 Dec 2026
COURSE 2: TRA Tax Audit Response, Objection & Appeals Management Masterclass
Fee: TSh 550,000
Details
Register

title: Course 1: TRA Tax Return Filing and IDRAS Portal Management Masterclass
session date: 2026-11-30
fee: 550,000
currency: TZS
---
title: COURSE 2: TRA Tax Audit Response, Objection & Appeals Management Masterclass
session date: 2026-12-14
fee: 550,000
currency: TZS
---
title: Course 3: Taxpayer’s Tax Position with TRA, Debt Reduction and Reconciliation
session date: 2026-12-21
fee: 550,000
currency: TZS
---
title: Course 6: Advanced Excel with AI for Professionals
session date: 2027-01-25
fee: 550,000
currency: TZS
---
title: COURSE 4: Advanced IFRS Financial Statement Preparation with Excel Automation
session date: 2027-02-08
fee: 550,000
---
title: Morning tax clinic
session date: 2026-12-14
fee: 0
"""

def titles(hits):
    return [h[1] for h in hits]

failed = 0

def eq(name, got, expected):
    global failed
    if got != expected:
        failed += 1
        print(f"FAIL {name}\n  got:      {got}\n  expected: {expected}")
    else:
        print(f"ok   {name}")

# date parsing
cases = {
    "December 14th": [date(2026, 12, 14)],
    "What is the agenda for December 14th regarding the tax audit training?": [date(2026, 12, 14)],
    "14 Dec": [date(2026, 12, 14)],
    "14/12": [date(2026, 12, 14)],
    "14-12-2026": [date(2026, 12, 14)],
    "12/14": [date(2026, 12, 14)],
    "2026-12-14": [date(2026, 12, 14)],
    "14th of December": [date(2026, 12, 14)],
    "Desemba 14": [date(2026, 12, 14)],
    "tarehe 14 Desemba": [date(2026, 12, 14)],
    "14 Desemba 2026": [date(2026, 12, 14)],
    "November 30": [date(2027, 11, 30)],  # already passed in 2026
    "30 Nov 2026": [date(2026, 11, 30)],
    "21 Dec": [date(2026, 12, 21)],
    "25 Jan": [date(2027, 1, 25)],
    "How much is the audit course?": [],
    "14 Dec or 21 Dec": [date(2026, 12, 14), date(2026, 12, 21)],
    "30 February": [],
    "5 December 2026": [date(2026, 12, 5)],  # today counts as upcoming
}
for text, expected in cases.items():
    eq(f"dates: {text}", parse_dates(text, TODAY), expected)

# session matching
m = matches("What is the agenda for December 14th regarding the tax audit training?", KNOWLEDGE, TODAY)
eq("one date, two programs (clarify)", list(m.keys()), [date(2026, 12, 14)])
# knowledge fixture includes an extra same-day clinic to test 'several'
eq("two programs on 14 Dec", len(m[date(2026, 12, 14)]), 2)

# without the extra clinic, exactly one
k1 = KNOWLEDGE.replace("title: Morning tax clinic\nsession date: 2026-12-14\nfee: 0\n", "")
m1 = matches("14 Dec", k1, TODAY)
eq("exactly one on 14 Dec", titles(m1[date(2026, 12, 14)]),
   ["COURSE 2: TRA Tax Audit Response, Objection & Appeals Management Masterclass"])
eq("do not ask which: unique", len(m1[date(2026, 12, 14)]), 1)

m0 = matches("4 July", k1, TODAY)
eq("none on 4 July", m0[date(2027, 7, 4)], [])

eq("21 Dec is course 3", titles(matches("21/12", k1, TODAY)[date(2026, 12, 21)])[0].startswith("Course 3"), True)

print()
print("FAILED" if failed else "ALL PASSED", f"({failed} failed)" if failed else "")
raise SystemExit(1 if failed else 0)
