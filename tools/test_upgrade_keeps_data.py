#!/usr/bin/env python3
"""UPGRADE CHECK (from the release check): installing a new version over the previous one must keep the user's
settings, chat history and Waiting entries.   Run: python3 tools/test_upgrade_keeps_data.py
Keep this file in EVERY version. It cannot run an installed app (the box has no phone), so it guards what an upgrade
depends on, from the source, against tools/upgrade_baseline.json (the shape of the stored data of the last release):

  1. same package id + same signing key file (else Android refuses to install over the old app) and versionCode up
  2. every settings key the previous version read/wrote still exists (a renamed key loses the setting) – a key may only
     go away if it is listed in tools/upgrade_migrations.json {"old_key": "new_key"} AND the code that moves it exists
  3. every SharedPreferences file name (settings, chats, Waiting scan marks, greetings ...) and data file name
     (chats.json, log.jsonl, officer.json, reply_queue.json ...) is still used
  4. stored JSON field names (chat records, Waiting entries, group list ...) are still read (a renamed field drops data)
  5. the log database only ever grows: same name, version never lower, onUpgrade only CREATE ... IF NOT EXISTS / ALTER ADD
     – and a real sqlite simulation: a database made by the previous schema, with rows, is upgraded by the CURRENT
       SQL and every row and column is still there
  6. no new destructive operation (deleteDatabase, DROP, DELETE FROM, prefs clear(), deleteSharedPreferences,
     fallbackToDestructiveMigration ...) – the count per file may not go up without a deliberate baseline update
  7. the first-run marker names are unchanged (an update must not look like a fresh install)

After a release that ADDS keys/fields/files run:  python3 tools/test_upgrade_keeps_data.py --update
(it only adds; it never drops anything from the baseline, so a removal is always caught).
"""
import hashlib, json, os, re, sqlite3, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app/src/main/java/tz/sinnovate/messenger")
BASE = os.path.join(ROOT, "tools/upgrade_baseline.json")
MIGR = os.path.join(ROOT, "tools/upgrade_migrations.json")
UPDATE = "--update" in sys.argv

def rd(p):
    with open(p, encoding="utf-8") as f:
        return f.read()

def kt_files():
    return sorted(f for f in os.listdir(SRC) if f.endswith(".kt"))

def strip_comments(s):
    s = re.sub(r"/\*.*?\*/", "", s, flags=re.S)
    return re.sub(r"(?m)(?<!:)//.*$", "", s)

