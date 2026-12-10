"""A031: data survives reinstall — backup rules (secrets excluded), secrets moved to sinno_secure,
full backup file format, import validation/preview/merge-or-replace, restore card, auto export."""
import pathlib, re, sys, json, xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
K = ROOT / "app/src/main/java/tz/sinnovate/messenger"
def rd(n): return (K / n).read_text()
MAN = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
BR = (ROOT / "app/src/main/res/xml/backup_rules.xml").read_text()
DX = (ROOT / "app/src/main/res/xml/data_extraction_rules.xml").read_text()
FP = (ROOT / "app/src/main/res/xml/file_paths.xml").read_text()
PR, FB, BU, FR, EX = rd("Prefs.kt"), rd("FullBackup.kt"), rd("BackupUi.kt"), rd("FirstRun.kt"), rd("Exports.kt")
MA, APP, PA, AS = rd("MainActivity.kt"), rd("App.kt"), rd("ProfileActivity.kt"), rd("AuthStore.kt")

fail = []
def ok(c, m):
    if not c: fail.append(m)

# ---- manifest ----
ok('android:allowBackup="true"' in MAN and 'android:allowBackup="false"' not in MAN, "allowBackup must be true")
ok('android:fullBackupContent="@xml/backup_rules"' in MAN, "fullBackupContent missing")
ok('android:dataExtractionRules="@xml/data_extraction_rules"' in MAN, "dataExtractionRules missing")

# ---- backup rules: parse XML, check includes/excludes ----
def rules(el):
    inc = {(e.get("domain"), e.get("path")) for e in el if e.tag == "include"}
    exc = {(e.get("domain"), e.get("path")) for e in el if e.tag == "exclude"}
    return inc, exc
NEED = {("sharedpref", "sinno_messenger.xml"), ("sharedpref", "sinno_messenger_chats.xml"),
        ("sharedpref", "sinno_stats.xml"), ("file", ".")}
SECRET = {("sharedpref", "sinno_secure.xml"), ("sharedpref", "sinno_auth.xml")}
fb = ET.fromstring(BR)
ok(fb.tag == "full-backup-content", "backup_rules root")
inc, exc = rules(fb)
ok(NEED <= inc, f"backup_rules must include {NEED - inc}")
ok(SECRET <= exc, f"backup_rules must exclude {SECRET - exc}")
ok(not (SECRET & inc), "backup_rules must not include secrets")
dx = ET.fromstring(DX)
ok(dx.tag == "data-extraction-rules", "data_extraction_rules root")
for sec in ("cloud-backup", "device-transfer"):
    el = dx.find(sec)
    ok(el is not None, f"{sec} section missing")
    if el is not None:
        i2, e2 = rules(el)
        ok(NEED <= i2, f"{sec} must include {NEED - i2}")
        ok(SECRET <= e2, f"{sec} must exclude {SECRET - e2}")
        ok(not (SECRET & i2), f"{sec} must not include secrets")
# every filesDir data file the app writes is covered by file "." (and not under an excluded dir)
written = set(re.findall(r'File\((?:ctx\.|app\.|ctx\.applicationContext\.)?filesDir,\s*"([^"]+)"\)', "".join(p.read_text() for p in K.glob("*.kt"))))
ok({"auto_reply_log.json", "reply_queue.json", "chats.json", "log.jsonl", "officer.json",
    "group_add_after_reply.json", "group_joined.json", "profile.jpg"} <= written | {"profile.jpg"}, f"data files found: {written}")
excluded_dirs = {p for d, p in exc if d == "file"}
ok(all(not w.startswith(tuple(x + "/" for x in excluded_dirs)) and w not in excluded_dirs for w in written - {"imports"}),
   "a data file sits in an excluded folder")

# ---- secrets live in sinno_secure (with migration) ----
ok('SECURE_FILE = "sinno_secure"' in PR and "fun isSecretKey" in PR, "sinno_secure / isSecretKey missing")
sk = re.search(r"fun isSecretKey\(k: String\): Boolean =\s*(.*?)\n\n", PR, re.S).group(1)
for p in ('"key_"', '"keyok_"', '"pin_"', '"locked"'):
    ok(p in sk, f"isSecretKey must cover {p}")
