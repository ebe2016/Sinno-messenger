"""A034: Settings dropdowns, View (List / Cards / Steps), Sort, Show only unattended, ✔ Done / ✖ Not now. Static test."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
def rd(n): return (SRC / n).read_text()
SA, SV, UK, PR, HT = rd("SettingsActivity.kt"), rd("SettingsViews.kt"), rd("UiKit.kt"), rd("Prefs.kt"), rd("HelpTexts.kt")
GR = (ROOT / "app/build.gradle.kts").read_text()
IDS = (ROOT / "app/src/main/res/values/ids.xml").read_text()

fail = []
def ok(c, m):
    if not c: fail.append(m)

# ---- mirror of SettingsViews.order / badge / position ----
def order(keys, state, sort, mine=()):
    if sort == "unattended":
        return [k for k in keys if state(k) != "done"] + [k for k in keys if state(k) == "done"]
    if sort == "mine":  # A042: saved order first (only keys on this screen), the rest in default order
        seen = []
        for k in mine:
            if k in keys and k not in seen: seen.append(k)
        return seen + [k for k in keys if k not in mine]
    return list(keys)
st = {"a": "done", "b": "", "c": "notnow", "d": "done", "e": ""}
ok(order(list("abcde"), lambda k: st[k], "unattended") == list("bceAD".lower()), "unattended first, done last, stable")
ok(order(list("abcde"), lambda k: st[k], "default") == list("abcde"), "default order unchanged")
ok("fun order(keys: List<String>, state: (String) -> String, sort: String, mine: List<String> = emptyList())" in SV, "order() in SettingsViews")
# A042: My order
ok(order(list("abcde"), lambda k: st[k], "mine", ["c", "x", "a"]) == list("cabde"), "my order: saved first, unknown skipped, rest default")
ok(order(list("abc"), lambda k: st[k], "mine", []) == list("abc"), "my order with nothing saved = default")
ok('"mine" to "My order"' in SV and "fun openReorder" in SV and '"settings_order"' in PR, "My order + Reorder screen + saved order")
ok("fun mergeOrder" in SV, "saving keeps other screens' order")
ok('if (total <= 0) "0 / 0" else "${index + 1} / $total"' in SV, "position label 3 / 27")
ok('"✔ Done"' in SV and '"✖ Not now"' in SV and '"• To do"' in SV, "badges")

# ---- 1. dropdowns instead of radio lists ----
ok("fun dropdown(ctx: Context, options: List<Pair<String, String>>, selected: String," in UK, "UiKit.dropdown")
ok("Spinner.MODE_DROPDOWN" in UK and "R.id.dropdown_value" in UK and "dropdown_value" in IDS, "dropdown keeps its value (no pick on layout / revert)")
ok("fun setDropdown" in UK and "contentDescription = labels.joinToString" in UK, "silent revert + searchable labels")
ok("private fun choice(" not in SA and "choice(" not in SA, "no more big radio-button choice() lists")
for key in ["default_group_dropdown", "send_mode_dropdown", "post_check_dropdown", "group_default_dropdown", "pause_ai_length"]:
    ok('InfoMode.mark(' in SA and ('"%s")' % key) in SA, "dropdown not marked: " + key)
    ok(('"%s" to' % key) in HT, "help text missing: " + key)
i = SA.find('sectionHeading(this, "Default group to add to")'); j = SA.find('sectionHeading(this, "Send mode")')
ok(0 < i < j and "UiKit.dropdown(this, opts, sel)" in SA[i:j], "Default group to add to is a dropdown")
ok("Switch Send mode to Automatic?" in SA and "Keep Manual" in SA and "UiKit.setDropdown(sendDd" in SA, "Automatic asks first and reverts on cancel")
ok("track.set(\"send\"" in SA and "prefs.autoSendScreen = sendAuto" in SA, "Send mode still saves through SectionSave")
ok('listOf("all" to "Show on all apps", "whatsapp" to "WhatsApp only")' in SA, "floating icon mode dropdown")
ok('listOf("24" to "24 hours", "0" to "Until cleared")' in SA, "keep answered dropdown")

# ---- 2/3/4. views, sort, unattended, done / not now ----
ok('"settings_view"' in PR and '"settings_sort"' in PR and '"settings_only_unattended"' in PR and '"attended_$key"' in PR, "prefs persisted")
ok("CARDS" in SV and "STEPS" in SV and "LIST" in SV, "three views")
ok("MotionEvent.ACTION_MOVE" in SV and "requestDisallowInterceptTouchEvent(true)" in SV and "dp(90)" in SV, "drag the card down")
ok("scaleX = 0.92f" in SV and "translationY = -dp(28)" in SV and ".alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)" in SV,
   "next card comes from behind: smaller and higher, then settles")
ok("translationY(h * 0.7f).alpha(0f)" in SV, "front card slides down and fades out")
ok('"◀ Previous"' in SV and '"Next ▶"' in SV and "sinno_deck_nav" in SV, "deck Previous / Next / position")
ok("wrapBody" in SV and "s.body?.visibility" in SV and 'stepKey = if (stepKey == s.key' in SV, "Steps: one open at a time, numbered")
ok('"$n. "' in SV, "step numbers")
ok("findSave" in SV and '"section_save"' in SV and "save.performClick()" in SV
   and "section_save_dirty" in SV, "Done runs each dirty Save using the dirty tag, not isEnabled")
ok("Show only unattended" in SV and "prefs.settingsOnlyUnattended" in SV, "only unattended toggle")
ok("SettingsQuery.matches(q, SettingsQuery.haystack(s.card" in SV and "searching ||" in SV, "search works in every view")
ok("viewsUi.attach(c, empty)" in SA and "viewsUi.update(searchQuery)" in SA and "views?.let { it.update(q); return }" in SA, "wired into SettingsActivity")
ok("revealSection" in SA and "(act as? SettingsActivity)?.revealSection(tag)" in UK, "scrollToSection brings hidden sections forward")
for key in ["settings_view", "settings_sort", "settings_only_unattended", "section_done", "deck_nav"]:
    ok(('"%s" to' % key) in HT, "help text missing: " + key)
ok(int(re.search(r"versionCode = (\d+)", GR).group(1)) >= 34, "version at least A034")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_settings_views.py")
