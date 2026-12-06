# Mirrors BubbleTap.isTap / slopPx in the app (A023). Keep in sync with BubbleTap.kt.
TAP_MAX_MS = 300

def is_tap(moved_beyond_slop, duration_ms, distance_px, slop_px):
    if not moved_beyond_slop:
        return True
    if duration_ms <= TAP_MAX_MS and distance_px <= slop_px * 2.5:
        return True
    return False

def slop_px(system_slop, six_dp):
    return max(system_slop, six_dp)

def main():
    slop = slop_px(8, 6)
    assert slop == 8
    assert slop_px(4, 6) == 6
    # still finger, no movement — tap even if slightly longer than 300 ms
    assert is_tap(False, 80, 0, slop)
    assert is_tap(False, 400, 2, slop)
    # short jitter just over slop, under 300 ms — still a tap
    assert is_tap(True, 180, slop * 2, slop)
    # clear drag
    assert not is_tap(True, 500, slop * 5, slop)
    assert not is_tap(True, 400, slop * 3, slop)
    print("bubble tap tests passed")

if __name__ == "__main__":
    main()