# ---- collectors (the "shape" of what an upgrade must keep) ----------------------------------------------------------
def collect():
    gradle = rd(os.path.join(ROOT, "app/build.gradle.kts"))
    prefs = strip_comments(rd(os.path.join(SRC, "Prefs.kt")))
    allsrc = {f: strip_comments(rd(os.path.join(SRC, f))) for f in kt_files()}
    d = {}
    d["application_id"] = re.search(r'applicationId\s*=\s*"([^"]+)"', gradle).group(1)
    d["namespace"] = re.search(r'namespace\s*=\s*"([^"]+)"', gradle).group(1)
    d["version_code"] = int(re.search(r"versionCode\s*=\s*(\d+)", gradle).group(1))
    ks = os.path.join(ROOT, "app/debug.keystore")
    d["keystore_sha256"] = hashlib.sha256(open(ks, "rb").read()).hexdigest() if os.path.exists(ks) else ""
    sc = re.search(r"signingConfigs\s*\{.*?\n    \}", gradle, flags=re.S)
    d["signing_block_sha256"] = hashlib.sha256(re.sub(r"\s+", " ", sc.group(0)).encode()).hexdigest() if sc else ""
    d["pref_keys"] = sorted(set(re.findall(r'\b(?:str|int|bool|long|put)\(\s*"([A-Za-z0-9_]+)"', prefs)))
    names = set()
    for s in allsrc.values():
        names.update(re.findall(r'getSharedPreferences\(\s*"([^"]+)"', s))
        names.update(re.findall(r'const val (?:SP|FILE|MAIN_FILE|SECURE_FILE|FALLBACK_FILE)\s*=\s*"(sinno[^"]*)"', s))
    d["pref_files"] = sorted(names)
    files = set()
    for s in allsrc.values():
        for m in re.finditer(r'"([A-Za-z0-9_]+\.(?:json|jsonl|jpg|txt))"', s):
            if re.search(r'(filesDir|File\()', s):
                files.add(m.group(1))
    files -= {"svt-site.txt", "extra.txt"}          # bundled assets, not user data
    d["data_files"] = sorted(files)
    fields = set()
    for f in ("ChatStore.kt", "GroupList.kt", "ReplyQueue.kt", "GroupAddAfterReply.kt", "AutoReplyLog.kt", "Profile.kt"):
        if f in allsrc:
            fields.update(re.findall(r'(?:\.put|opt(?:String|Long|Boolean|Int|JSONArray|JSONObject)|get(?:String|Long|Int|Boolean|JSONArray|JSONObject))\(\s*"([A-Za-z0-9_]+)"', allsrc[f]))
    d["json_fields"] = sorted(fields)
    logdb = rd(os.path.join(SRC, "LogDb.kt"))
    d["logdb_name"] = re.search(r'NAME\s*=\s*"([^"]+)"', logdb).group(1)
    d["logdb_version"] = int(re.search(r"VERSION\s*=\s*(\d+)", logdb).group(1))
    d["logdb_sql"] = [re.sub(r"\s+", " ", x).strip() for x in re.findall(r'execSQL\("""(.*?)"""\)', logdb, flags=re.S)] + \
                     [re.sub(r"\s+", " ", x).strip() for x in re.findall(r'execSQL\("((?:CREATE|ALTER)[^"]*)"\)', logdb)]
    fr = rd(os.path.join(SRC, "FirstRun.kt"))
    d["first_run_markers"] = sorted(re.findall(r'const val (?:MARKER|PENDING)\s*=\s*"([^"]+)"', fr))
    pats = {
        "deleteDatabase": r"deleteDatabase\(", "DROP": r"\bDROP\s+(?:TABLE|INDEX|COLUMN)", "DELETE FROM": r"DELETE\s+FROM",
        "prefs clear": r"\.clear\(\)\s*\.\s*(?:apply|commit)\(|edit\(\)\s*\.clear\(\)",
        "deleteSharedPreferences": r"deleteSharedPreferences\(", "deleteRecursively": r"deleteRecursively\(",
        "fallbackToDestructiveMigration": r"fallbackToDestructiveMigration",
    }
    destr = {}
    for f, s in allsrc.items():
        for n, rx in pats.items():
            c = len(re.findall(rx, s))
            if c:
                destr.setdefault(f, {})[n] = c
    d["destructive_ops"] = destr
    return d

cur = collect()
fails = []

def need(ok, msg):
    if not ok:
        fails.append(msg)

if UPDATE or not os.path.exists(BASE):
    old = json.load(open(BASE)) if os.path.exists(BASE) else {}
    new = dict(cur)
    for k in ("pref_keys", "pref_files", "data_files", "json_fields", "first_run_markers"):
        new[k] = sorted(set(old.get(k, [])) | set(cur[k]))
    new["logdb_sql"] = old.get("logdb_sql") or cur["logdb_sql"]         # the oldest schema stays the simulation start
    new["logdb_version"] = max(old.get("logdb_version", 0), cur["logdb_version"])
    d2 = {}
    for f in set(old.get("destructive_ops", {})) | set(cur["destructive_ops"]):
        d2[f] = {n: min(old.get("destructive_ops", {}).get(f, {}).get(n, 10**6), cur["destructive_ops"].get(f, {}).get(n, 0)) for n in
                 set(old.get("destructive_ops", {}).get(f, {})) | set(cur["destructive_ops"].get(f, {}))}
    new["destructive_ops"] = {f: v for f, v in d2.items() if any(x for x in v.values())}
    json.dump(new, open(BASE, "w"), indent=1, sort_keys=True)
    print("baseline written:", BASE)
    sys.exit(0)

base = json.load(open(BASE))
migr = json.load(open(MIGR)) if os.path.exists(MIGR) else {}
allkt = {f: rd(os.path.join(SRC, f)) for f in kt_files()}

# 1. package, signing, version
need(cur["application_id"] == base["application_id"], "applicationId changed – the new APK would not install over the old app")
need(cur["namespace"] == base["namespace"], "namespace changed")
need(cur["keystore_sha256"] == base["keystore_sha256"], "app/debug.keystore changed – the new APK would be refused as an update")
need(cur["signing_block_sha256"] == base["signing_block_sha256"], "signingConfigs block changed")
need(cur["version_code"] >= base["version_code"], "versionCode went down (%d < %d) – Android refuses a downgrade" % (cur["version_code"], base["version_code"]))

# 2. settings keys
for k in base["pref_keys"]:
    if k in cur["pref_keys"]:
        continue
    new_key = migr.get(k)
    ok = bool(new_key) and new_key in cur["pref_keys"] and any(('"%s"' % k) in s and ('"%s"' % new_key) in s
                                                              for f, s in allkt.items() if f != "Prefs.kt" or s.count('"%s"' % k) > 0) \
        and sum(s.count('"%s"' % k) for s in allkt.values()) >= 1
    need(ok, "settings key '%s' disappeared without a migration (list it in tools/upgrade_migrations.json and keep the code that moves its value to the new key)" % k)

