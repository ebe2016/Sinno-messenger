"""A049: photo reading is reliable and visible; screenshot fallback; photo-only messages; prompt upgrade."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

P = R("Prefs.kt"); L = R("WaListenerService.kt"); I = R("ImageUtil.kt"); A = R("WaAccessibilityService.kt")
F = R("FloatingBubble.kt"); H = R("HelpTexts.kt"); S = R("SettingsActivity.kt")
MAN = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
XML = (ROOT / "app/src/main/res/xml/accessibility_config.xml").read_text()

def const_string(src, name):
    m = re.search(r'const val %s =\s*(.*?)\n\s*(?:const val|fun |// Pure)' % name, src, re.S)
    parts = re.findall(r'"((?:\\.|[^"\\])*)"', m.group(1))
    return "".join(p.replace('\\"', '"').replace('\\\\', '\\') for p in parts)

NEW = const_string(P, "DEFAULT_PROMPT"); PREV = const_string(P, "PREV_DEFAULT_PROMPT"); OLD = const_string(P, "OLD_DEFAULT_PROMPT")
ok(NEW != PREV and NEW.startswith(PREV[:-1]), "new default extends the A038-A048 default")
for k in ["photo", "IDRAS", "TRA audit", "no caption", "• ", "fee, duration, schedule and delivery", "knowledge base price",
          "Ismail will confirm", "svt.ac.tz link", "one short follow-up question", "list the main courses", "Hello or Habari",
          "welcome", "which course"]:
    ok(k in NEW, "default prompt covers: " + k)
ok("never more than six" in NEW and "Swahili in, Swahili out" in NEW and "tax advice" in NEW, "earlier rules kept")
def should_replace(has_key, saved): return (not has_key) or saved in (OLD, PREV)
ok(should_replace(True, PREV) and should_replace(True, OLD) and should_replace(False, None) and not should_replace(True, NEW)
   and not should_replace(True, "my custom"), "saved-default upgrade, custom prompt kept")
ok("saved == OLD_DEFAULT_PROMPT || saved == PREV_DEFAULT_PROMPT" in P and "migratePromptA049()" in P
   and 'put("prompt_migrated_a049"' in P, "one-time migration wired in init")

# ---- reasons + one-tap fixes ----
ok("Access.PARTIAL" in I and "READ_MEDIA_VISUAL_USER_SELECTED" in I and "READ_MEDIA_VISUAL_USER_SELECTED" in MAN, "partial photo access detected")
ok("REASON_NO_FILE" in I and "auto-download" in I and "REASON_CLASH" in I, "no-file and clash reasons")
for k in ["photoStatus(", "ImageUtil.FIX_PERMISSION", "ImageUtil.FIX_AUTODOWNLOAD", "screenshotOfOpenChat", "is off"]:
    ok(k in L, "listener: " + k)
ok('"Photo $kind' in L and 'OK' in L and 'SKIPPED' in L and 'FAILED' in L, "each photo read logged as OK / SKIPPED / FAILED")
ok("uriToBase64" in L and "base64" not in L.split("private fun photoStatus")[1].split("\n    }\n")[0].lower(), "status/log never contain image data")
ok("prefs.livePhotos" in L and "Let the AI see photos in live messages" in L, "existing switch reused")
ok("photoStatusLine" in F and "Open photo permission settings" in F and "ACTION_APPLICATION_DETAILS_SETTINGS" in F
   and "Open WhatsApp" in F, "Quick actions status + one-tap fixes")
ok('"photo_status" to' in H and H.count('"photo_status"') == 2, "help text + title")
ok("Only the photos you selected" in S and "permissionRequest()" in S, "settings card explains partial access")

# ---- screenshot fallback ----
ok("takeScreenshot(" in A and "SDK_INT < 30" in A and "wrapHardwareBuffer" in A, "takeScreenshot, Android 11+")
ok('android:canTakeScreenshot="true"' in XML, "accessibility config allows screenshots")
fb = L.split("private fun withLivePhotos")[1].split("private fun photoStatus")[0]
ok(fb.index("recentWhatsAppPhotos") < fb.index("screenshotOfOpenChat(p)"), "screenshot only after the file lookup fails")
ok("open.name.equals(p.chatName" in L and "isInteractive" in L, "screenshot only of the open chat, screen on")

# ---- photo-only message still triggers a reply ----
skip = L.split("private fun skipReason")[1].split("private fun List<String>.anyMatch")[0]
ok("isPhotoText" not in skip and "isBlank" not in skip, "skipReason never drops a photo-only message")
inc = L.split("private fun onIncoming")[1].split("private fun think")[0]
ok("isPhotoText(t)) synchronized(photoMsgs)" in inc and "return" not in inc.split("isPhotoText(t)")[1].split("lastChatKey")[0],
   "photo message is recorded and continues to the reply flow")
ok("m.text.ifBlank { \"(photo)\" }" in R("AiClient.kt"), "empty caption becomes (photo) for the AI")
print("OK")
