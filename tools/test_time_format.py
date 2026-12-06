"""Mirror of SleepSchedule parseFlexible / 12h display / window length."""
import re

def parse_flexible(raw):
    s = raw.strip().lower().replace(".", "").replace(" ", "").replace("：", ":")
    m = re.match(r"^(\d{1,2}):(\d{2})(am|pm)?$", s)
    if not m: return None
    h = int(m.group(1)); minute = int(m.group(2)); ap = m.group(3) or ""
    if minute > 59: return None
    if ap:
        if not (1 <= h <= 12): return None
        if ap == "am" and h == 12: h = 0
        elif ap == "pm" and h == 12: h = 12
        elif ap == "pm": h += 12
    elif not (0 <= h <= 23):
        return None
    return h * 60 + minute

def display(mins, use24):
    t = max(0, min(mins, 24*60-1))
    h24, m = divmod(t, 60)
    if use24: return f"{h24:02d}:{m:02d}"
    h12 = 12 if h24 % 12 == 0 else h24 % 12
    ap = "AM" if h24 < 12 else "PM"
    return f"{h12}:{m:02d} {ap}"

def window_minutes(start, end):
    if start == end: return 0
    return end - start if end > start else 24*60 - start + end

assert parse_flexible("6:29 pm") == 18*60+29
assert parse_flexible("6:29PM") == 18*60+29
assert parse_flexible("18:29") == 18*60+29
assert parse_flexible("6:29 AM") == 6*60+29
assert parse_flexible("6:29 a.m.") == 6*60+29
assert parse_flexible("12:00 am") == 0
assert parse_flexible("12:00 pm") == 12*60
assert parse_flexible("00:30") == 30
assert parse_flexible("05:00") == 5*60
assert parse_flexible("not a time") is None
assert parse_flexible("25:00") is None

assert display(6*60+29, False) == "6:29 AM"
assert display(17*60, False) == "5:00 PM"
assert display(5*60, False) == "5:00 AM"
assert display(8*60, False) == "8:00 AM"
assert display(0, False) == "12:00 AM"
assert display(12*60, False) == "12:00 PM"
assert display(6*60+29, True) == "06:29"
assert display(5*60, True) == "05:00"

# 6:29 AM → 5:00 AM next day
assert window_minutes(6*60+29, 5*60) == 22*60+31
assert window_minutes(6*60+29, 5*60) > 12*60
assert window_minutes(30, 5*60) == 4*60+30  # default 00:30–05:00
assert window_minutes(22*60, 5*60) == 7*60
print("time format tests passed")
