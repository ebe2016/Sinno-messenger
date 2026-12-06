# Fails if any InfoMode.mark / menuItem help key has no HelpTexts entry (A025).
import re, pathlib, sys
root = pathlib.Path(__file__).resolve().parent.parent
src = root / "app/src/main/java/tz/sinnovate/messenger"
ht = (src / "HelpTexts.kt").read_text()
keys = set(re.findall(r'\n\s+"([a-z0-9_]+)"\s+to\s+"', ht))
# also titles map uses same quoting; that's fine (subset)
marks = set()
for p in src.glob("*.kt"):
    text = p.read_text()
    marks |= set(re.findall(r'InfoMode\.mark\([^,]+,\s*"([a-z0-9_]+)"', text))
    marks |= set(re.findall(r'menuItem\(\s*"[^"]*"\s*,\s*"([a-z0-9_]+)"', text))
missing = sorted(marks - keys)
if missing:
    print("HelpTexts missing keys:")
    for k in missing:
        print(" ", k)
    sys.exit(1)
print(f"help texts ok ({len(marks)} marked keys, {len(keys)} texts)")
