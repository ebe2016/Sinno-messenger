#!/usr/bin/env python3
"""A074 – Suggest a feature. Checks the wiring (screen, Settings entry, manifest, build secrets, help texts) and mirrors
FeatureRequest.explain() / body() rules. Run: python3 tools/test_feature_request_a074.py
Created: 2026-12-12 (A074)"""
import json, pathlib, re, sys

root = pathlib.Path(__file__).resolve().parent.parent
src = root / "app/src/main/java/tz/sinnovate/messenger"
R = lambda p: (root / p).read_text()
FR, FA = (src / "FeatureRequest.kt").read_text(), (src / "FeatureRequestActivity.kt").read_text()
ST, HT, MF = (src / "SettingsActivity.kt").read_text(), (src / "HelpTexts.kt").read_text(), R("app/src/main/AndroidManifest.xml")
GR, WF = R("app/build.gradle.kts"), R(".github/workflows/build-apk.yml")
fails = []
def ok(c, m):
    if not c: fails.append(m)

# [T001] wiring
ok('android:name=".FeatureRequestActivity"' in MF, "activity in the manifest")
ok("FeatureRequestActivity.open(this)" in ST and '"suggest_feature"' in ST, "Settings → About button")
# A075 (2026-12-12): later versions keep this feature, so the version only has to be A074 or newer
import re as _re
_vc = _re.search(r"versionCode = (\d+)", GR)
ok(_vc is not None and int(_vc.group(1)) >= 74, "version A074 or newer")
ok('"FEATURE_URL"' in GR and '"FEATURE_TOKEN"' in GR and "SINNOGRAM_FEATURE_URL" in GR, "BuildConfig fields from env")
ok("secrets.SINNOGRAM_FEATURE_URL" in WF and "secrets.SINNOGRAM_FEATURE_TOKEN" in WF, "workflow passes the secrets")
ok(not re.search(r"script\.google\.com/macros/s/", FR + FA + GR), "no receiver link written in the source")
for k in ["suggest_feature", "fr_text", "fr_screenshot", "fr_contact", "fr_send", "fr_test", "fr_history"]:
    ok(HT.count('"%s" to' % k) == 2, "help text + title for " + k)

# [T002] request body keys match the receiver (doPost: token, id, text, method, version, phone, image, mime)
for k in ["token", "id", "text", "method", "version", "phone", "image", "mime"]:
    ok('put("%s"' % k in FR, "body has " + k)
ok("MAX_TEXT = 5000" in FR and "LengthFilter(FeatureRequest.MAX_TEXT)" in FA, "5000-character cap")
ok("take(30)" in FR and "take(60)" in FR, "Written by ≤30, phone ≤60 (receiver limits)")
ok("instanceFollowRedirects = false" in FR and "post = false" in FR, "Apps Script 302 followed with GET")
ok("clearDraft(ctx)" in FR and FR.index("if (r.ok)") < FR.index("clearDraft(ctx)\n"), "draft cleared only after success")

# [T003] mirror of explain()
def explain(ans):
    try: j = json.loads(ans)
    except Exception: return (False, "page" if "<html" in ans.lower() else "unknown")
    if j.get("ok"): return (True, "dup" if j.get("duplicate") else "sent")
    return (False, j.get("error", ""))
ok(explain('{"ok":true,"row":5}') == (True, "sent"), "ok → sent")
ok(explain('{"ok":true,"duplicate":true}') == (True, "dup"), "duplicate → ok")
ok(explain('{"ok":false,"error":"denied"}') == (False, "denied"), "denied")
ok(explain("<HTML><body>Sign in</body></HTML>")[1] == "page", "web page answer (access not Anyone)")
for e in ["denied", "too many requests this hour", "busy, try again", "bad request"]:
    ok('"%s" ->' % e in FR, "plain words for " + e)

if fails:
    print("A074 feature request – FAILED:"); [print("  -", f) for f in fails]; sys.exit(1)
print("A074 feature request ok")
