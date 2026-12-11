#!/usr/bin/env python3
"""
File: tools/test_float_buttons_a073.py
Purpose: Checks the A073 extra floating buttons without a phone.
What it does: Mirrors the pure rules in FloatButtons.kt (unsaved-number check, area tags of the screen, which buttons
              show, "hide in this area", send mode, where each position puts a button) and checks the numbers and
              lists in the Kotlin source match; then checks the wiring: the overlay is synced on every tick and hidden
              with the icon, a long press on the main icon opens the menu, the per-button send mode reaches the reply,
              the settings screen is declared and opened from Settings / Actions / the small card, the help texts
              exist, and the main icon's tap is unchanged.
Run: python3 tools/test_float_buttons_a073.py
Created: 2026-12-11 (A073)
"""
import os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app/src/main/java/tz/sinnovate/messenger")
def rd(n): return open(os.path.join(SRC, n), encoding="utf-8").read()

FB = rd("FloatButtons.kt")
OV = rd("FloatButtonsOverlay.kt")
ACT = rd("FloatButtonsActivity.kt")
BUB = rd("FloatingBubble.kt")
PREFS = rd("Prefs.kt")
HELP = rd("HelpTexts.kt")
SETT = rd("SettingsActivity.kt")
MAN = open(os.path.join(ROOT, "app/src/main/AndroidManifest.xml"), encoding="utf-8").read()

fails = []
def ok(c, m):
    if not c: fails.append(m)

# ---------------- mirrored rules ----------------
AREAS = ["chat_one", "chat_group", "wa_list", "other", "home", "new_number", "waiting"]
ok(re.search(r"const val MAX = 6\b", FB), "MAX must be 6")
ok('val AREAS = listOf(AR_CHAT_ONE, AR_CHAT_GROUP, AR_WA_LIST, AR_OTHER, AR_HOME, AR_NEW_NUMBER, AR_WAITING)' in FB, "area list")
for a in AREAS:
    ok(f'"{a}"' in FB, "area id " + a)
ok('val POSITIONS = listOf(P_MFB, P_FREE, P_LEFT, P_RIGHT, P_TOP, P_BOTTOM)' in FB, "positions: attached, free, left, right, top, bottom")
ok('val SIDES = listOf(SIDE_ABOVE, SIDE_BELOW, SIDE_LEFT, SIDE_RIGHT)' in FB, "four sides of the main button")
ok('val SEND_MODES = listOf(S_APP, S_WRITE, S_SEND)' in FB, "three send modes")

def looks_unsaved(t):
    t = t.strip()
    if not t or any(ch.isalpha() for ch in t): return False
    digits = sum(ch.isdigit() for ch in t)
    return digits >= 7 and all(ch.isdigit() or ch in "+-()  ‪‬" for ch in t)

ok(looks_unsaved("+255 712 345 678"), "international number is unsaved")
ok(looks_unsaved("0712345678"), "local number is unsaved")
ok(looks_unsaved("‪+86 180 3419 9244‬"), "WhatsApp's wrapped number is unsaved")
ok(not looks_unsaved("Claire"), "a name is saved")
ok(not looks_unsaved("Mama 0712345678"), "name with number is saved")
ok(not looks_unsaved("12345"), "short code is not a phone number")

def screen_tags(fg, chat_open, group, title, waiting):
    if fg == "wa":
        if not chat_open: return {"wa_list"}
        if group: return {"chat_group"}
        s = {"chat_one"}
        if title is not None and looks_unsaved(title): s.add("new_number")
        if waiting: s.add("waiting")
        return s
    if fg == "home": return {"home"}
    if fg == "other": return {"other"}
    return set()

ok(screen_tags("wa", False, False, None, False) == {"wa_list"}, "chat list")
ok(screen_tags("wa", True, True, "Team", True) == {"chat_group"}, "group chat (never waiting / new number)")
ok(screen_tags("wa", True, False, "+255712345678", True) == {"chat_one", "new_number", "waiting"}, "1:1 unsaved and waiting")
ok(screen_tags("", True, False, "x", False) == set(), "SINNOGRAM / unknown: nothing")
ok(screen_tags("home", False, False, None, False) == {"home"}, "home screen")

