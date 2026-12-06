"""Mirror of GroupGuard.kt: group detection and the hard auto-send rule."""
import pathlib, re, sys

# --- detection ---
def is_group_jid(raw):
    if not raw: return False
    s = raw.lower()
    return s.endswith("@g.us") or "@g.us" in s or ("g.us" in s and "@" in s)

def is_direct_jid(raw):
    if not raw: return False
    s = raw.lower()
    return s.endswith("@s.whatsapp.net") or "@s.whatsapp.net" in s

def looks_like_phone(title):
    return bool(re.match(r"^\+?\d[\d\s\-()]{6,}$", title.strip()))

def looks_like_group_title(title):
    n = title.lower()
    if any(w in n for w in ("group", "kikundi", "vikundi", "committee", "family", "familia", "class", "team")):
        return True
    words = [w for w in title.strip().split() if w]
    return len(words) >= 4 and not looks_like_phone(title)

def looks_like_direct_title(title):
    if looks_like_phone(title): return True
    if looks_like_group_title(title): return False
    words = [w for w in title.strip().split() if w]
    return 0 < len(words) <= 3

def prefixed_sender(line):
    m = re.match(r"^([A-Za-z][A-Za-z0-9 .'\-]{0,40}):\s+\S", line.strip())
    if not m: return None
    name = m.group(1).strip()
    if name.lower() in ("http", "https", "tel"): return None
    return name

def norm(s):
    return re.sub(r"\s+", " ", s.strip().lower())

def title_matches(title, sender):
    t, s = norm(title), norm(sender)
    return bool(t and s and (t == s or t in s or s in t))

def distinct_others(senders, self_name):
    self = norm(self_name) if self_name else ""
    out, seen = [], set()
    for x in senders:
        n = norm(x)
        if n and n != self and n not in seen:
            seen.add(n); out.append(n)
    return out

def looks_like_group(s):
    if s.get("storedGroup") or s.get("a11yGroup"): return True
    if s.get("isGroupConversation") is True: return True
    if s.get("conversationTitle"): return True
    if is_group_jid(s.get("shortcutId")) or is_group_jid(s.get("sbnTag")): return True
    others = distinct_others(s.get("senders") or [], s.get("selfName"))
    if len(others) >= 2: return True
    display = s.get("conversationTitle") or s.get("notificationTitle")
    prefixed = [prefixed_sender(t) for t in (s.get("textLines") or [])]
    names = []
    for n in others + [p for p in prefixed if p]:
        nn = norm(n)
        if nn and nn not in names: names.append(nn)
    if display and names and not any(title_matches(display, n) for n in names):
        return True
    if display and looks_like_group_title(display): return True
    if is_direct_jid(s.get("shortcutId")) or is_direct_jid(s.get("sbnTag")): return False
    if s.get("isGroupConversation") is False: return False
    if display and looks_like_direct_title(display) and len(names) <= 1: return False
    if not display and not names and s.get("isGroupConversation") is None and not s.get("shortcutId") and not s.get("sbnTag"):
        return False
    return (not display) or (not looks_like_direct_title(display))

def can_auto_send(is_group, groups_on, approval_required, allow_listed, approved_by_tap):
    if not is_group: return True
    if approved_by_tap: return True
    if not groups_on: return False
    if not approval_required: return True
    return allow_listed

def skip_group_reason(is_group, groups_on, approval_required, allow_listed):
    if not is_group: return None
    if not groups_on: return "group chat (groups are off)"
    if approval_required and not allow_listed: return "Group – needs approval"
    return None

# detection cases
assert looks_like_group({"isGroupConversation": True, "notificationTitle": "Asha"})
assert looks_like_group({"conversationTitle": "Parents", "notificationTitle": "Ali"})
assert looks_like_group({"sbnTag": "120363@g.us", "notificationTitle": "Asha"})
assert looks_like_group({"shortcutId": "foo@g.us"})
assert looks_like_group({"senders": ["Ali", "Fatma"], "selfName": "Me", "notificationTitle": "Chat"})
assert looks_like_group({"storedGroup": True, "notificationTitle": "Asha"})
assert looks_like_group({"a11yGroup": True})
assert looks_like_group({"notificationTitle": "PFC NA AC MBWENI SDA", "senders": ["John"], "selfName": "Me"})
assert looks_like_group({"notificationTitle": "Parents Committee", "textLines": ["Ali: hello"]})
assert looks_like_group({"notificationTitle": "The Monday study group"})
# 1:1
assert not looks_like_group({"isGroupConversation": False, "notificationTitle": "Asha", "senders": ["Asha"]})
assert not looks_like_group({"notificationTitle": "Asha Mwani", "senders": ["Asha Mwani"], "isGroupConversation": False})
assert not looks_like_group({"notificationTitle": "+255 712 345 678"})
assert not looks_like_group({"sbnTag": "255712345678@s.whatsapp.net", "notificationTitle": "Asha"})
assert not looks_like_group({"notificationTitle": "John", "senders": ["John"]})
# prefix helper
assert prefixed_sender("Ali: hello") == "Ali"
assert prefixed_sender("https://wa.me/x") is None

# send guard
assert can_auto_send(False, False, True, False, False) is True
assert can_auto_send(True, True, True, False, False) is False
assert can_auto_send(True, True, True, False, True) is True   # Approve & send
assert can_auto_send(True, True, True, True, False) is True  # allow-listed
assert can_auto_send(True, False, True, True, False) is False  # groups switch off
assert can_auto_send(True, True, False, False, False) is True  # approval off, groups on
assert can_auto_send(True, False, False, False, False) is False  # approval off, groups off
assert can_auto_send(True, False, False, False, True) is True  # tap still allowed

assert skip_group_reason(True, True, True, False) == "Group – needs approval"
assert skip_group_reason(True, False, True, False) == "group chat (groups are off)"
assert skip_group_reason(True, True, False, False) is None
assert skip_group_reason(False, True, True, False) is None

src = (pathlib.Path(__file__).resolve().parent.parent /
       "app/src/main/java/tz/sinnovate/messenger/GroupGuard.kt").read_text()
for needle in ('const val NEEDS_APPROVAL = "Group – needs approval"',
               'const val BLOCKED = "blocked group auto-reply"',
               "fun canAutoSend", "fun looksLikeGroup", "When the evidence is unclear"):
    assert needle in src, needle
print("group guard tests passed")
