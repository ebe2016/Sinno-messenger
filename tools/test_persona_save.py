"""A038: persona Save keeps drafts, confirms the write, new default prompt, and clean() keeps lists and blank lines."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
def rd(n): return (SRC / n).read_text()
PR, SS, SA, SV, AI, WA, AC, HT, PF = (
    rd(n) for n in [
        "Prefs.kt", "SectionSave.kt", "SettingsActivity.kt", "SettingsViews.kt",
        "AiClient.kt", "WaListenerService.kt", "WaAccessibilityService.kt",
        "HelpTexts.kt", "Profile.kt",
    ]
)
GR = (ROOT / "app/build.gradle.kts").read_text()

fail = []
def ok(c, m):
    if not c: fail.append(m)

# ---- clean(): markdown off, lists and blank lines stay (mirror of AiClient.clean) ----
def clean(t):
    t = t.replace("**", "").replace("__", "")
    t = re.sub(r"(?m)^#+[ \t]*", "", t)
    return t.strip().strip('"').strip()

ok(clean("Hello **there**") == "Hello there", "strip **")
ok(clean("Hello __there__") == "Hello there", "strip __")
ok(clean("# Heading\nText") == "Heading\nText", "heading mark at line start only")
ok(clean("item #2") == "item #2", "mid-sentence # is kept")
ok(clean("• Course A\n• Course B") == "• Course A\n• Course B", "bullet lines stay")
ok(clean("1. First\n2. Second") == "1. First\n2. Second", "numbered lines stay")
ok(clean("First paragraph.\n\nSecond paragraph.") == "First paragraph.\n\nSecond paragraph.",
   "blank line between paragraphs stays")
ok(clean("  \n• A\n\n• B\n  ") == "• A\n\n• B", "trim ends only, keep internal blank line")
ok('fun clean(t: String)' in AI and '(?m)^#+' in AI and 'replace("**"' in AI,
   "AiClient.clean is the mirrored function")
ok('replace("#", "")' not in AI, "must not strip every # (would also risk touching lists if over-eager)")
ok(".replace(\\\\n" not in AI and ".replace('\\n'" not in AI, "clean must not replace newlines")

# send / typing path must pass the text through, including \\n\\n
ok("putCharSequence(it.resultKey, text)" in WA, "RemoteInput gets the reply as-is")
ok("ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)" in AC, "on-screen fill gets the reply as-is")
ok('return text.trimEnd() + "\\n" + sig' in PF or "return text.trimEnd() + \"\\n\" + sig" in PF,
   "signature is added on a new line, not flattened")
ok(".replace(\"\\n\"" not in WA and ".replace('\\n'" not in WA, "listener send path must not flatten newlines")
ok(".replace(\"\\n\"" not in AC and ".replace('\\n'" not in AC, "accessibility fill must not flatten newlines")
ok('replace(Regex("\\\\[\\\\[OFFICER' in AI or "[[OFFICER" in AI, "splitOfficer only strips the officer tag")

# ---- default prompt + migration ----
# Extract the Kotlin concatenated DEFAULT_PROMPT / OLD_DEFAULT_PROMPT
def const_string(src, name):
    m = re.search(r'const val %s =\s*(.*?)\n\s*(?:const val|fun |// Pure)' % name, src, re.S)
    if not m:
        # fallback: until a blank line + fun/const
        m = re.search(r'const val %s =\s*((?:[^\n]+\n)+)' % name, src)
    assert m, name
    parts = re.findall(r'"((?:\\.|[^"\\])*)"', m.group(1))
    out = "".join(bytes(p, "utf-8").decode("unicode_escape") if False else p.replace('\\"', '"').replace('\\\\', '\\') for p in parts)
    # The prompt has no other escapes we need; • is a literal in the source
    return out

NEW = const_string(PR, "DEFAULT_PROMPT")
OLD = const_string(PR, "OLD_DEFAULT_PROMPT")
ok("no bullet points" in OLD and "no markdown" in OLD, "old default kept for migration")
ok("no bullet points" not in NEW, "new default must not forbid bullet points")
ok("never more than six" in NEW, "length rule")
ok("• " in NEW and "1. 2. 3." in NEW, "list rule with bullet and numbers")
ok("blank line" in NEW and "two short paragraphs" in NEW, "paragraph / blank-line rule")
ok("svt.ac.tz" in NEW, "knowledge-base rule")
ok("tax advice" in NEW and "Swahili in, Swahili out" in NEW, "language and tax rules kept")

def should_replace(has_key, saved):
    return (not has_key) or saved == OLD

ok(should_replace(False, None) and should_replace(True, OLD) and not should_replace(True, "my custom"),
   "python migration rules")
ok("fun shouldReplacePrompt" in PR and "OLD_DEFAULT_PROMPT" in PR and "migratePromptA038" in PR
   and 'put("prompt_migrated_a038"' in PR, "one-time migration in Prefs")
ok("init {" in PR and "migratePromptA038()" in PR, "migration runs on Prefs init")

# ---- Save path ----
ok("fun setSystemPromptNow" in PR and ".commit()" in PR and 'str("system_prompt"' in PR,
   "synchronous commit and read-back")
ok("Couldn't save the instructions. Try again." in SA, "mismatch keeps Save enabled and shows an error")
ok("Empty box – default text restored" in SA and "typed.isBlank()" in SA, "blank restores the default with its own message")
ok("alreadySaved = SectionSave.ALREADY_PROMPT" in SA and "This is already the saved text" in SS,
   "unchanged prompt Save explains itself")
ok('alreadySaved: String = ALREADY' in SS and 'ALREADY = "No changes to save"' in SS,
   "other sections get a generic no-changes toast")
ok("b.isEnabled = true" in SS and "b.isClickable = true" in SS and "section_save_dirty" in SS,
   "grey Save still receives taps; dirty is a tag")
ok("if (!isDirty())" in SS and "Toast.makeText(ctx, alreadySaved" in SS, "tap on grey Save toasts, does not no-op")

# drafts
ok("fun draftAfterEdit" in SS and "fun writeState" in SS and "fun readState" in SS, "draft helpers")
ok('watch("prompt", prompt, "system_prompt")' in SA, "instructions box uses a stable draft id")
ok("SectionSave.readState(savedInstanceState)" in SA and "SectionSave.writeState(outState)" in SA,
   "drafts survive rotation / process recreation")
ok('watch("ignore", ignore, "chats_ignore")' in SA and 'watch("model", m, "model_$p")' in SA
   and 'watch("notes", notes, "knowledge_notes")' in SA,
   "other watched inputs have unique draft ids")

def draft_after(committed, typed):
    return None if typed == committed else typed
ok(draft_after("saved", "saved") is None and draft_after("saved", "edited") == "edited",
   "draft kept only while it differs")

# ✔ Done still runs a dirty Save, and ignores a grey one (would otherwise toast and look like a failure)
ok("section_save_dirty" in SV and "if (!dirty) continue" in SV and "if (still)" in SV,
   "Done uses the dirty tag so a grey always-enabled Save is not treated as a failed write")

# help texts no longer (and never) say "no bullet points"; they describe lists and paragraphs
ok("no bullet points" not in HT and "no bullet points" not in SA, "user-facing help must not say no bullet points")
ok("blank line" in HT and "•" in HT, "help mentions lists and paragraph breaks")

ok(int(re.search(r"versionCode = (\d+)", GR).group(1)) >= 38, "version at least A038")
ok('versionName = "A038"' in GR or int(re.search(r"versionCode = (\d+)", GR).group(1)) >= 38,
   "A038 version name or later")

if fail:
    print("FAIL")
    for f in fail: print(" -", f)
    sys.exit(1)
print("PASS test_persona_save.py")
