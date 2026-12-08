"""A052: 'General settings' in the profile menu opens the full App settings screen, not the Profile steps list."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

F = R("FloatingBubble.kt"); S = R("SettingsActivity.kt"); RS = R("ReplyStatus.kt")
menu = F.split('box.addView(menuItem("⚙  General settings"')[1].split('box.addView(menuHeading("Tools"))')[0]
ok("SettingsActivity.openAppSettings(host)" in menu, "General settings opens App settings")
ok("openProfile" not in menu, "General settings no longer opens the Profile steps list")
ok("fun openAppSettings(" in S and 'i.putExtra(EXTRA_FILTER, "")' in S, "openAppSettings clears the filter (full App settings)")
# profile menu still opens the profile menu / Profile setup deliberately
ok("openProfileMenu()" in F and 'ProfileActivity.open(host, "profile")' in F, "profile icon still opens the profile menu / setup")
# tab settings footer and the Profile footer's App settings button
ok('"All settings in Profile  →"' not in S, "tab settings footer no longer says All settings in Profile")
ok(S.count("openAppSettings(this)") == 2, "both footer buttons open App settings")
# status badge sleep/quiet
ok('SettingsActivity.openAppSettings(ctx, "sleep")' in RS and 'SettingsActivity.openAppSettings(ctx, "quiet")' in RS, "sleep / quiet badge opens App settings")
# back returns to the previous filtered screen
ok("filterStack" in S and "onBack = { onBackPressed() }" in S, "Back walks back through replaced screens")
build = S.split("private fun build()")[1][:400]
ok("filterArg = intent" not in build, "build() no longer resets the filter from the launch intent")
print("OK")
