<!--
  File: README.md
  Purpose: How to build, install and use SINNO MESSENGER.
  Created: 2026-12-05
-->
# SINNOGRAM — A074

Android app that reads incoming WhatsApp / WhatsApp Business messages from their notifications
and replies with the AI you choose: **OpenAI (ChatGPT)**, **Claude (Anthropic)** or **Google Gemini**.

It uses the WhatsApp app's own **Reply** button in the notification. It is not an official
WhatsApp API, so Meta can still restrict or ban the number. Use it at your own risk.

## If Google Play Protect blocks the install
If Google Play Protect says **"App blocked"** or **"Unsafe app"**, tap **More details**, then **Install anyway**
(or **Install without scanning**). SINNOGRAM is safe; it is just not from the Play Store.

## Get the APK
Every push to `main` builds the app on GitHub (Actions → *Build APK*) and attaches
`SINNOGRAM_<version>.apk` to a release of that version in this private repo.

Public downloads and in-app updates come from **github.com/ebe2016/sinno-messenger-releases**.
The build copies each APK there automatically when the repo secret `RELEASES_TOKEN` is set
(a GitHub token allowed to write to that public repo).

To build it yourself instead, open this folder in Android Studio and choose *Build → Build APK*.

## Install on the phone (one time)
1. Open the APK and allow "Install unknown apps" for your browser or file manager.
2. Open **SINNOGRAM**, tap the **⚙ gear**, and under **Phone permissions** tap **Grant notification access**, then switch it on.
   - **Android 13 and newer:** if the switch is greyed out, go to *App info → ⋮ → Allow restricted settings*, then try again.
3. Tap **Allow running in background** so the battery saver does not stop it.
4. Tap the **⚙ gear** and add at least one API key. Use **Test** to check it, then tap **Save**.
5. Turn on **Auto-reply ON**.

Not sure what is missing? SINNOGRAM lists every unfinished step each time you open it (**Finish setting up SINNOGRAM**) with a button that jumps to the right screen. You can run it any time from ⚙ → **Phone permissions → Check setup** or the floating icon menu ☰ → **Check setup**.