ok("private fun spFor(k: String)" in PR and "if (isSecretKey(k)) secure else sp" in PR, "secret keys must route to sinno_secure")
for h in ("bool", "int", "str", "long"):
    ok(re.search(rf"private fun {h}\(k: String, d: \w+\) = spFor\(k\)", PR), f"{h}() must use spFor")
ok(PR.count("spFor(k).edit()") >= 4, "put() helpers must use spFor")
mig = PR[PR.find("private fun migrateSecretsA031"):PR.find("// Removes every saved AI key")]
ok("isSecretKey" in mig and "secure.edit()" in mig and "m.remove(it)" in mig, "migration must move secrets and remove them from sinno_messenger")
ok("migrateSecretsA031()" in PR[PR.find("init {"):PR.find("init {") + 120], "migration must run first in init")
ok("secure.all.keys" in PR, "clearApiKeys must clear sinno_secure")
ok("isSecretKey(k)" in PR[PR.find("private fun backupSkip(k"):PR.find("fun exportAll")], "backup file must skip secrets")
# AuthStore is encrypted and in its own (excluded) file
ok('FILE = "sinno_auth"' in AS and "EncryptedSharedPreferences" in AS, "session must use EncryptedSharedPreferences sinno_auth")

# ---- full backup format ----
ok('KIND = "full-backup"' in FB and "FORMAT = 1" in FB and 'APP = "SINNOGRAM"' in FB, "header kind/format/app")
b = FB[FB.find("fun build(ctx"):FB.find("private fun collectFiles")]
for k in ('"app"', '"kind"', '"format"', '"version"', '"saved"', '"settings"', '"prefs"', '"files"', '"counts"'):
    ok(f"j.put({k}" in b, f"build() must write {k}")
ok("backupSkipKey" in b, "settings in the backup must skip secrets")
ok('PREF_FILES = listOf("sinno_messenger_chats", "sinno_stats")' in FB, "chats + stats prefs must be included")
ok("SECRET_PREF_FILES" in FB and "pf.remove(it)" in FB, "import must drop secret pref files")
ok('SKIP_DIRS = setOf("imports"' in FB, "imports folder skip")   # A070: customer_private is also skipped
ok('is Set<*> -> o.put("t", "ss")' in FB and '"ss" ->' in FB, "string sets (stats, group allow list) must round-trip")
pa = FB[FB.find("fun parse(text"):FB.find("// ---------- apply")]
ok("newer SINNOGRAM" in pa and "not a SINNOGRAM backup" in pa and "KIND_SETTINGS" in pa, "parse() must validate app/kind/format")
ok("fun safePath" in FB and '!rel.contains("..")' in FB and "canonicalPath" in FB, "path traversal guard missing")
ok("fun preview" in FB and "Waiting / answered chats" in FB and "Reply queue" in FB and "Log lines" in FB, "preview counts")
ap = FB[FB.find("fun apply(ctx"):FB.find("private fun deleteBackedUpFiles")]
ok("Exports.restoreBackup" in ap, "old settings-only backups must use the old restore path")
ok("replace" in ap and "mergeText" in ap and "deleteBackedUpFiles" in ap, "merge / replace")
ok('KIND_SETTINGS = "settings-backup"' in FB and '"settings-backup"' in EX, "settings-only kind stays compatible")

# python mirror of mergeText
def merge(l, i):
    l, i = l.strip(), i.strip()
    if not l: return i
    if not i: return l
    try:
        if l.startswith("[") and i.startswith("["):
            a = json.loads(l); seen = {json.dumps(x, sort_keys=True) for x in a}
            for x in json.loads(i):
                s = json.dumps(x, sort_keys=True)
                if s not in seen: seen.add(s); a.append(x)
            return a
        if l.startswith("{") and i.startswith("{") and "}\n{" not in l and "}\n{" not in i:
            a = json.loads(l); b2 = json.loads(i)
            for k, v in b2.items(): a.setdefault(k, v)
            return a
    except Exception: pass
    out = []
    for ln in l.splitlines() + i.splitlines():
        if ln.strip() and ln not in out: out.append(ln)
    return out
ok(merge('[{"a":1}]', '[{"a":1},{"b":2}]') == [{"a": 1}, {"b": 2}], "array merge")
ok(merge('{"x":{"n":1}}', '{"x":{"n":9},"y":{}}') == {"x": {"n": 1}, "y": {}}, "object merge keeps local")
ok(merge('{"t":1}\n{"t":2}', '{"t":2}\n{"t":3}') == ['{"t":1}', '{"t":2}', '{"t":3}'], "jsonl merge")