# 3. preference files and data files
for n in base["pref_files"]:
    need(n in cur["pref_files"], "SharedPreferences file '%s' is no longer used – its data would be orphaned" % n)
for n in base["data_files"]:
    need(n in cur["data_files"], "data file '%s' is no longer used – its data would be orphaned" % n)

# 4. stored JSON fields (chat history, Waiting entries, group list)
for n in base["json_fields"]:
    need(n in cur["json_fields"], "stored JSON field '%s' is no longer read – old data would lose it" % n)

# 5. log database
need(cur["logdb_name"] == base["logdb_name"], "log database name changed")
need(cur["logdb_version"] >= base["logdb_version"], "log database version went DOWN")
logdb = strip_comments(allkt["LogDb.kt"])
m = re.search(r"override fun onUpgrade\([^)]*\)\s*\{(.*?)\}\s*\n", logdb, flags=re.S)
need(m is not None, "LogDb.onUpgrade missing")
if m:
    body = m.group(1)
    need(not re.search(r"DROP|DELETE|deleteDatabase|\.clear\(", body, flags=re.I), "LogDb.onUpgrade must never drop or delete")
sql_cur = cur["logdb_sql"]
need(all(re.match(r"(?i)(CREATE (TABLE|INDEX|UNIQUE INDEX) IF NOT EXISTS|ALTER TABLE \w+ ADD COLUMN)", s) for s in sql_cur),
     "LogDb SQL must only be CREATE ... IF NOT EXISTS or ALTER TABLE ... ADD COLUMN: %s" % [s for s in sql_cur if not re.match(r"(?i)(CREATE (TABLE|INDEX|UNIQUE INDEX) IF NOT EXISTS|ALTER TABLE \w+ ADD COLUMN)", s)])
# simulation: the previous schema with rows, upgraded by the current SQL
db = sqlite3.connect(":memory:")
for s in base["logdb_sql"]:
    db.execute(s)
tables = [r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")]
before = {}
for t in tables:
    cols = [r[1] for r in db.execute("PRAGMA table_info(%s)" % t)]
    if t == "log":
        for i in range(5):
            db.execute("INSERT INTO log (client_id,time,kind,chat,message,details,synced) VALUES (?,?,?,?,?,?,?)",
                       ("c%d" % i, 1000 + i, "reply", "chat%d" % i, "hello %d" % i, None, i % 2))
    before[t] = (cols, db.execute("SELECT * FROM %s ORDER BY 1" % t).fetchall())
for s in sql_cur:                                    # LogDb.onUpgrade runs onCreate: this is exactly that SQL
    try:
        db.execute(s)
    except sqlite3.OperationalError as e:
        if "duplicate column" not in str(e):
            fails.append("upgrade SQL failed on an existing database: %s -> %s" % (s, e))
for t, (cols, rows) in before.items():
    now_cols = [r[1] for r in db.execute("PRAGMA table_info(%s)" % t)]
    need(all(c in now_cols for c in cols), "table %s lost columns %s" % (t, [c for c in cols if c not in now_cols]))
    n = len(rows)
    after = db.execute("SELECT %s FROM %s ORDER BY 1" % (",".join(cols), t)).fetchall()
    need(after == rows, "table %s: rows changed by the upgrade (%d before, %d after)" % (t, n, len(after)))

# 6. destructive operations may not increase
for f, ops in cur["destructive_ops"].items():
    for n, c in ops.items():
        allowed = base.get("destructive_ops", {}).get(f, {}).get(n, 0)
        need(c <= allowed, "new destructive operation '%s' in %s (%d, was %d) – review it for upgrades, then run --update" % (n, f, c, allowed))

# 7. first-run markers
for n in base["first_run_markers"]:
    need(n in cur["first_run_markers"], "first-run marker '%s' changed – an update would look like a fresh install" % n)

if fails:
    print("UPGRADE CHECK FAILED:")
    for f in fails:
        print(" -", f)
    sys.exit(1)
print("upgrade check OK: %d settings keys, %d prefs files, %d data files, %d JSON fields, log db v%d (%d sql), versionCode %d >= %d"
      % (len(base["pref_keys"]), len(base["pref_files"]), len(base["data_files"]), len(base["json_fields"]),
         cur["logdb_version"], len(sql_cur), cur["version_code"], base["version_code"]))
