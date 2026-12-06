A026 – the floating icon cycles through full screen, a half-screen panel, and the icon only.

Tap the floating icon to walk through three states, decided from the real situation each time (not a stored counter), so Back or Home cannot get it out of sync:

• Icon only → opens SINNOGRAM full screen (MainActivity, the same A024 PendingIntent path and "Tap to open" notification fallback).
• Full screen (a SINNOGRAM activity is resumed) → the task is sent behind with moveTaskToBack (for example back to WhatsApp). The same panel UI and current tab then appear as a half-screen overlay over that app. The saved window-size preference is not changed; only this cycle step uses half. The floating icon stays on top so it can be tapped again.
• Half-screen panel showing (activity not in front) → the panel closes and only the icon remains. The activity stays in the back. Auto-reply, the listener, waiting chats, timers and other background work are not stopped, paused or reset.

From the half-screen panel, an "Expand to full screen" control in the header, or a double-tap on the header, restores the full-screen app (the same as the first tap of the cycle).

Foreground is tracked with a resumed-activity counter on the Application (ActivityLifecycleCallbacks), not usage stats. The icon stays visible while SINNOGRAM is in front (fit() already treated our own package as FULL; the resumed counter now confirms it). Taps closer than 300 ms, and a tap while the full-screen activity is still mid-launch, are ignored so the cycle cannot skip a step. Drag, drag-to-X and the long-press rule (a press longer than 0.5 s without moving is not a tap) are unchanged.

Help for the icon is "Tap: open full screen → half screen → close". tools/test_bubble_cycle.py covers the state decision, debounce and mid-launch guard.

Reply delay remains 10 seconds to 1 minute. Package id and signing key are unchanged, so this install goes over the top. The release file is SINNOGRAM_A026.apk (exactly one APK). Old clients, including A019, still see it as newer.
