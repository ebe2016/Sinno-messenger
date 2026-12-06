"""Mirror of SleepSchedule todayOrTomorrow / tomorrowAt / plusHours / scheduled overlap."""
from datetime import datetime, timedelta

def at(day: datetime, hhmm: str) -> datetime:
    h, m = map(int, hhmm.split(":"))
    return day.replace(hour=h, minute=m, second=0, microsecond=0)

def today_or_tomorrow(hhmm, now):
    t = at(now, hhmm)
    return t if t > now else at(now + timedelta(days=1), hhmm)

def tomorrow_at(hhmm, now):
    return at(now + timedelta(days=1), hhmm)

def plus_hours(h, now):
    return now + timedelta(hours=h)

# 5 Dec 2026 23:00 EAT-like naive
now = datetime(2026, 12, 5, 23, 0, 0)
assert today_or_tomorrow("05:00", now) == datetime(2026, 12, 6, 5, 0)
assert today_or_tomorrow("23:30", now) == datetime(2026, 12, 5, 23, 30)
assert today_or_tomorrow("23:00", now) == datetime(2026, 12, 6, 23, 0)  # equal => tomorrow
assert tomorrow_at("08:00", now) == datetime(2026, 12, 6, 8, 0)
assert plus_hours(2, now) == datetime(2026, 12, 6, 1, 0)

# early morning: until 05:00 is still today
now2 = datetime(2026, 12, 6, 1, 12, 0)
assert today_or_tomorrow("05:00", now2) == datetime(2026, 12, 6, 5, 0)
assert tomorrow_at("08:00", now2) == datetime(2026, 12, 7, 8, 0)

print("sleep now tests passed")
