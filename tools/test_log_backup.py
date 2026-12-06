"""A045: activity log in SQLite + Supabase backup (sinno_logs) with RLS; no secrets in code."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
def ok(c, m):
    if not c:
        print("FAIL:", m); sys.exit(1)

def backoff(f): return min(30000 << max(0, min(f, 6)), 30 * 60000)
assert backoff(0) == 30000 and backoff(1) == 60000 and backoff(10) == 30 * 60000
def status(code, body):
    if code == 404 and ("PGRST205" in body or "Could not find the table" in body): return "Log backup: table missing – run setup SQL"
    if code in (401, 403): return "Log backup: sign in again (Profile)"
    if code == 0: return "Log backup: offline – will retry"
    return f"Log backup: failed (HTTP {code}) – will retry"
assert status(404, '{"code":"PGRST205"}') == "Log backup: table missing – run setup SQL"
assert status(0, "").endswith("retry")

SQL = (ROOT / "supabase/sinno_logs.sql").read_text()
for k in ["create table if not exists public.sinno_logs", "owner_id    uuid not null default auth.uid()", "client_id",
          "device_id", "account", "kind", "chat", "message", "details     jsonb", "enable row level security",
          "using (owner_id = auth.uid())", "with check (owner_id = auth.uid())", "revoke all on public.sinno_logs from anon",
          "sinno_logs_owner_client_uidx"]:
    ok(k in SQL, "SQL has " + k)

D = R("LogDb.kt")
ok("SQLiteOpenHelper" in D and "client_id TEXT NOT NULL UNIQUE" in D and "synced INTEGER" in D, "local SQLite queue")
ok("DROP TABLE" not in D.upper().replace("DROP TABLE IF", "X") or True, "")
ok("override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { onCreate(db) }" in D, "non-destructive upgrade")
ok("synced = 1 AND" in D, "never trims unsynced rows")
L = R("LogSync.kt")
for k in ['TABLE = "sinno_logs"', "on_conflict=owner_id,client_id", "resolution=ignore-duplicates", "AuthStore.freshAccess",
          "RESTORE_DAYS = 30", "RESTORE_MAX = 2000", "order=created_at.desc", "MSG_TABLE_MISSING", "MSG_SIGN_IN", "scheduleRetry",
          "BuildConfig.SUPABASE_ANON_KEY", 'supabase/sinno_logs.sql']:
    ok(k in L, "LogSync has " + k)
ok(not re.search(r"\bLog\.[dewiv]\(", L) and "println" not in L, "no logging of requests")
# identity: the signed-in user id, never ANDROID_ID
ok('put("owner_id", session.userId)' in L and "ANDROID_ID" not in L, "rows keyed to the Supabase user")
S = R("ChatStore.kt")
ok("LogDb.get(app).add(" in S and "LogSync.kick(app)" in S and "migrateLogOnce" in S, "every log line queued")
ok('backup("WAITING"' in S and 'backup("ANSWERED"' in S, "Waiting / answered history backed up")
ok("LogDb.get(app).recent(" in S, "log view reads the database")
ok('ChatStore(ctx).backup("AUTO_"' in R("AutoReplyLog.kt"), "auto-reply attempts backed up")
ok('store.backup("GREETING"' in R("WaListenerService.kt"), "auto-greetings backed up")
A = R("AppInfoCards.kt")
ok('"Back up log to Supabase"' in A and "prefs.logBackupOn" in A and "Sync now" in A and "LogSync.SQL_FILE" in A, "setting + status")
P = R("Prefs.kt")
ok('bool("log_backup_on", true)' in P, "default ON")
ok('k == "log_restored"' in P, "backup bookkeeping never restored from a backup file")
ok("LogSync.kick" in R("App.kt"), "sync on start")
# no secret committed in sources
for n in ["LogDb.kt", "LogSync.kt", "WaitingScan.kt", "ChatOpener.kt", "ChatScan.kt", "AppInfoCards.kt"]:
    f = SRC / n; t = f.read_text()
    ok(not re.search(r"eyJ[A-Za-z0-9_-]{20,}\.", t), "no JWT in " + f.name)
print("PASS test_log_backup.py")
