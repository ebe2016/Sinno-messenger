/*
 * File: WaAccessibilityService.kt
 * Purpose: Lets SINNO MESSENGER work on the WhatsApp chat that is open on screen.
 * What it does: Reads chats only for WhatsApp and WhatsApp Business. (A018: it also notes the package
 *               name of whichever window comes to the front, never its content, so the floating
 *               icon can step aside for the screenshot preview, the installer and other apps.) When asked by the floating icon, it reads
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
import android.view.accessibility.AccessibilityWindowInfo

class WaAccessibilityService : AccessibilityService() {

    companion object {
        // The running service (null when Accessibility is off)
        @Volatile
        var instance: WaAccessibilityService? = null

        // A018: called (on the main thread) whenever a window opens or changes, so the floating
        // icon can step aside at once when another app or system window comes to the front
        @Volatile
        var onWindowChange: (() -> Unit)? = null
    }

    // A018: which app window is in front (only its package and class name are kept, never content)
    @Volatile private var realPkg: String? = null
    @Volatile private var realClass: String? = null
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val type = e.eventType
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = e.packageName?.toString()?.lowercase()
            if (pkg != null) recordWindow(pkg, e.className?.toString())
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            try { onWindowChange?.invoke() } catch (_: Exception) { }
            try { WaListenerService.instance?.onOpenChatMaybeChanged() } catch (_: Exception) { }
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            try { WaListenerService.instance?.onOpenChatMaybeChanged() } catch (_: Exception) { }
        }
    }

    private fun recordWindow(pkg: String, cls: String?) {
        val own = packageName.lowercase()
        if (pkg == own) {
            // our own screens count; our floating panel/icon (not an Activity) does not
            if (cls != null && cls.endsWith("Activity")) { realPkg = pkg; realClass = cls }
        } else if (pkg == "com.android.systemui" || pkg.endsWith(".systemui")) {
            // A019: shade, toasts, status bar and screenshot toolbar are transient. They must
            // not be treated as the app in front and must not start a sticky hide.
        } else if (pkg.contains("inputmethod") || pkg.contains("keyboard") || pkg.contains("honeyboard")) {
            // keyboards do not change which app is in front
        } else {
            realPkg = pkg
            realClass = cls
        }
    }

    // The app window last seen in front (lower-case package name), or null if none seen yet
    fun currentPkg(): String? = realPkg
    fun currentClass(): String? = realClass

    // A019: only a genuine blocking dialog (installer, permission, share sheet) counts.
    // Status bar, nav bar, toasts, the notification shade and the screenshot toolbar do not.
    fun systemUiBlocking(): Boolean = false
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

    // True when a WhatsApp / WhatsApp Business window is the active (or focused) one
    fun whatsAppInFront(): Boolean {
        try {
            for (w in windows) {
                val p = try { w.root?.packageName?.toString() } catch (_: Exception) { null }
                if (p != WaListenerService.WA && p != WaListenerService.WAB) continue
                if (w.isActive || w.isFocused) return true
                if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) return true
            }
        } catch (_: Exception) { }
        return false
    }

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

    // Text currently in WhatsApp's message box (empty string if the box is blank)
    fun entryText(): String? {
        val root = waRoot() ?: return null
        val pkg = root.packageName.toString()
        val box = byId(root, pkg, "entry").firstOrNull() ?: return null
        return box.text?.toString() ?: ""
    }

    // Best-effort: the open conversation looks like a WhatsApp group, not a 1-to-1 chat
    fun isLikelyGroupChat(): Boolean {
        val words = screenWords()
        val hints = listOf(
            "tap here for group info", "group info", "info ya kikundi",
            "participants", "members", "washiriki", "you were added", "uliongezwa"
        )
        if (hints.any { words.contains(it) }) return true
        val root = waRoot() ?: return false
        val pkg = root.packageName.toString()
        val status = byId(root, pkg, "conversation_contact_status").firstOrNull()?.text?.toString()?.lowercase()
            ?: byId(root, pkg, "conversation_contact_online").firstOrNull()?.text?.toString()?.lowercase()
            ?: ""
        if (status.contains("participant") || status.contains("member") || status.contains("washiriki")) return true
        return false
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

    // ---------------- Group check, ver012 ----------------

    private class TextNode(val text: String, val top: Int, val left: Int)

    // Visible texts of the WhatsApp window in reading order (top to bottom, then left to right)
    fun visibleTexts(): List<String> {
        val root = waRoot() ?: return emptyList()
        val out = mutableListOf<TextNode>()
        collectNodes(root, out)
        return out.sortedWith(compareBy({ it.top }, { it.left })).map { it.text }.distinct()
    }

    private fun collectNodes(n: AccessibilityNodeInfo, out: MutableList<TextNode>) {
        val t = (n.text ?: n.contentDescription)?.toString()?.trim()
        if (!t.isNullOrEmpty() && n.isVisibleToUser) {
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) out.add(TextNode(t, r.top, r.left))
        }
        for (i in 0 until n.childCount) n.getChild(i)?.let { collectNodes(it, out) }
    }

    // Click the node, or the nearest clickable ancestor, or whatever is clickable at its position
    private fun clickWithParents(n: AccessibilityNodeInfo): Boolean {
        var p: AccessibilityNodeInfo? = n
        var hops = 0
        while (p != null && hops < 7) {
            if (p.isClickable && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            p = p.parent
            hops++
        }
        return clickNode(n)
    }

    private fun findNorm(n: AccessibilityNodeInfo, want: String): AccessibilityNodeInfo? {
        val t = n.text?.toString() ?: n.contentDescription?.toString()
        if (t != null && n.isVisibleToUser && GroupFlow.norm(t) == want) return n
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            findNorm(c, want)?.let { return it }
        }
        return null
    }

    // A row whose whole text equals the name (emoji/punctuation ignored); never My status
    fun hasRowExact(name: String): Boolean {
        val root = waRoot() ?: return false
        return findNorm(root, GroupFlow.norm(name)) != null
    }

    fun clickRowExact(name: String): Boolean {
        if (GroupFlow.isStatusRow(name)) return false
        val root = waRoot() ?: return false
        val n = findNorm(root, GroupFlow.norm(name)) ?: return false
        return clickWithParents(n)
    }

    // Click a button/row whose whole text (or description) equals one of the labels
    fun clickExactText(labels: List<String>): Boolean {
        val root = waRoot() ?: return false
        for (l in labels) {
            val n = findNorm(root, GroupFlow.norm(l)) ?: continue
            return clickWithParents(n)
        }
        return false
    }

    fun hasExactText(labels: List<String>): Boolean {
        val root = waRoot() ?: return false
        return labels.any { findNorm(root, GroupFlow.norm(it)) != null }
    }

    // Header of an open chat: the name/number next to the avatar
    fun clickChatHeader(): Boolean {
        if (clickContactName()) return true
        val root = waRoot() ?: return false
        val h = resources.displayMetrics.heightPixels
        val w = resources.displayMetrics.widthPixels
        val best = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo) {
            val r = Rect(); n.getBoundsInScreen(r)
            val t = n.text?.toString()
            if (!t.isNullOrBlank() && r.top < h * 0.2 && r.centerX() < w * 0.7 && n.isVisibleToUser) best.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        walk(root)
        val n = best.firstOrNull() ?: return false
        return clickWithParents(n)
    }

    // The round tick/send/done button of WhatsApp's picker screens
    fun clickConfirmFab(): Boolean {
        val root = waRoot() ?: return false
        val labels = listOf("done", "add", "confirm", "send", "ok", "next",
            "imekamilika", "ongeza", "thibitisha", "tuma", "sawa", "endelea")
        val byDesc = mutableListOf<AccessibilityNodeInfo>()
        val fabs = mutableListOf<AccessibilityNodeInfo>()
        val h = resources.displayMetrics.heightPixels
        val w = resources.displayMetrics.widthPixels
        fun walk(n: AccessibilityNodeInfo) {
            val d = n.contentDescription?.toString()
            val r = Rect(); n.getBoundsInScreen(r)
            if (d != null && n.isVisibleToUser && labels.contains(GroupFlow.norm(d)) && r.top > h * 0.4) byDesc.add(n)
            val cls = n.className?.toString() ?: ""
            if (n.isVisibleToUser && (cls.contains("FloatingActionButton") || (n.isClickable && cls.contains("ImageButton"))) &&
                r.centerX() > w * 0.55 && r.centerY() > h * 0.55) fabs.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        walk(root)
        val n = byDesc.firstOrNull() ?: fabs.firstOrNull() ?: return false
        return clickWithParents(n)
    }

    // Search icon at the top of a picker screen, and typing into the search box
    fun clickSearchIcon(): Boolean {
        val root = waRoot() ?: return false
        for (l in listOf("search", "tafuta")) {
            val n = findNorm(root, l) ?: continue
            return clickWithParents(n)
        }
        return false
    }

    fun setSearchText(text: String): Boolean {
        val root = waRoot() ?: return false
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.isEditable && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
            return null
        }
        val box = find(root) ?: return false
        box.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    // Scroll back to the top of the list (a few swipes)
    fun scrollBackward(): Boolean {
        val root = waRoot() ?: return false
        fun walk(n: AccessibilityNodeInfo): Boolean {
            if (n.isScrollable && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true
            for (i in 0 until n.childCount) n.getChild(i)?.let { if (walk(it)) return true }
            return false
        }
        return walk(root)
    }
}
