A021 – drag the floating icon to close it, and open it again from the app.

Drag the floating SINNO icon (once it has moved past a short slide) and a round close target (an X) appears near the bottom centre of the screen. That target is in its own overlay and does not steal touches. When the icon comes within about 80 dp it snaps to the target, the target grows, and the phone gives a short vibration. Let go there to close the floater: the icon and panel hide, and they stay hidden across screen-on, unlock, update checks and service restarts, until you choose to open them again. Let go anywhere else and the target disappears, leaving the icon where you dropped it (it still snaps to the nearest side). A short message confirms: "Floating icon closed. Open SINNO to show it again."

Auto-replies keep working while the floater is closed. They run in the notification listener, independently of the overlay, so SINNO does not stop that service when you close the icon.

When you open SINNO from the launcher and the floater is closed, a clear "Open floating icon" card sits near the top of the home screen. It brings the icon back (and asks for Display over other apps if that permission is missing). The same control is a "Show floating icon" switch in Settings → Text size & display (and still in the Floating icon section). You can also long-press the SINNO MESSENGER launcher icon and choose "Open floating icon".

Reply-delay defaults are unchanged (10 seconds to 1 minute). Updating from older versions: A021 has versionCode 21 and the release tag A021, so copies of ver017, A018, A019 and A020 see it as newer through Check for update and can install over the top with no reinstall.