def visible(on, areas, tags): return on and any(a in tags for a in areas)
ok(visible(True, {"chat_one"}, {"chat_one", "waiting"}), "1:1 button shows in a waiting 1:1 chat")
ok(not visible(True, {"waiting"}, {"chat_one"}), "waiting-only button hides in an answered chat")
ok(not visible(False, {"chat_one"}, {"chat_one"}), "off button never shows")

def hide_here(areas, tags): return {a for a in areas if a not in tags}
ok(hide_here({"chat_one", "wa_list"}, {"chat_one", "new_number"}) == {"wa_list"}, "hide here keeps other areas")
ok(hide_here({"waiting"}, {"chat_one", "waiting"}) == set(), "hide here can empty the list (then the button is turned off)")
ok("if (left.isEmpty())" in BUB and "b.copy(on = false)" in BUB, "an emptied button is turned off, not saved without areas")

def main_area(tags):
    for a in ["chat_one", "chat_group", "wa_list", "home", "other"]:
        if a in tags: return a
    return None
ok(main_area({"chat_one", "new_number", "waiting"}) == "chat_one", "new button here in a 1:1 chat = one-to-one chats")
ok('fun mainArea(tags: Set<String>): String? = listOf(AR_CHAT_ONE, AR_CHAT_GROUP,\n        AR_WA_LIST, AR_HOME, AR_OTHER)' in FB, "mainArea order matches")

def press_send(mode, app_auto): return False if mode == "write" else True if mode == "send" else app_auto
ok(press_send("app", True) and not press_send("app", False), "follow SINNOGRAM's setting")
ok(not press_send("write", True) and press_send("send", False), "button's own mode wins")

