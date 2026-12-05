/*
 * File: WaAccessibilityService.kt
 * Purpose: Lets SINNO MESSENGER work on the WhatsApp chat that is open on screen.
 * What it does: Only for WhatsApp and WhatsApp Business. When asked by the floating icon, it reads
 *               the open chat's name and the messages visible on screen (yours on the right, the
 *               customer's on the left), writes SINNO's reply into WhatsApp's message box and,
 *               if "Press Send automatically" is on, taps WhatsApp's Send button. It does nothing
 *               by itself in the background.
 * Created: 2026-12-05 (ver005)
 */
package tz.sinnovate.messenger

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class WaAccessibilityService : AccessibilityService() {

    companion object {
        // The running service (null when Accessibility is off)
        @Volatile
        var instance: WaAccessibilityService? = null
    }

    // What is on screen: which app, chat name, and messages (mine = sent by you / SINNO)
    data class OpenChat(val pkg: String, val name: String, val messages: List<Pair<Boolean, String>>)

    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* nothing automatic */ }
    override fun onInterrupt() {}

    // [P001] The root of the WhatsApp window that is on screen (not our floating panel)
    private fun waRoot(): AccessibilityNodeInfo? {
        try {
            for (w in windows) {
                val r = w.root ?: continue
                val p = r.packageName?.toString()
                if (p == WaListenerService.WA || p == WaListenerService.WAB) return r
            }
        } catch (_: Exception) { }
        val r = rootInActiveWindow ?: return null
        val p = r.packageName?.toString()
        return if (p == WaListenerService.WA || p == WaListenerService.WAB) r else null
    }

    private fun byId(root: AccessibilityNodeInfo, pkg: String, id: String): List<AccessibilityNodeInfo> =
        try { root.findAccessibilityNodeInfosByViewId("$pkg:id/$id") ?: emptyList() } catch (_: Exception) { emptyList() }

    // [P002] Read the open chat; null when WhatsApp is not showing a chat
    fun readOpenChat(): OpenChat? {
        val root = waRoot() ?: return null
        val pkg = root.packageName.toString()
        val name = byId(root, pkg, "conversation_contact_name").firstOrNull()?.text?.toString()
            ?: return null
        val width = resources.displayMetrics.widthPixels
        val msgs = byId(root, pkg, "message_text").mapNotNull { n ->
            val t = n.text?.toString()?.trim() ?: return@mapNotNull null
            if (t.isEmpty()) return@mapNotNull null
            val r = Rect(); n.getBoundsInScreen(r)
            Pair(r.centerX() > width / 2, t)          // right side = sent by you
        }
        return OpenChat(pkg, name.trim(), msgs.takeLast(15))
    }

    // [P003] Put text in WhatsApp's message box; optionally tap Send. Result goes to onDone.
    fun fillAndSend(text: String, pressSend: Boolean, onDone: (String) -> Unit) {
        val root = waRoot() ?: return onDone("Open the chat in WhatsApp first")
        val pkg = root.packageName.toString()
        val box = byId(root, pkg, "entry").firstOrNull()
            ?: return onDone("WhatsApp's message box was not found")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        box.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            return onDone("Could not type into WhatsApp")
        if (!pressSend) return onDone("Reply written – check it and tap Send")

        // The Send button appears once there is text; give WhatsApp a moment
        main.postDelayed({
            val r2 = waRoot()
            val send = r2?.let { byId(it, pkg, "send").firstOrNull() ?: findByDescription(it, listOf("Send", "Tuma")) }
            if (send != null && send.performAction(AccessibilityNodeInfo.ACTION_CLICK)) onDone("Sent")
            else onDone("Reply written – tap Send (Send button not found)")
        }, 450)
    }

    private fun findByDescription(n: AccessibilityNodeInfo, words: List<String>): AccessibilityNodeInfo? {
        val d = n.contentDescription?.toString()
        if (d != null && words.any { d.equals(it, true) } && n.isClickable) return n
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            findByDescription(c, words)?.let { return it }
        }
        return null
    }

    // ---------------- Group check (ver009) ----------------

    fun clickContactName(): Boolean {
        val root = waRoot() ?: return false
        val pkg = root.packageName.toString()
        val name = byId(root, pkg, "conversation_contact_name").firstOrNull() ?: return false
        return name.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    // Visible text and descriptions on the WhatsApp window, lowercased
    fun screenWords(): String {
        val root = waRoot() ?: return ""
        val sb = StringBuilder()
        collectText(root, sb)
        return sb.toString().lowercase()
    }

    private fun collectText(n: AccessibilityNodeInfo, sb: StringBuilder) {
        n.text?.let { sb.append(' ').append(it) }
        n.contentDescription?.let { sb.append(' ').append(it) }
        for (i in 0 until n.childCount) n.getChild(i)?.let { collectText(it, sb) }
    }

    // First node whose text or description contains any of the phrases (case-insensitive)
    fun findPhrase(phrases: List<String>, clickableOnly: Boolean = false): AccessibilityNodeInfo? {
        val root = waRoot() ?: return null
        return findPhraseIn(root, phrases.map { it.lowercase() }, clickableOnly)
    }

    private fun findPhraseIn(n: AccessibilityNodeInfo, phrases: List<String>, clickableOnly: Boolean): AccessibilityNodeInfo? {
        val blob = listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).joinToString(" ").lowercase()
        if (blob.isNotBlank() && phrases.any { blob.contains(it) } && (!clickableOnly || n.isClickable || n.isEnabled)) {
            var click = n
            if (!click.isClickable) {
                // climb to a clickable parent
                // AccessibilityNodeInfo has no parent getter on all APIs; search from root instead
                return n
            }
            return click
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            findPhraseIn(c, phrases, clickableOnly)?.let { return it }
        }
        return null
    }

    fun clickPhrase(phrases: List<String>): Boolean {
        val n = findPhrase(phrases) ?: return false
        return clickNode(n)
    }

    fun clickNode(n: AccessibilityNodeInfo): Boolean {
        if (n.isClickable) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        var p: AccessibilityNodeInfo? = n
        // Walk up via refresh of parent is not reliable; try ACTION_CLICK anyway then search clickable ancestor from root by bounds
        if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val r = Rect()
        n.getBoundsInScreen(r)
        val root = waRoot() ?: return false
        return clickAt(root, r)
    }

    private fun clickAt(n: AccessibilityNodeInfo, r: Rect): Boolean {
        if (n.isClickable) {
            val b = Rect(); n.getBoundsInScreen(b)
            if (b.contains(r.centerX(), r.centerY()) || r.contains(b.centerX(), b.centerY())) {
                if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            if (clickAt(c, r)) return true
        }
        return false
    }

    // Scroll the main list forward; true if a scroll happened
    fun scrollForward(): Boolean {
        val root = waRoot() ?: return false
        return scrollIn(root)
    }

    private fun scrollIn(n: AccessibilityNodeInfo): Boolean {
        if (n.isScrollable && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            if (scrollIn(c)) return true
        }
        return false
    }

    // Look at the row that contains the group name: enabled? already-a-member wording nearby?
    fun groupRowState(group: String): String? {
        val root = waRoot() ?: return null
        return rowState(root, group.lowercase())
    }

    private fun rowState(n: AccessibilityNodeInfo, group: String): String? {
        val blob = listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).joinToString(" ").lowercase()
        if (blob.contains(group)) {
            val already = listOf("already in group", "already a member", "already a participant",
                "tayari yuko", "yupo kwenye kikundi", "already added")
            if (already.any { blob.contains(it) } || !n.isEnabled) return "already"
            return if (n.isClickable || n.isEnabled) "ok" else "already"
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            rowState(c, group)?.let { return it }
        }
        return null
    }
}