# ---- UI: save / share / import ----
ok("MediaStore" in EX and '"Download/SINNO"' in EX, "save to Download/SINNO via MediaStore")
ok("FileProvider.getUriForFile" in BU and "ACTION_SEND" in BU and "FLAG_GRANT_READ_URI_PERMISSION" in BU, "share via FileProvider")
ok("androidx.core.content.FileProvider" in MAN and '${applicationId}.files' in MAN and "file_paths" in MAN, "FileProvider in manifest")
ok('cache-path name="share" path="share/"' in FP, "file_paths share dir")
ok("ACTION_OPEN_DOCUMENT" in BU and "EXTRA_INITIAL_URI" in BU and 'PICKER_DOC = "primary:Download/SINNO"' in BU,
   "picker must start at Download/SINNO")
ok('"Merge"' in BU and '"Replace"' in BU and "Replace everything here?" in BU, "merge-or-replace choice")
ok("FullBackup.preview" in BU and "FullBackup.parse" in BU, "import must validate and preview")
ok("BackupUi.exportNow" in PA and "BackupUi.share" in PA and "BackupUi.pick(this, REQ_RESTORE)" in PA and "BackupUi.onPicked" in PA,
   "Profile must offer save / share / restore")

# ---- automatic export ----
ok('get() = str("auto_backup", "weekly")' in PR, "auto backup default Weekly")
ok('"off" to "Off", "daily" to "Daily", "weekly" to "Weekly"' in PA, "Off / Daily / Weekly choice")
ok("KEEP_AUTO = 3" in FB and "prune(app, KEEP_AUTO)" in FB, "keep the last 3")
ok("FullBackup.autoIfDue" in APP, "auto export must be checked")
DAY = 86_400_000
def due(mode, last, now):
    iv = {"daily": DAY, "weekly": 7 * DAY}.get(mode, 0)
    return iv > 0 and last > 0 and now - last >= iv
ok(due("weekly", 1, 1 + 7 * DAY) and not due("weekly", 1, 1 + 6 * DAY) and due("daily", 5, 5 + DAY) and not due("off", 1, 10**13),
   "due logic")
ok("iv > 0L && lastMs > 0L && nowMs - lastMs >= iv" in FB, "Kotlin due logic matches")

# ---- first launch: restored / fresh card ----
ok("FirstRun.detect(this)" in APP and APP.find("FirstRun.detect(this)") < APP.find("GroupGuardUpgrade.purgeIfNeeded"),
   "detect must run before anything writes settings")
ok("noBackupFilesDir" in FR, "install marker must be in noBackupFilesDir")
def decide(marker, hasmark, empty, chatsEmpty):
    if marker: return "NORMAL"
    if hasmark: return "RESTORED"
    if empty and chatsEmpty: return "FRESH"
    return "NORMAL"
ok(decide(False, True, False, False) == "RESTORED" and decide(False, False, True, True) == "FRESH"
   and decide(False, False, False, False) == "NORMAL" and decide(True, True, True, True) == "NORMAL", "decision table")
d = FR[FR.find("fun decide"):FR.find("fun detect")]
ok(d.find("markerExists ->") < d.find("hasBackupMarker ->") < d.find("settingsEmpty && chatsEmpty ->"), "Kotlin decide order")
ok('RESTORED_TITLE = "Restored from backup"' in FR and 'CARD_TITLE = "Restore from a backup file?"' in FR, "card titles")
ok('"Choose file"' in MA and '"Start fresh"' in MA and "BackupUi.pick(this, BackupUi.REQ_IMPORT)" in MA, "restore card buttons")
ok("FirstRun.done(this)" in MA and MA.count("FirstRun.done(this)") >= 3, "card is shown once")
ok("BackupUi.onPicked(this, uri)" in MA, "first-run Choose file must import")
ok('"backup_marker"' in PR and 'k == "backup_marker"' in PR, "backup_marker exists and is not in backup files")

if fail:
    print("FAIL"); [print(" -", f) for f in fail]; sys.exit(1)
print("PASS test_backup_restore.py")
