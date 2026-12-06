/*
 * File: LastChat.kt
 * Purpose: Small pure rules for A041 (mirrored in tools/test_last_chat_quote.py).
 * What it does: When a remembered WhatsApp chat is still fresh; how a quoted target message is
 *               matched against a bubble's text; which texts are only time stamps; whether a reply
 *               should quote; and the hint shown under the Quick action buttons.
 */
package tz.sinnovate.messenger

object LastChat {

    fun fresh(seenAt: Long, now: Long, windowMs: Long): Boolean =
        seenAt > 0L && now - seenAt in 0..windowMs

    fun normText(s: String): String =
        s.lowercase().replace(Regex("\\s+"), " ").trim()

    // Bubble text may be cut or carry a trailing "Read more"; compare the first 60 characters
    fun sameMessage(bubble: String, wantNorm: String): Boolean {
        val b = normText(bubble).removeSuffix("read more").trim()
        if (b.isEmpty() || wantNorm.isEmpty()) return false
        if (b == wantNorm) return true
        val k = minOf(60, b.length, wantNorm.length)
        return k >= 12 && b.take(k) == wantNorm.take(k)
    }

    private val timeRe = Regex("^\\d{1,2}[:.]\\d{2}(\\s?[ap]\\.?m\\.?)?$", RegexOption.IGNORE_CASE)
    fun isTimeStamp(s: String): Boolean = timeRe.matches(s.trim()) || s.trim().equals("edited", true)

    // messages = visible bubbles in order (true = mine). Quote when the newest customer
    // message is not the very last bubble. (On screen the service also counts system notices.)
    fun needsQuote(messages: List<Pair<Boolean, String>>): Boolean {
        val lastIn = messages.indexOfLast { !it.first }
        return lastIn >= 0 && lastIn < messages.size - 1
    }

    fun hint(remembered: String?): String =
        if (remembered.isNullOrBlank()) "No WhatsApp chat open" else "Last chat: $remembered – tap to use it"
}
