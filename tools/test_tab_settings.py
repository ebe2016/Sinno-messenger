# Checks the A026 tab → Settings section mapping in TabSettings.kt.
import re, pathlib, sys
src = (pathlib.Path(__file__).resolve().parent.parent /
       "app/src/main/java/tz/sinnovate/messenger/TabSettings.kt").read_text()

def list_of(name):
    m = re.search(r"val %s = listOf\((.*?)\)" % name, src, re.S)
    assert m, name
    return re.findall(r'"([^"]+)"', m.group(1))

waiting = list_of("WAITING_SECTIONS")
quick = list_of("QUICK_SECTIONS")
officer = list_of("OFFICER_SECTIONS")
profile = list_of("PROFILE_SECTIONS")

# Waiting gear: only the listed sections, nothing app-wide
expect_waiting = ["send", "auto_status", "timing", "chats", "quiet", "sleep", "waiting", "lists"]
assert waiting == expect_waiting, waiting
for banned in ("text", "window", "floating", "updates", "ai", "ai_jobs", "ai_provider",
               "permissions", "profile", "backup", "log", "about", "knowledge",
               "persona", "photos", "group"):
    assert banned not in waiting, banned

# Profile holds app-wide settings
for need in ("text", "window", "floating", "sleep", "quiet", "ai_jobs", "ai", "updates", "profile", "about"):
    assert need in profile, need

# Every tab has a non-empty filtered set
assert quick and officer and waiting and profile
print("tab settings mapping tests passed")
