#!/usr/bin/env python3
"""Checks the A017..A999, B001..Z999 version numbering against how the apps read release tags.

Mirrors AppVersion.kt (new apps) and the old Updater.versionNumber (ver017 and older: first number in the tag).
Run: python3 tools/test_versioning.py
"""
import re

def code(tag):
    m = re.fullmatch(r"([A-Za-z])(\d{3})", tag.strip())
    if m:
        return (ord(m.group(1).upper()) - 65) * 999 + int(m.group(2))
    m = re.fullmatch(r"(?i)ver(\d+)", tag.strip())
    if m:
        return int(m.group(1))
    m = re.search(r"(\d+)", tag)
    return int(m.group(1)) if m else 0

def label(c):
    if c <= 0:
        return "A000"
    idx = min((c - 1) // 999, 25)
    return chr(65 + idx) + str(c - idx * 999).zfill(3)

def old_client(tag):          # ver017 and older: Regex("(\d+)").find(v)
    m = re.search(r"(\d+)", tag)
    return int(m.group(1)) if m else 0

assert code("A017") == 17 and code("ver017") == 17
assert code("A018") == 18 and code("A999") == 999
assert code("B001") == 1000 and code("Z999") == 25974
assert label(17) == "A017" and label(18) == "A018" and label(999) == "A999"
assert label(1000) == "B001" and label(25974) == "Z999"

# round trip and strictly increasing across the whole range
prev = 0
for i in range(17, 25975):
    t = label(i)
    assert code(t) == i, (i, t)
    assert i > prev
    prev = i

# the next release is newer than every older copy
assert code("A018") > code("ver017")
# an old (ver017 or earlier) client must see A018 .. A999 as newer than what it has installed (17)
for n in range(18, 1000):
    tag = "A%03d" % n
    assert old_client(tag) == n > old_client("ver017"), tag
# honest limit: old clients cannot rank B001 and later by tag digits alone
assert old_client("B001") == 1
print("versioning tests passed")
