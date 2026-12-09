#!/usr/bin/env python3
"""A061: "Instructions for the AI" Save gave no feedback (stayed green, no "Saved" message).
SectionSave now: reads the watched boxes again on tap, greys out after a real save, keeps "Saved ✓" on the button
and a line under it until the next edit, toasts "Saved ✓", clears theme tint. Used by every Save (Settings list,
cards, steps, search, gear panels, profile) because they all use SectionSave.button()."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/tz/sinnovate/messenger"
R = lambda n: (SRC / n).read_text()
FAILED = False
def ok(c, m):
    global FAILED
    print(("PASS " if c else "FAIL ") + m)
    if not c: FAILED = True

SS, SA, PR, AI, SV = R("SectionSave.kt"), R("SettingsActivity.kt"), R("Prefs.kt"), R("AiClient.kt"), R("SettingsViews.kt")

# model of the dirty / saved state
class S:
    def __init__(self, stored): self.saved = stored; self.current = stored; self.flash = False; self.status = ""
    def edit(self, t): self.current = t; self.flash = False; self.status = ""
    def tap(self, stored_after=None, write_ok=True):
        if self.current == self.saved: self.status = "This is already the saved text"; return "already"
        if not write_ok: return "error"
        self.saved = self.current if stored_after is None else stored_after
        self.flash = True; self.status = "Saved ✓"; return "saved"
    def label(self): return "Saved ✓" if self.flash and self.current == self.saved else "Save"
    def grey(self): return self.current == self.saved

a = S("old text")
ok(a.grey() and a.label() == "Save", "unchanged: grey Save")
a.edit("old text\nUse the role title only.")
ok(not a.grey(), "after editing: green (dirty)")
ok(a.tap() == "saved" and a.grey() and a.label() == "Saved ✓" and a.status == "Saved ✓", "tap Save: grey + Saved ✓ on the button and under it")
a.edit("old text\nUse the role title only.\nMore")
ok(not a.grey() and a.label() == "Save" and a.status == "", "editing again: green again, confirmation cleared")
b = S("same"); ok(b.tap() == "already" and b.status == "This is already the saved text", "tap with no change explains itself")
c = S("x"); c.edit("y"); ok(c.tap(write_ok=False) == "error" and not c.grey(), "failed write: stays green")

# long text with newlines is stored verbatim
long_text = ("Line one.\n\nLine two with • bullet.\n" * 400)
ok(len(long_text) > 10000 and "\n\n" in long_text, "long multi-line text sample")
ok('sp.edit().putString("system_prompt", written).commit()' in PR and 'str("system_prompt", DEFAULT_PROMPT) == written' in PR,
   "persona save writes with commit() and reads back; no trimming or newline stripping")
ok("prefs.systemPrompt +" in AI, "AiClient sends prefs.systemPrompt (the saved instructions) with every chat")

# Kotlin wiring
ok("syncFromInputs()" in SS and "inputs[key] = input" in SS, "Kotlin: the boxes are read again when Save is tapped")
ok('b.text = if (flashSaved && !dirty) "Saved ✓" else "Save"' in SS, "Kotlin: button says Saved ✓ while saved and unchanged")
ok("postDelayed(clearFlash" not in SS, "Kotlin: the Saved ✓ text is no longer cleared after 1.2 s")
ok('showStatus("Saved ✓", ok = true)' in SS and 'Toast.makeText(ctx, "Saved ✓"' in SS, "Kotlin: inline line under Save + toast 'Saved ✓'")
ok("b.backgroundTintList = null" in SS and "b.stateListAnimator = null" in SS, "Kotlin: theme tint cannot keep the button green")
ok("parent.indexOfChild(b) + 1" in SS and "onViewAttachedToWindow" in SS, "Kotlin: the status line is placed right under the Save button")
ok("setOnClickListener { saveNow(alreadySaved, onSave) }" in SS, "Kotlin: Save button uses the shared save path")
ok("save.performClick()" in SV, "Kotlin: ✔ Done presses the same Save button (same path)")

# every text-setting Save uses SectionSave.button
n = sum(t.read_text().count(".button(") for t in SRC.glob("*.kt") if "SectionSave" in t.read_text() and t.name != "SectionSave.kt")
ok(n >= 10, f"SectionSave.button() is used by the settings sections ({n} calls)")
ok("personaSave.button(alreadySaved = SectionSave.ALREADY_PROMPT)" in SA and "prefs.setSystemPromptNow(typed)" in SA, "persona Save writes through setSystemPromptNow")
# both places the persona block is built use the same function
ok(SA.count("addPersonaBlock(") == 3, "one persona block for AI setup and for the standalone How-the-AI-should-reply card")
if FAILED: sys.exit(1)
print("OK")
