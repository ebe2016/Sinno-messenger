#!/usr/bin/env python3
"""A063 – redesign phase 1, step 1: the navigation shell (Home · Inbox · ＋ Actions).
Mirrors NavShell.kt and checks the wiring in FloatingBubble / MainActivity / Prefs / TabSettings.
Run: python3 tools/test_nav_a063.py"""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

NS, FB, MA, PR, TS, HT = R("NavShell.kt"), R("FloatingBubble.kt"), R("MainActivity.kt"), R("Prefs.kt"), R("TabSettings.kt"), R("HelpTexts.kt")

# ---- model ----
def show_bar(embedded, mode): return embedded or mode == "full"
def item_for(tab): return "home" if tab == "home" else "inbox" if tab in ("officer", "waiting") else "actions"
def tab_for(item, last): return "home" if item == "home" else ("officer" if last == "officer" else "waiting") if item == "inbox" else "quick"
def tab_without_bar(tab): return "quick" if tab in (None, "home") else tab
def back_target(tab, bar): return "home" if bar and tab != "home" else None
def waiting_line(n): return "Nobody is waiting for a reply" if n == 0 else "1 conversation needs a reply" if n == 1 else "%d conversations need a reply" % n
def badge(n): return "" if n <= 0 else "99+" if n > 99 else str(n)

ok(show_bar(True, "float") and show_bar(False, "full") and not show_bar(False, "float") and not show_bar(False, "half"),
   "bar on the app screen and the full-height panel only (compact card / half screen keep their chips)")
ok([item_for(t) for t in ("home", "quick", "officer", "waiting", "", None)] == ["home", "actions", "inbox", "inbox", "actions", "actions"],
   "every stored tab maps to one bar button (old values unchanged)")
ok(tab_for("home", None) == "home" and tab_for("actions", "officer") == "quick", "Home and Actions targets")
ok(tab_for("inbox", None) == "waiting" and tab_for("inbox", "officer") == "officer" and tab_for("inbox", "waiting") == "waiting",
   "Inbox reopens the list used last (Waiting first time)")
ok(tab_without_bar("home") == "quick" and tab_without_bar("officer") == "officer", "without the bar Home shows Quick actions")
ok(back_target("waiting", True) == "home" and back_target("quick", True) == "home" and back_target("home", True) is None
   and back_target("waiting", False) is None, "system Back: Inbox / Actions → Home, Home → leave the app")
ok(waiting_line(0).startswith("Nobody") and waiting_line(1) == "1 conversation needs a reply" and waiting_line(5) == "5 conversations need a reply",
   "Home waiting line")
ok(badge(0) == "" and badge(7) == "7" and badge(150) == "99+", "Inbox count badge")

# ---- source mirrors ----
ok('fun showBar(embedded: Boolean, mode: String): Boolean = embedded || mode == "full"' in NS, "NavShell.showBar matches")
ok("TAB_OFFICER, TAB_WAITING, TAB_HANDLED -> INBOX" in NS and "if (lastInbox == TAB_OFFICER || lastInbox == TAB_HANDLED) lastInbox else TAB_WAITING" in NS, "NavShell.itemFor / tabFor match (A064: + Handled)")
ok("if (barShown && tab != TAB_HOME) TAB_HOME else null" in NS, "NavShell.backTarget matches")
ok("val BAR = listOf(HOME, ACTIONS, INBOX)" in NS and "Posts" not in NS.split("val BAR")[1].split("\n")[0], "bar has Home and Inbox with Actions centred (Posts / Audience are later phases)")

# ---- wiring ----
ok("barShown = NavShell.showBar(embedded, m)" in FB and "root.addView(bar," in FB, "bar pinned under the scrolling body")
ok("ins.systemWindowInsetBottom" in FB, "bar stays above Android's navigation buttons")
ok("minHeight = dp(52)" in FB and "contentDescription = NavShell.label(item)" in FB, "bar buttons: ≥48 dp and spoken names (TalkBack)")
ok("if (tabNow == NavShell.TAB_HOME) { renderHome(b)" in FB, "Home page rendered for the home tab")
ok(".filter { (id, _) -> NavShell.itemFor(id) == NavShell.itemFor(tabNow) }" in FB, "Inbox shows Officer + Waiting chips; Actions shows Quick actions")
home = FB.split("private fun renderHome")[1].split("private fun goTab")[0]
for k in ("store.waitingUnanswered()", "store.officerList()", "AutoReplyLog.statusLine", "Photo could not be read", "AiAlerts.count", "stopInviting()", "Stats.day(ctx, 0)"):
    ok(k in home, "Home reuses existing data: " + k)
ok("prefs.inboxTab = id" in FB and "fun setTab(id: String)" in FB, "Officer / Waiting remembered for Inbox")
ok("home?.navBack() == true" in MA and "InfoMode.consumeBack()" in MA, "MainActivity Back goes through the shell")
ok('str("panel_tab", "home")' in PR and 'str("inbox_tab", "waiting")' in PR, "new installs open on Home; stored tabs kept; inbox_tab added")
ok('if (tab.isNullOrBlank() || tab == "home") FILTER_QUICK else' in TS and '"home" -> "tab_home"' in TS, "Home gear opens Quick actions settings; Info intro for Home")
for k in ("tab_home", "nav_bar", "nav_home", "nav_inbox", "nav_actions", "home_auto", "home_waiting", "home_officer", "home_alerts", "home_results"):
    ok(HT.count('"%s" to' % k) == 2, "help + title for " + k)
# group rule untouched
ok("it.take(1)" in R("GroupCheck.kt"), "one-group-per-person rule untouched")
nav = FB.split("private fun navTap")[1].split("private fun renderHome")[0]
ok(nav.index("showQuickActionsSheet()") < nav.index("val target = NavShell.tabFor"),
   "centre Actions opens a sheet without changing the selected tab")
ok('bottomPx = bar.height' in nav and 'if (sheetKind != null) { closeSheet(); return true }' in nav,
   "Actions sheet sits above the bar and Back dismisses it first")
ok('if (id in NavShell.INBOX_TABS) prefs.inboxTab = id' in FB,
   "Inbox remembers all three lists including Handled")
sys.exit(1 if FAILED else 0)
