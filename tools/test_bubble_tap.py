# Mirrors BubbleTap.kt (A024). The constants are read from the Kotlin file so they cannot drift.
import math
import re
import pathlib

SRC = (pathlib.Path(__file__).resolve().parent.parent /
       "app/src/main/java/tz/sinnovate/messenger/BubbleTap.kt").read_text()

def const(name, cast):
    m = re.search(r"const val %s\s*=\s*([0-9.]+)[Lf]?" % name, SRC)
    assert m, name
    return cast(m.group(1))

TAP_MAX_MS = const("TAP_MAX_MS", int)
LONG_PRESS_MS = const("LONG_PRESS_MS", int)
JITTER = const("JITTER_SLOP_FACTOR", float)

def slop_px(system_slop, six_dp):
    return max(system_slop, six_dp)

def starts_drag(dx, dy, held, slop):
    if abs(dx) <= slop and abs(dy) <= slop:
        return False
    dist = math.hypot(dx, dy)
    quick = held <= TAP_MAX_MS and dist <= slop * JITTER
    return not quick

def on_release(drag_started, is_up, held):
    if not is_up:
        return "IGNORE"
    if drag_started:
        return "DRAG_END"
    if held <= LONG_PRESS_MS:
        return "TAP"
    return "IGNORE"

def simulate(points, slop):
    """points = [(t_ms, dx, dy)] after DOWN at t=0; last point is the release (UP)."""
    drag = False
    for t, dx, dy in points[:-1]:
        if not drag and starts_drag(dx, dy, t, slop):
            drag = True
    t, _, _ = points[-1]
    return on_release(drag, True, t)

def main():
    assert TAP_MAX_MS == 300 and LONG_PRESS_MS == 500 and JITTER == 2.5
    slop = slop_px(8, 6)
    assert slop == 8 and slop_px(4, 6) == 6
    # plain tap
    assert simulate([(40, 0, 0), (90, 1, 1)], slop) == "TAP"
    # slow deliberate tap (400 ms, no movement) is still a tap
    assert simulate([(400, 1, 0)], slop) == "TAP"
    # long press with no movement is NOT a tap
    assert simulate([(900, 0, 0)], slop) == "IGNORE"
    assert simulate([(600, 3, 2)], slop) == "IGNORE"
    # shaky tap: past slop but under 300 ms and within 2.5 x slop
    assert simulate([(120, 12, 5), (180, 10, 4)], slop) == "TAP"
    # slow drift past slop (held > 300 ms) is a drag, so not a tap
    assert simulate([(350, 12, 0), (400, 12, 0)], slop) == "DRAG_END"
    # fast flick far away is a drag
    assert simulate([(80, 60, 0), (120, 90, 0)], slop) == "DRAG_END"
    # drag out and back to the start is still a drag (never opens the app)
    assert simulate([(200, 80, 0), (400, 0, 0), (450, 0, 0)], slop) == "DRAG_END"
    # CANCEL never opens the app
    assert on_release(False, False, 50) == "IGNORE"
    print("bubble tap tests passed")

if __name__ == "__main__":
    main()