## Suggest a feature (A074)
⚙ Settings → About → **💡 Suggest a feature** sends an idea (optional screenshot) to the "11 Feature requests" tab of the SINNOGRAM roadmap sheet through the Apps Script receiver "SINNOGRAM feature requests". One-time setup on GitHub: repo **Settings → Secrets and variables → Actions** → add `SINNOGRAM_FEATURE_URL` (the web app link ending in `/exec`) and `SINNOGRAM_FEATURE_TOKEN` (the code `setupToken` wrote to the receiver's log), then build again. Without them the screen says "Not set up in this build".

## Settings views and the 🔔 bell (A034)
- Under the search box: **View** = List, Cards (drag the card's ⠿ bar down for the next one) or Steps; **Sort** = Default or Unattended first; **Show only unattended**.
- Every section ends with **✔ Done** / **✖ Not now**; single choices are dropdowns.
- A red **🔔 number** in the title bar means an AI key or AI service is failing; tap it for Fix AI key / Test again. Test it with Settings → AI setup → **Simulate rejected key**.

## Instructions for the AI (A038)
The box in ⚙ → **AI setup** keeps unsaved typing if the screen redraws. Tap **Save** after you edit (it says "This is already the saved text" when nothing changed). The default text now allows a • or 1. 2. 3. list and a blank line between short paragraphs. If you had written your own instructions, they are not changed by this update — paste the new default over them if you want those rules.

## A047
Clearer Finish setting up SINNOGRAM dialog: why + numbered steps for every item; Accessibility starts with Allow restricted settings on Android 13+; single Recommended tag; "1 step left" / "2 steps left"; "Skip, don't show again"; Info-mode walkthrough on the dialog.

## A046
Clearer sign-in explanation (email code, optional mobile number, no password step) on the Sign in / Sign up card and in its Info-mode walkthrough. "Sending…" recovers if a request hangs.

## A045
Small ⚙ in each tab chip's corner and beside each Quick action; Waiting tab "Scan Waiting list" with progress bar, ✔/⏳/❓ badges, Continue and "Reply to all now"; activity log in SQLite and backed up to Supabase table `sinno_logs` (signed-in user, RLS). One-time setup: run `supabase/sinno_logs.sql` in the Supabase SQL editor.

## A044
WhatsApp Business auto-greetings no longer count as a reply (the customer's first message stays in Waiting); new Quick action "Scan unanswered chats" with a ⚙ panel; quiet-hours banner with a toggle link; quiet-hours messages are queued, not dropped.

## A043
A ⚙ beside each Quick actions button and under each tab heading (Quick actions, Officer, Waiting) opens that item's settings inline; tap again or ✔ Done to fold. Same settings as ⚙ → Settings.

## A041
- The Group 2 check runs right after a sent reply, even in quiet hours. A line on Quick actions shows what it did (joined / invited / waiting / skipped and why).
- **Quote the customer's message when it isn't the latest** (on by default, ⚙ → Auto-reply / Send mode). SINNO quotes the message it answers when newer messages are below it.
- With no chat in front, the reply buttons reopen your last WhatsApp chat ("Last chat: <name> – tap to use it").

## Check the group after each reply (A040)
A single switch, **Check SINNOVATE INSTITUTE GROUP 2 after each reply – invite if not joined**, sits at the top of ⚙ → **Group check** and as a row on **Quick actions**. When it is on, after a reply is actually sent to a 1-to-1 customer SINNO checks Groups in common for the default group. If they have already joined, they are marked and nothing more is sent. If not, you choose: send the invite link (the default for a new choice), try to add then send the link if that fails, or only mark Not joined. Each customer is invited once. If the invite link is empty, a warning asks you to add it, and Check setup lists it as recommended.

## Quick actions (A039)
**SINNO, reply to this chat**, **Reply now** and **Send course link** stay fully visible. If Accessibility is off, tapping one asks you to turn it on. If no chat is open, open a WhatsApp chat and tap again.

## Updating
⚙ → **App updates → Check for update**. The first time, Android asks you to turn on
*Allow from this source* for SINNOGRAM. After that each update is **Update → Install**.

## How it behaves
- **Human-like timing:** it waits a random reading time (20–90 s by default) and restarts the wait
  when more messages arrive. It then asks the AI and waits a typing time based on reply length.
- **One-to-one only by default.** Groups can be turned on with the ⚙ gear.
- **You take over:** if you reply yourself or open the chat, any pending reply is cancelled and
  that chat is paused (60 min by default).
- **Backup mode:** turn on *Cloud API bot is active on this number* while the coexistence bot is
  answering 0743640640. The app then only logs. Turn it off to let the app reply.
- **Limits:** quiet hours (22:00–07:00 by default), max 6 replies per chat per hour, plus
  ignore and reply-only lists.
- **Text only.** Photos and voice notes arrive as "📷 Photo" or "🎤 Voice message" and are answered as such.
  Messages are missed while that chat is open on screen. The phone must stay on and online.

## Customers waiting (ver003)
- **Unanswered** (home screen) lists every chat still waiting for a reply, newest first, with a
  **NEW** tag for customers the app has never seen answered, how long they waited and why the app did
  not reply. Buttons: **Let AI answer now** (while the WhatsApp notification is still there),
  **Draft reply** (AI writes a reply you can edit, then WhatsApp opens with it typed),
  **Open in WhatsApp**, **Mark handled**.
- **Import a WhatsApp chat:** in WhatsApp open the chat → ⋮ → More → **Export chat** → *Include media*
  → share to **SINNOGRAM**. The customer's messages after your last reply go on the Unanswered list.
- **Photos:** the AI sees photos from imported chats (with media) and, for live messages, the photo
  WhatsApp auto-downloads (⚙ → Photos; needs photo access and WhatsApp photo auto-download).

## ver004
- **Live course data:** the AI gets every published course from svt.ac.tz (duration, schedule,
  mode, fee, link), refreshed every 3 hours, plus your own notes (⚙ → Course information).
- **Officer to respond:** when the AI hands a chat to the Officer it is listed in its own tab
  (Unanswered → *Officer to respond*, and on the home screen). Tap **Done** when handled.
- **Tap to open:** names/numbers in the activity log and lists open that chat in WhatsApp.
- **Floating SINNOGRAM icon:** appears while WhatsApp is open (⚙ → Floating icon; needs
  *Display over other apps* and *Usage access*). Panel: auto-reply on/off, AI choice, Officer and
  Waiting lists, Draft reply / Pause AI for the latest chat, recent activity; drag handle, text
  size with Save size, full screen, minimize.

## ver005 – floating panel
- The earlier panel contents are now behind the ⚙ gear in the panel header, together with
  **Quick actions settings**: *Press Send automatically* (on by default) and show/hide for each action.
- Main area tabs: **⚡ Quick actions · Officer · Waiting**.
- Quick actions on the chat open in WhatsApp: **SINNO, reply to this chat**, **Send course link**,
  **Pause AI for this chat**, **Send to Officer list**, **Auto-reply ON/OFF**. They need *SINNO
  accessibility* (Android Settings → Accessibility → SINNOGRAM).
- Layouts: movable card, **half screen** (drag the ⠿ handle up/down to squeeze) and full screen;
  the card can be squeezed with the grip at its bottom-right corner.

## Files
| File | What it does |
|---|---|
| `WaListenerService.kt` | Reads notifications, applies the rules and timing, sends replies |
| `AiClient.kt` | Calls ChatGPT / Claude / Gemini, with fallback |
| `Prefs.kt` | All settings and their defaults |
| `ChatStore.kt` | Short chat history for the AI and the activity log |
| `MainActivity.kt` | Home screen: permissions, on/off, AI picker, log |
| `SettingsActivity.kt` | ⚙ Settings screen, including Check for update |
| `HomeLaunch.kt` | Opens the main screen from the floating icon via PendingIntent, with a "Tap to open" notification fallback (A024) |
| `BubbleCycle.kt` | Floating-icon cycle: icon → full screen → half-screen panel → icon (A026) |
| `App.kt` | Counts resumed activities so the icon knows if SINNOGRAM is in the foreground (A026) |
| `UpdateProgress.kt` | Shared install/update progress (spinner from tap, %, notification, FGS, Retry) (A027) |
| `UpdateInstallService.kt` | Foreground service that keeps the install-progress notification visible (A027) |
| `NotifyPrompt.kt` | In-app “Allow notifications for SINNOGRAM?” dialog when posting is blocked (A028) |
| `TabSettings.kt` | Maps each tab to its Settings sections; Profile holds app-wide settings (A025) |
| `ProviderConnect.kt` | Connect API: opens a provider key page, picks the key up from the clipboard, tests and saves it (A024) |
| `UnansweredActivity.kt` | Unanswered list and its buttons |
| `ImportActivity.kt` / `ChatImport.kt` | Receives and reads WhatsApp "Export chat" files |
| `ImageUtil.kt` | Shrinks photos for the AI and finds WhatsApp's auto-downloaded photos |
| `WaOpen.kt` | Opens a customer's chat in WhatsApp with a reply typed |
| `CourseData.kt` | Downloads the live course list from svt.ac.tz for the AI |
| `FloatingBubble.kt` | Floating SINNOGRAM icon and panel (also the full-screen launcher in A022) |
| `WaAccessibilityService.kt` | Reads the open WhatsApp chat and types/sends SINNO's reply |
| `Updater.kt` | Finds, downloads and installs new versions from the public releases repo |
| `UiKit.kt` | Shared look, title bar, text-size control |

API keys are stored only on the phone (app backup is disabled).
