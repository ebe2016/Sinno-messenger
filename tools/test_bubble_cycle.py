# Mirrors BubbleCycle.kt (A026). Constants are read from the Kotlin file so they cannot drift.
import re
import pathlib

SRC = (pathlib.Path(__file__).resolve().parent.parent /
       "app/src/main/java/tz/sinnovate/messenger/BubbleCycle.kt").read_text()

def const(name, cast):
    m = re.search(r"const val %s\s*=\s*([0-9.]+)[Lf]?" % name, SRC)
    assert m, name
    return cast(m.group(1))

DEBOUNCE_MS = const("DEBOUNCE_MS", int)

def state(resumed, panel):
    if resumed:
        return "FULL"
    if panel:
        return "HALF"
    return "ICON"

def action_for(st):
    return {"ICON": "OPEN_FULL", "FULL": "TO_ICON", "HALF": "TO_ICON"}[st]

def on_tap(resumed, panel, launching, now, last):
    if last > 0 and now - last < DEBOUNCE_MS:
        return "NONE"
    if launching and not resumed:
        return "NONE"
    return action_for(state(resumed, panel))

def main():
    assert DEBOUNCE_MS == 300
    # real-state decision (not a counter)
    assert state(False, False) == "ICON"
    assert state(True, False) == "FULL"
    assert state(True, True) == "FULL"          # activity in front wins, even if a panel also exists
    assert state(False, True) == "HALF"
    # A037: icon → full, full → icon (half screen has its own title-bar button)
    assert action_for("ICON") == "OPEN_FULL"
    assert action_for("FULL") == "TO_ICON"
    assert action_for("HALF") == "TO_ICON"
    assert on_tap(False, False, False, 1000, 0) == "OPEN_FULL"
    assert on_tap(True, False, False, 1000, 0) == "TO_ICON"
    assert on_tap(False, True, False, 1000, 0) == "TO_ICON"
    # Back or Home: activity no longer resumed, panel not shown → icon (open full), not half
    assert on_tap(False, False, False, 5000, 1000) == "OPEN_FULL"
    # debounce
    assert on_tap(False, False, False, 1200, 1000) == "NONE"
    assert on_tap(False, False, False, 1300, 1000) == "OPEN_FULL"
    # mid-launch: ignore until the activity is actually resumed
    assert on_tap(False, False, True, 2000, 1000) == "NONE"
    assert on_tap(True, False, True, 2000, 1000) == "TO_ICON"
    print("bubble cycle tests passed")

if __name__ == "__main__":
    main()
