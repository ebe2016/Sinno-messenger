/*
 * File: SetupScan.kt
 * Purpose: The "Check setup" self-scan: which things SINNOGRAM needs are missing or off (A033).
 * What it does: Pure check logic with no UI. scan(ctx) returns a list of Check(id, title, ok,
 *               required, detail, actions); each Action says what its button is called and which
 *               system screen or direct change it performs (SetupScanUi runs it). Checks:
 *               notification access, watching WhatsApp Business, AI key for the selected AI,
 *               battery / background limits, Auto-reply switch, notifications, Display over
 *               other apps, accessibility and the optional account. REQUIRED checks cannot be
 *               hidden; optional ones can be hidden per row ("Don't ask again") until the user
 *               runs Check setup by hand. AI key values are only ever judged here, never logged,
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
            rejected -> "$label did not accept the saved key. Add the key again."
            else -> "No usable AI key for $label (key $problem). SINNOGRAM cannot write replies without it." +
                (if (fallback.isNotEmpty()) " Right now it would fall back to ${fallback.joinToString(" / ") { aiLabel(it) }}." else "")
        }
        return Check("ai_key", "AI key for ${label}", ok, true, detail,
            if (ok) emptyList() else listOf(Action("Add AI key", Kind.ADD_AI_KEY)))
    }

    fun scan(ctx: Context): List<Check> {
        val prefs = Prefs(ctx)
        val out = ArrayList<Check>()

        // 1 + 2. Notification access (and the Android 13+ restricted-settings way out)
        val access = notificationAccess(ctx)
        val na = ArrayList<Action>()
        na.add(Action("Grant notification access", Kind.NOTIF_ACCESS))
        if (Build.VERSION.SDK_INT >= 33) na.add(Action("Allow restricted settings", Kind.RESTRICTED_SETTINGS))
        out.add(Check("notif_access", "Notification access", access, true,
            "This is how SINNOGRAM reads WhatsApp and WhatsApp Business messages. Without it nothing works." +
                (if (Build.VERSION.SDK_INT >= 33)
                    "\nIf the switch is greyed out (Android 13+, app installed from a file): tap Allow restricted settings, " +
                        "then ⋮ (top right) → Allow restricted settings, come back and tap Grant notification access."
                else ""),
            if (access) emptyList() else na))

        // 3. Watch WhatsApp Business (when installed)
        val hasBiz = installed(ctx, WAB)
        val hasWa = installed(ctx, WA)
        if (hasBiz) {
            val on = prefs.watchBusiness
            out.add(Check("watch_business", "Watch WhatsApp Business", on, true,
                "WhatsApp Business is installed, but SINNOGRAM is set not to watch it.",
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
        if (!battOk) ba.add(Action("Allow running in background", Kind.BATTERY_OPT))
        if (restricted) ba.add(Action("Open App info", Kind.APP_INFO))
        out.add(Check("battery", "Running in the background", battOk && !restricted, true,
            (if (!battOk) "Battery saver can stop SINNOGRAM while the screen is off, so customers get no reply.\n" else "") +
                (if (restricted) "Android has restricted SINNOGRAM in the background: open App info → Battery → Unrestricted.\n" else "") +
                "Samsung: Settings → Battery → Background usage limits → remove SINNOGRAM from Sleeping apps and Deep sleeping apps.",
            ba))

        // 6. Auto-reply switch (asked, never switched on without a tap)
        val autoOn = prefs.enabled
        out.add(Check("auto_reply", "Auto-reply switch", autoOn, false,
            "Auto-reply is off, so messages are only recorded and put on Waiting. Turn it on when you want SINNOGRAM to answer.",
            if (autoOn) emptyList() else listOf(Action("Turn on Auto-reply", Kind.AUTO_REPLY_ON))))

        // 7. Notifications (reuses NotifyPrompt's test)
        val notifOn = NotifyPrompt.notificationsOn(ctx)
        out.add(Check("notifications", "Notifications", notifOn, false,
            "Needed for update progress, the lock-screen status and opening the app from the floating icon.",
            if (notifOn) emptyList() else listOf(Action("Allow notifications", Kind.ALLOW_NOTIFICATIONS))))

        // 8. Display over other apps
        val over = FloatingBubble.canOverlay(ctx)
        out.add(Check("overlay", "Display over other apps", over, false,
            "Needed for the floating SINNOGRAM icon on top of WhatsApp.",
            if (over) emptyList() else listOf(Action("Allow display over other apps", Kind.OVERLAY))))

        // 9. Accessibility
        val acc = WaAccessibilityService.instance != null
        val aa = ArrayList<Action>()
        aa.add(Action("Open Accessibility settings", Kind.ACCESSIBILITY))
        if (Build.VERSION.SDK_INT >= 33) aa.add(Action("Allow restricted settings", Kind.RESTRICTED_SETTINGS))
        out.add(Check("accessibility", "Accessibility (optional)", acc, false,
            "Lets SINNOGRAM act on the chat that is open on screen." +
                (if (Build.VERSION.SDK_INT >= 33) "\nIf it is greyed out: Allow restricted settings (⋮ → Allow restricted settings)." else ""),
            if (acc) emptyList() else aa))

        // 10. Account
        val signed = try { AuthStore.signedIn(ctx) } catch (_: Exception) { false }
        out.add(Check("account", "SINNOGRAM account (optional)", signed, false,
            "Sign in to keep your account linked. SINNOGRAM works without it.",
            if (signed) emptyList() else listOf(Action("Sign in / Sign up", Kind.SIGN_IN))))

        // 11. A040: invite link is Recommended when the after-each-reply switch is on
        val inviteOn = prefs.checkInviteAfterReply
        val inviteMode = prefs.inviteIfNotJoined
        if (GroupInvitePolicy.needsInviteLink(inviteOn, inviteMode)) {
            val hasLink = prefs.groupInviteLink.trim().isNotEmpty()
            out.add(Check("invite_link", "Group invite link (recommended)", hasLink, false,
                "The switch to check SINNOVATE INSTITUTE GROUP 2 after each reply is on, but no invite link is saved, so SINNO cannot send an invite when the customer has not joined.",
                if (hasLink) emptyList() else listOf(Action("Add invite link", Kind.ADD_INVITE_LINK))))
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
