/*
 * File: SetupScan.kt
 * Purpose: The "Check setup" self-scan: which things SINNOGRAM needs are missing or off (A033).
 * What it does: Pure check logic with no UI. scan(ctx) returns a list of Check(id, title, ok,
 *               required, detail, actions); each Action says what its button is called and which
 *               system screen or direct change it performs (SetupScanUi runs it). Checks:
 *               notification access, watching WhatsApp Business, AI key for the selected AI,
 *               battery / background limits, Auto-reply switch, notifications, Display over
 *               other apps, accessibility and the optional account. REQUIRED checks cannot be
 *               hidden; optional ones can be hidden per row ("Skip, don't show again") until the user
 *               runs Check setup by hand. A047: each incomplete row says why it is needed and
 *               gives numbered steps; Accessibility (and notification access) on Android 13+
 *               starts with Allow restricted settings; titles use a single Recommended tag. AI key values are only ever judged here, never logged,
 *               shown or stored; a background "Test key" (ProviderConnect.test) runs at most once
 *               per hour per key and only the verdict is cached.
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import java.util.concurrent.Executors

object SetupScan {

    // What a button does (SetupScanUi.perform)
    enum class Kind {
        NOTIF_ACCESS, RESTRICTED_SETTINGS, WATCH_BUSINESS_ON, AUTO_REPLY_ON, BATTERY_OPT, APP_INFO,
        OVERLAY, ACCESSIBILITY, SIGN_IN, ADD_AI_KEY, ALLOW_NOTIFICATIONS, ADD_INVITE_LINK
    }

    data class Action(val label: String, val kind: Kind)

    data class Check(
        val id: String,
        val title: String,
        val ok: Boolean,
        val required: Boolean,
        val detail: String = "",
        val actions: List<Action> = emptyList(),
        val note: String = ""        // shown for ok rows that carry information (e.g. no WhatsApp installed)
    )

    const val WA = "com.whatsapp"
    const val WAB = "com.whatsapp.w4b"
    private const val SP = "sinno_setup_scan"
    private const val KEY_TEST_EVERY_MS = 60L * 60L * 1000L
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    // ---- pure helpers (mirrored in tools/test_setup_scan.py) ----

    // "1 step left" / "2 steps left" — never a slash-s after step
    fun stepsLeft(n: Int): String = if (n == 1) "1 step left" else "$n steps left"

    // Sideloaded apps on Android 13+ (API 33): the Accessibility / notification-listener
    // switches stay greyed out until Allow restricted settings is turned on in App info.
    fun usesRestrictedSettings(): Boolean = Build.VERSION.SDK_INT >= 33

    const val SKIP_LABEL = "Skip, don't show again"
    const val KEEP_OFF_LABEL = "Keep off"
    fun hideLabel(id: String): String = if (id == "auto_reply") KEEP_OFF_LABEL else SKIP_LABEL

    const val WHY_ACCESSIBILITY =
        "Needed so SINNOGRAM can auto-reply on the chat that is open on screen, swipe-to-quote a customer's message, and run group checks."
    const val STEPS_RESTRICTED =
        "1. Tap “Step 1: Allow restricted settings”. App info opens. Tap ⋮ (top right) → Allow restricted settings, then confirm with your PIN or fingerprint."
    const val STEPS_ACCESSIBILITY_2 =
        "2. Come back, tap “Step 2: Turn on Accessibility”. Open Installed apps → SINNOGRAM → switch On → Allow."
    const val STEPS_ACCESSIBILITY_ONLY =
        "1. Tap “Turn on Accessibility”. Open Installed apps → SINNOGRAM → switch On → Allow."
    const val WHY_ACCOUNT =
        "Sign in so your activity log can be backed up and will survive a reinstall or a new phone, and so you stay signed in on this phone. SINNOGRAM still works if you skip this."
    const val STEPS_ACCOUNT =
        "1. Tap “Sign in / Sign up”.\n2. Enter a valid email and, if you want, a mobile number. A 6-digit code is sent to your email; use it to sign in (or use Sign in with Google)."
    const val WHY_NOTIF_ACCESS =
        "This is how SINNOGRAM reads WhatsApp and WhatsApp Business messages. Without it, nothing works."
    const val STEPS_NOTIF_2 =
        "2. Come back, tap “Step 2: Grant notification access” and turn the SINNOGRAM switch On."
    const val STEPS_NOTIF_ONLY =
        "1. Tap “Grant notification access” and turn the SINNOGRAM switch On."

    fun accessibilityDetail(): String =
        WHY_ACCESSIBILITY + "\n\n" + if (usesRestrictedSettings()) STEPS_RESTRICTED + "\n" + STEPS_ACCESSIBILITY_2 else STEPS_ACCESSIBILITY_ONLY

    fun accessibilityActions(): List<Action> {
        val aa = ArrayList<Action>()
        if (usesRestrictedSettings()) {
            aa.add(Action("Step 1: Allow restricted settings", Kind.RESTRICTED_SETTINGS))
            aa.add(Action("Step 2: Turn on Accessibility", Kind.ACCESSIBILITY))
        } else {
            aa.add(Action("Turn on Accessibility", Kind.ACCESSIBILITY))
        }
        return aa
    }

    fun notifAccessDetail(): String =
        WHY_NOTIF_ACCESS + "\n\n" + if (usesRestrictedSettings()) STEPS_RESTRICTED + "\n" + STEPS_NOTIF_2 else STEPS_NOTIF_ONLY

    fun notifAccessActions(): List<Action> {
        val na = ArrayList<Action>()
        if (usesRestrictedSettings()) {
            na.add(Action("Step 1: Allow restricted settings", Kind.RESTRICTED_SETTINGS))
            na.add(Action("Step 2: Grant notification access", Kind.NOTIF_ACCESS))
        } else {
            na.add(Action("Grant notification access", Kind.NOTIF_ACCESS))
        }
        return na
    }


    // null = the key looks usable; otherwise a short reason. Never includes the key itself.
    fun keyProblem(key: String?): String? {
        val k = key ?: return "missing"
        if (k.isBlank()) return "missing"
        val t = k.trim()
        if (t.any { it.isWhitespace() }) return "contains spaces"
        if (t.length < 20) return "too short"
        val l = t.lowercase()
        val placeholders = listOf("your", "xxx", "placeholder", "api_key", "apikey", "sk-...", "...", "<", ">",
            "example", "paste", "insert", "changeme", "todo")
        if (placeholders.any { l.contains(it) }) return "placeholder"
        return null
    }

    fun aiLabel(p: String) = AiClient.label(p)

    // ---- the scan ----

    fun installed(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getPackageInfo(pkg, 0); true
    } catch (_: Exception) { false }

    fun notificationAccess(ctx: Context): Boolean {
        val list = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return list.contains(ctx.packageName)
    }

    fun backgroundRestricted(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        return try {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isBackgroundRestricted
        } catch (_: Exception) { false }
    }

    fun ignoringBattery(ctx: Context): Boolean = try {
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
    } catch (_: Exception) { true }

    fun listenerComponent(ctx: Context): String = ComponentName(ctx, WaListenerService::class.java).flattenToString()

    // The AI the auto-reply engine asks first, and whether its key is usable
    fun aiKeyCheck(ctx: Context, prefs: Prefs): Check {
        val p = prefs.provider
        val problem = keyProblem(prefs.apiKey(p))
        val label = aiLabel(p)
        val rejected = problem == null && keyRejected(ctx, p, prefs.apiKey(p))
        val ok = problem == null && !rejected
        val fallback = if (prefs.fallback)
            AiClient.PROVIDERS.filter { it != p && keyProblem(prefs.apiKey(it)) == null } else emptyList()
        val detail = when {
            ok -> ""
            rejected -> "$label did not accept the saved key. Add the key again.\n\n1. Tap “Add AI key”.\n2. Paste a working key for $label and Save."
            else -> "No usable AI key for $label (key $problem). SINNOGRAM cannot write replies without it." +
                (if (fallback.isNotEmpty()) " Right now it would fall back to ${fallback.joinToString(" / ") { aiLabel(it) }}." else "") +
                "\n\n1. Tap “Add AI key”.\n2. Paste your key for $label and Save."
        }
        return Check("ai_key", "AI key for ${label}", ok, true, detail,
            if (ok) emptyList() else listOf(Action("Add AI key", Kind.ADD_AI_KEY)))
    }

    fun scan(ctx: Context): List<Check> {
        val prefs = Prefs(ctx)
        val out = ArrayList<Check>()

        // 1 + 2. Notification access (Android 13+: Allow restricted settings first)
        val access = notificationAccess(ctx)
        out.add(Check("notif_access", "Notification access", access, true,
            notifAccessDetail(), if (access) emptyList() else notifAccessActions()))

        // 3. Watch WhatsApp Business (when installed)
        val hasBiz = installed(ctx, WAB)
        val hasWa = installed(ctx, WA)
        if (hasBiz) {
            val on = prefs.watchBusiness
            out.add(Check("watch_business", "Watch WhatsApp Business", on, true,
                "WhatsApp Business is installed on this phone, but SINNOGRAM is set not to watch it, so Business chats will not be read or answered.\n\n1. Tap “Turn on” to start watching WhatsApp Business.",
                if (on) emptyList() else listOf(Action("Turn on", Kind.WATCH_BUSINESS_ON))))
        }
        if (!hasBiz && !hasWa) {
            out.add(Check("wa_missing", "WhatsApp installed", true, false,
                note = "ℹ Neither WhatsApp nor WhatsApp Business is installed on this phone."))
        }

        // 4. AI key
        out.add(aiKeyCheck(ctx, prefs))

        // 5. Battery / background
        val battOk = ignoringBattery(ctx)
        val restricted = backgroundRestricted(ctx)
        val ba = ArrayList<Action>()
        var step = 1
        if (!battOk) { ba.add(Action("Step $step: Allow running in the background", Kind.BATTERY_OPT)); step++ }
        if (restricted) { ba.add(Action("Step $step: Open App info", Kind.APP_INFO)); step++ }
        out.add(Check("battery", "Running in the background", battOk && !restricted, true,
            buildString {
                append("Battery saver or a background limit can stop SINNOGRAM while the screen is off, so customers get no reply.\n")
                var n = 1
                if (!battOk) { append("\n$n. Tap “Allow running in the background” and allow it."); n++ }
                if (restricted) { append("\n$n. Tap “Open App info” → Battery → Unrestricted."); n++ }
                append("\n\nSamsung: Settings → Battery → Background usage limits → remove SINNOGRAM from Sleeping apps and Deep sleeping apps.")
            },
            ba))

        // 6. Auto-reply switch (asked, never switched on without a tap)
        val autoOn = prefs.enabled
        out.add(Check("auto_reply", "Auto-reply", autoOn, false,
            "Auto-reply is off, so messages are only recorded and put on Waiting. Turn it on when you want SINNOGRAM to answer customers automatically.\n\n1. Tap “Turn on Auto-reply”.",
            if (autoOn) emptyList() else listOf(Action("Turn on Auto-reply", Kind.AUTO_REPLY_ON))))

        // 7. Notifications (reuses NotifyPrompt's test)
        val notifOn = NotifyPrompt.notificationsOn(ctx)
        out.add(Check("notifications", "Notifications", notifOn, false,
            "Needed so you can see update progress, the lock-screen status, and open the app from the floating icon.\n\n1. Tap “Allow notifications” and allow them.",
            if (notifOn) emptyList() else listOf(Action("Allow notifications", Kind.ALLOW_NOTIFICATIONS))))

        // 8. Display over other apps
        val over = FloatingBubble.canOverlay(ctx)
        out.add(Check("overlay", "Display over other apps", over, false,
            "Needed for the floating SINNOGRAM icon on top of WhatsApp, so you can reply without leaving the chat.\n\n1. Tap “Allow display over other apps”.\n2. Turn the SINNOGRAM switch On, then come back.",
            if (over) emptyList() else listOf(Action("Allow display over other apps", Kind.OVERLAY))))

        // 9. Accessibility (Android 13+: Allow restricted settings first; hide that step on older Android)
        val acc = WaAccessibilityService.instance != null
        out.add(Check("accessibility", "Accessibility", acc, false,
            accessibilityDetail(), if (acc) emptyList() else accessibilityActions()))

        // 10. Account
        val signed = try { AuthStore.signedIn(ctx) } catch (_: Exception) { false }
        out.add(Check("account", "SINNOGRAM account", signed, false,
            "$WHY_ACCOUNT\n\n$STEPS_ACCOUNT",
            if (signed) emptyList() else listOf(Action("Sign in / Sign up", Kind.SIGN_IN))))

        // 11. A040: invite link is Recommended when the after-each-reply switch is on
        val inviteOn = prefs.checkInviteAfterReply
        val inviteMode = prefs.inviteIfNotJoined
        if (GroupInvitePolicy.needsInviteLink(inviteOn, inviteMode)) {
            val hasLink = prefs.groupInviteLink.trim().isNotEmpty()
            out.add(Check("invite_link", "Group invite link", hasLink, false,
                "The switch to check SINNOVATE INSTITUTE GROUP 2 after each reply is on, but no invite link is saved, so SINNO cannot send an invite when the customer has not joined.\n\n1. Tap “Add invite link”.\n2. Paste the group invite link and Save.",
                if (hasLink) emptyList() else listOf(Action("Add invite link", Kind.ADD_INVITE_LINK))))
        }

        // 12. A060: Claude for Reply review – optional, listed only when the user turned review on without a Claude key
        if (ReplyReviewLogic.setupNeedsClaude(prefs.reviewSwitch, prefs.apiKey("claude").isNotBlank())) {
            out.add(Check("review_claude", "Claude for Reply review (optional)", false, false,
                "Reply review is on, but no Claude key is saved, so sent replies are not reviewed and no daily report is made.\n\n1. Tap “Connect Claude in AI setup” and connect Claude (Anthropic).\n2. Or turn Reply review off in AI jobs.",
                listOf(Action("Connect Claude in AI setup", Kind.ADD_AI_KEY))))
        }

        return out
    }

    // ---- hidden optional rows ----

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun isHidden(ctx: Context, c: Check): Boolean = !c.required && sp(ctx).getBoolean("hide_" + c.id, false)
    fun hide(ctx: Context, id: String) { sp(ctx).edit().putBoolean("hide_$id", true).apply() }
    fun unhideAll(ctx: Context) {
        val e = sp(ctx).edit()
        sp(ctx).all.keys.filter { it.startsWith("hide_") }.forEach { e.remove(it) }
        e.apply()
    }

    // Rows to show in the reminder: failing and not hidden
    fun incomplete(ctx: Context, checks: List<Check>): List<Check> =
        checks.filter { !it.ok && !isHidden(ctx, it) }

    // ---- background "Test key" (cached, at most once an hour per key; verdict only) ----

    private fun fp(p: String, key: String) = p + ":" + key.trim().hashCode()

    // A034: "Test again" in the 🔔 list worked: forget an old "rejected" verdict
    fun clearRejected(ctx: Context) { sp(ctx).edit().remove("key_bad").apply() }

    fun keyRejected(ctx: Context, p: String, key: String): Boolean {
        val s = sp(ctx)
        return s.getString("key_bad", "") == fp(p, key)
    }

    // Starts the test when the key looks fine, was never verified and was not tested in the last hour.
    // onChanged runs on the main thread only when the verdict says the key is rejected (or accepted after being rejected).
    fun maybeTestKey(ctx: Context, onChanged: () -> Unit) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val p = prefs.provider
        val key = prefs.apiKey(p)
        if (keyProblem(key) != null) return
        val fingerprint = fp(p, key)
        val s = sp(app)
        if (prefs.keyVerified(p) && s.getString("key_bad", "") != fingerprint) return
        val now = System.currentTimeMillis()
        if (s.getString("key_tested", "") == fingerprint && now - s.getLong("key_tested_at", 0L) < KEY_TEST_EVERY_MS) return
        s.edit().putString("key_tested", fingerprint).putLong("key_tested_at", now).apply()
        io.execute {
            val err = try { ProviderConnect.test(p, key.trim()) } catch (_: Exception) { "Could not reach" }
            val e = sp(app).edit()
            var changed = false
            if (err == null) {
                if (sp(app).getString("key_bad", "") == fingerprint) changed = true
                e.remove("key_bad")
                try { Prefs(app).setKeyVerified(p, true) } catch (_: Exception) { }
            } else if (err.contains("did not accept")) {
                e.putString("key_bad", fingerprint)
                changed = true
            }
            e.apply()
            if (changed) AiAlerts.changed()   // A034: the 🔔 bell shows / drops the rejected key
            if (changed) main.post { onChanged() }
        }
    }
}