def centred(slot): return 0 if slot == 0 else ((slot + 1) // 2 if slot % 2 == 1 else -(slot // 2))
ok([centred(i) for i in range(5)] == [0, 1, -1, 2, -2], "top / bottom rows grow from the centre")

def place(pos, side, slot, fx, fy, g):
    W, H, size, gap, top, bottom, mx, my, ms = g
    step = size + gap
    if pos == "free":
        x = W - size - gap * 2 if fx < 0 else fx
        y = H // 2 + slot * step if fy < 0 else fy
    elif pos == "left": x, y = gap, H * 35 // 100 + slot * step
    elif pos == "right": x, y = W - size - gap, H * 35 // 100 + slot * step
    elif pos == "top": x, y = W // 2 - size // 2 + centred(slot) * step, top
    elif pos == "bottom": x, y = W // 2 - size // 2 + centred(slot) * step, H - bottom - size
    else:
        cx = mx + (ms - size) // 2; cy = my + (ms - size) // 2; n = slot + 1
        if side == "below": x, y = cx, my + ms + gap + slot * step
        elif side == "left": x, y = mx - n * step, cy
        elif side == "right": x, y = mx + ms + gap + slot * step, cy
        else: x, y = cx, my - n * step
    return (min(max(x, 0), max(0, W - size)), min(max(y, 0), max(0, H - size)))

G = (1080, 2340, 156, 18, 288, 420, 1020, 900, 168)
ok(place("mfb", "above", 0, -1, -1, G)[1] == 900 - 174, "first button sits just above the main button")
ok(place("mfb", "above", 1, -1, -1, G)[1] == 900 - 2 * 174, "second one above that")
ok(place("mfb", "left", 0, -1, -1, G)[0] == 1020 - 174, "left of the main button")
ok(place("mfb", "right", 0, -1, -1, G)[0] == 1080 - 156, "right of a main button at the edge is kept on screen")
ok(place("left", "", 2, -1, -1, G) == (18, 2340 * 35 // 100 + 2 * 174), "left edge stacks down")
ok(place("bottom", "", 0, -1, -1, G) == (1080 // 2 - 78, 2340 - 420 - 156), "bottom row above the message box")
ok(place("free", "", 0, 300, 400, G) == (300, 400), "free button stays where dropped")
ok(place("free", "", 0, 5000, 9000, G) == (1080 - 156, 2340 - 156), "a saved spot off the screen is pulled back on")
for frag in ["P_LEFT -> Pair(g.gap, (g.screenH * 35 / 100) + slot * step)",
             "P_BOTTOM -> Pair(g.screenW / 2 - g.size / 2 + centred(slot) * step, g.screenH - g.bottom - g.size)",
             "SIDE_LEFT -> Pair(g.mfbX - n * step, cy)",
             "else -> Pair(cx, g.mfbY - n * step)",
             "fun centred(slot: Int): Int = if (slot == 0) 0 else if (slot % 2 == 1) (slot + 1) / 2 else -(slot / 2)"]:
    ok(frag in FB, "place() matches: " + frag[:40])

# ---------------- storage ----------------
ok('get() = str("fb_buttons", "[]")' in PREFS and 'set(v) = put("fb_buttons", v)' in PREFS, "one Prefs key fb_buttons")
ok(".take(MAX)" in FB and "if (canAdd(list.size)) list + b else list" in FB, "never more than 6 stored")
ok('b.action == A_TEXT && b.arg.isBlank() -> "Write the text this button sends"' in FB, "saved text must not be empty")
ok("b.areas.none { it in AREAS }" in FB, "at least one area")

# ---------------- wiring ----------------
ok("syncExtras()\n        if (prefs.bubbleLockScreen)" in BUB, "extras synced on every tick")
ok("if (!embedded) extras.hideAll()" in BUB, "extras hide with the icon")
ok("panelView == null && !App.inForeground() && !prefs.locked && !InfoMode.on" in BUB,
   "extras hidden over the panel, SINNOGRAM, while locked and in Info mode")
ok("isUp && !moved && ev.eventTime - downAt > BubbleTap.LONG_PRESS_MS && !embedded" in BUB and "mfbMenu(lp.x, lp.y)" in BUB,
   "long press on the main icon opens the floating-buttons menu")
ok("rel == BubbleTap.Release.TAP -> onIconTap()" in BUB, "main icon tap unchanged")
ok("extras.mfbMoved(lp.x, lp.y)" in BUB, "attached buttons follow the main icon")
ok("val autoSend = sendOverride ?: prefs.autoSendScreen" in BUB and "a11y.fillAndSend(text, autoSend, quote = answering)" in BUB,
   "per-button send mode reaches the reply")
ok("FloatButtons.A_COURSE -> withOpenChat { screenReply(courseOnly = true, sendOverride = press, notify = true) }" in BUB, "course button")
ok("if (a11y.isLikelyGroupChat()) return toast(\"Customer buttons are for one-to-one chats\")" in BUB, "customer buttons only 1:1")
ok("main.postDelayed(long, 500L)" in OV and "if (b.pos == FloatButtons.P_FREE) dragging = b.id" in OV,
   "extra button: long press 500 ms, drag only when floating on its own")
ok("FLAG_WATCH_OUTSIDE_TOUCH" in OV and "10_000L" in OV, "menus close on outside touch or after 10 s")
ok('android:name=".FloatButtonsActivity"' in MAN and 'android:exported="false"' in MAN.split('.FloatButtonsActivity"')[1][:80],
   "settings screen declared, not exported")
ok("android.intent.category.HOME" in MAN, "home-screen app can be found (package visibility)")
ok("FloatButtonsActivity.open(this)" in SETT, "Settings → Floating icon opens it")
ok('menuItem("Floating buttons", "fb_settings"' in BUB and 'pill("⚙  Floating buttons"' in BUB, "Actions menu and small card open it")
for k in ["fb_settings", "fb_intro", "fb_main", "fb_item", "fb_on", "fb_edit", "fb_order", "fb_delete", "fb_new",
          "fb_action", "fb_send", "fb_look", "fb_areas", "fb_place", "fb_save"]:
    ok(f'"{k}" to "' in HELP, "help text " + k)
for f, s in [("FloatButtons.kt", FB), ("FloatButtonsOverlay.kt", OV), ("FloatButtonsActivity.kt", ACT)]:
    ok(s.startswith("/*") and "Purpose:" in s[:400] and "Created: 2026-12-11 (A073)" in s[:3000], f + " header comment")

if fails:
    print("FAIL")
    for m in fails: print(" -", m)
    sys.exit(1)
print("float buttons a073 ok")
