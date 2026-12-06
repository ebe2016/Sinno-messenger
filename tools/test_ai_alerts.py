"""A034: 🔔 AI problems bell. Mirrors AiAlerts.classify; static checks on wiring. Never stores keys."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
def rd(n): return (SRC / n).read_text()
AA, AU, AI, UK, FB, MA, SA, HT, APP, SS = (rd(n) for n in ["AiAlerts.kt", "AiAlertsUi.kt", "AiClient.kt", "UiKit.kt",
    "FloatingBubble.kt", "MainActivity.kt", "SettingsActivity.kt", "HelpTexts.kt", "App.kt", "SetupScan.kt"])

fail = []
def ok(c, m):
    if not c: fail.append(m)

def classify(m):
    m = m or ""
    if m.startswith("No API key"): return ("KEY", 0)
    mm = re.search(r"HTTP (\d{3})", m)
    code = int(mm.group(1)) if mm else 0
    low = m.lower()
    if code in (401, 403): return ("KEY", code)
    if code == 400 and any(w in low for w in ["api key", "api_key", "invalid_api_key", "authentication", "not accept"]): return ("KEY", code)
    if code == 429: return ("QUOTA", code)
    if 500 <= code <= 599: return ("SERVER", code)
    if code == 0 and (low == "network" or any(w in low for w in ["timeout", "timed out", "unable to resolve", "failed to connect", "could not reach"])):
        return ("NETWORK", 0)
    return ("OTHER", code)

ok(classify("HTTP 401: {}") == ("KEY", 401), "401 -> key")
ok(classify("HTTP 403: {}") == ("KEY", 403), "403 -> key")
ok(classify('HTTP 400: {"error":{"message":"API key not valid"}}') == ("KEY", 400), "gemini 400 invalid key -> key")
ok(classify("HTTP 400: bad request") == ("OTHER", 400), "plain 400 -> other")
ok(classify("HTTP 429: quota") == ("QUOTA", 429), "429 -> quota")
ok(classify("HTTP 503: down") == ("SERVER", 503), "5xx -> server")
ok(classify("network") == ("NETWORK", 0) and classify("Read timed out") == ("NETWORK", 0), "timeouts -> network")
ok(classify("No API key for Google Gemini") == ("KEY", 0), "missing key -> key")
ok(classify("Could not reach OpenAI (check the internet connection).") == ("NETWORK", 0), "Test again network")
ok("Kind.KEY to code" in AA and "Kind.QUOTA to code" in AA and "Kind.SERVER to code" in AA and "Kind.NETWORK to 0" in AA, "classify in Kotlin")

# recording + clearing
ok("AiAlerts.ok(provider)" in AI and "AiAlerts.failed(provider, key, e)" in AI, "AiClient records every call")
ok("AiAlerts.init(this)" in APP, "init in App")
ok("SetupScan.keyProblem(key)" in AA and "SetupScan.keyRejected(ctx, p, key)" in AA, "reuses SetupScan key checks")
ok("prefs.fallback && key.isNotBlank()" in AA, "fallback AIs with keys are checked too")
ok('put("fp", keyFp)' in AA and "stored.optInt(\"fp\") != fp(key)" in AA, "new key replaces an old key alert")
ok("txt" not in AA and 'put("message"' not in AA and "putString(\"key" not in AA, "never stores reply text or key values")
ok("fun keyRejected" in SS and "private fun keyRejected" not in SS, "SetupScan.keyRejected shared")

# UI
ok('"🔔 $n"' in AU and "View.GONE" in AU, "bell with count, hidden at 0")
ok("AiAlertsUi.bell(act, compact = false)" in UK, "bell on Settings title bars")
ok("AiAlertsUi.bell(ctx, compact = true)" in FB and "AiAlertsUi.open(host)" in FB, "bell on main-screen / floating header")
ok("AiAlertsUi.handleIntent(this)" in MA, "list opens on the main screen from the overlay")
ok('"Fix AI key"' in AU and 'SettingsActivity.open(act, "ai")' in AU and '"Test again"' in AU and '"Dismiss"' in AU, "row buttons")
ok("ProviderConnect.test(p, key.trim())" in AU and "io.execute" in AU, "Test again runs in the background")
ok("SleepSchedule.dateTime(a.last, prefs)" in AU, "shows when it happened")
ok("Simulate rejected key" in SA and "AiAlerts.simulate(this)" in SA and "fun simulate" in AA, "simulate test path")
ok('"ai_bell" to' in HT and '"ai_bell_simulate" to' in HT, "help texts")
ok("onViewDetachedFromWindow" in AA, "bell listeners released with their screen")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_ai_alerts.py")
