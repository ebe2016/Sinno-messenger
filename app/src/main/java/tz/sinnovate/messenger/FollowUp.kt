/*
 * File: FollowUp.kt
 * Purpose: Makes SINNO answer every follow-up message from a customer, not just the last one.
 * What it does: Finds all the customer messages that came after the last outgoing message,
 *               tells the AI to answer them together in one reply, and to quote each question
 *               ("> question" then the answer) when there is more than one distinct question.
 *               Also merges messages SINNO saw earlier (from notifications) into what is visible
 *               in the open chat, so nothing that scrolled off screen is dropped.
 * Created: 2026-12-06 (A018)
 */
package tz.sinnovate.messenger

object FollowUp {

    // Index where the run of customer messages after the last outgoing message starts
    fun runStart(hist: List<AiClient.Msg>): Int {
        var i = hist.size
        while (i > 0 && hist[i - 1].role == "user") i--
        return i
    }

    // How many customer messages are still unanswered at the end of this history
    fun runLength(hist: List<AiClient.Msg>): Int = hist.size - runStart(hist)

    // Their texts, oldest first (blank ones skipped)
    fun trailing(hist: List<AiClient.Msg>): List<String> =
        hist.subList(runStart(hist), hist.size).map { it.text.trim() }.filter { it.isNotEmpty() }

    // Keep the usual history window, but never cut into the unanswered run
    fun window(full: List<AiClient.Msg>, keep: Int): List<AiClient.Msg> {
        val need = maxOf(keep, runLength(full) + 2)
        return if (full.size <= need) full else full.takeLast(need)
    }

    // Extra instructions for the AI when there is more than one unanswered message ("" otherwise)
    fun directive(unanswered: List<String>): String {
        if (unanswered.size < 2) return ""
        val list = unanswered.takeLast(15)
        val sb = StringBuilder()
        sb.append("\n\nFOLLOW-UP RULES: the customer sent ${unanswered.size} separate messages since your last reply, oldest first:\n")
        list.forEachIndexed { i, t -> sb.append("${i + 1}. ").append(t.replace('\n', ' ').take(300)).append('\n') }
        sb.append("Answer ALL of them together in ONE reply and do not ignore any. ")
        sb.append("If they contain more than one distinct question, write each question on its own line starting with \"> \" ")
        sb.append("(the customer's words, shortened if long) and put your answer for it right under it, so every question is clearly addressed. ")
        sb.append("If it is the same question repeated, a greeting, a thank-you, or one thought split over several lines, ")
        sb.append("reply once, naturally, without quoting. Keep it short and in the customer's language.")
        return sb.toString()
    }

    private fun same(a: String, b: String): Boolean {
        val x = a.trim().lowercase()
        val y = b.trim().lowercase()
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        return (x.length >= 6 && y.contains(x)) || (y.length >= 6 && x.contains(y))
    }

    // The chat as seen on screen, plus any earlier unanswered messages SINNO stored that have
    // scrolled out of view. They go right before the visible unanswered run (oldest first).
    fun mergeVisible(visible: List<AiClient.Msg>, stored: List<AiClient.Msg>): List<AiClient.Msg> {
        val start = runStart(visible)
        if (start == visible.size) return visible
        val seen = visible.subList(start, visible.size).map { it.text }
        val missing = trailing(stored).filter { s -> seen.none { same(it, s) } }
        if (missing.isEmpty()) return visible
        return visible.subList(0, start) + missing.map { AiClient.Msg("user", it) } +
            visible.subList(start, visible.size)
    }
}
