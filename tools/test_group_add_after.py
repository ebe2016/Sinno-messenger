"""Mirror of GroupAddAfterReply.kt decision rules (shouldAttempt, resultOf, transient, skip groups)."""

ADDED = "ADDED"
ALREADY_MEMBER = "ALREADY_MEMBER"
INVITED = "INVITED"
FAILED_OR_NOT_ADDED = "FAILED_OR_NOT_ADDED"
COOLDOWN_MS = 4 * 60 * 60 * 1000

def should_attempt(record, now, cooldown_ms=COOLDOWN_MS):
    if record is None:
        return True
    result, at = record["result"], record["at"]
    if result in (ADDED, ALREADY_MEMBER, INVITED):
        return False
    return now - at >= cooldown_ms

def result_of(outcome):
    if outcome == "added":
        return ADDED
    if outcome == "already in group":
        return ALREADY_MEMBER
    if outcome == "invite sent":
        return INVITED
    return FAILED_OR_NOT_ADDED

def is_transient(outcome, detail):
    d = f"{outcome} {detail}".lower()
    return outcome == "stopped" or any(w in d for w in (
        "screen is off", "sleep", "quiet", "already running", "accessibility", "info mode"))

def sender_id(number, name):
    digits = "".join(c for c in (number or "") if c.isdigit())
    return (digits or name.strip()).lower()

# no record → run
assert should_attempt(None, 1000) is True
# already added or member → skip even after a long time
assert should_attempt({"result": ADDED, "at": 0}, 10**12) is False
assert should_attempt({"result": ALREADY_MEMBER, "at": 0}, 10**12) is False
assert should_attempt({"result": INVITED, "at": 0}, 10**12) is False
# failed, still inside the cooldown → skip
assert should_attempt({"result": FAILED_OR_NOT_ADDED, "at": 1_000}, 1_000 + COOLDOWN_MS - 1) is False
# failed, cooldown elapsed → run again
assert should_attempt({"result": FAILED_OR_NOT_ADDED, "at": 1_000}, 1_000 + COOLDOWN_MS) is True

assert result_of("added") == ADDED
assert result_of("already in group") == ALREADY_MEMBER
assert result_of("not in group") == FAILED_OR_NOT_ADDED
assert result_of("invite sent") == INVITED
assert result_of("failed") == FAILED_OR_NOT_ADDED

assert is_transient("stopped", "Sleeping until 07:00")
assert is_transient("failed", "failed: the screen is off")
assert is_transient("failed", "failed: a group check is already running")
assert is_transient("failed", "failed: turn on SINNO accessibility first")
assert not is_transient("failed", "failed: tap chat header – header not found")
assert not is_transient("added", "")
assert not is_transient("already in group", "SINNOVATE INSTITUTE GROUP 2")

# group chats are never queued (caller skips isGroup); ids are stable by number
assert sender_id("+255 712 345 678", "Asha") == "255712345678"
assert sender_id(None, "Asha Mw") == "asha mw"

# Kotlin sources still agree with these constants
import pathlib
src = (pathlib.Path(__file__).resolve().parent.parent /
       "app/src/main/java/tz/sinnovate/messenger/GroupAddAfterReply.kt").read_text()
assert 'const val ADDED = "ADDED"' in src
assert 'const val ALREADY_MEMBER = "ALREADY_MEMBER"' in src
assert 'const val INVITED = "INVITED"' in src
assert 'const val FAILED_OR_NOT_ADDED = "FAILED_OR_NOT_ADDED"' in src
assert "const val COOLDOWN_MS = 4L * 60 * 60 * 1000" in src
assert "if (isGroup) {" in src and "skipped – group chat" in src
print("group add after auto-reply tests passed")
