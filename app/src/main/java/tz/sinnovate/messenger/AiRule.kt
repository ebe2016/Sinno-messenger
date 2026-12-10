/*
 * File: AiRule.kt
 * Purpose: Rules for the AI rule screen (A071, Audience → gear → AI rule): the polish options and the instruction
 *          the AI gets when it polishes your text, and how a polished rule changes the AI instructions.
 * What it does: Pure functions only (no Android calls), mirrored by tools/test_ai_rule_a071.py. "Auto polish" (the
 *               default) lets the AI infer the intention and pick the format and tone; otherwise your chosen
 *               format (Prompt, Instruction, Response, Message) and tone (Polite, Professional, Casual, Friendly).
 * Created: 2026-12-10 (A071)
 */
package tz.sinnovate.messenger

object AiRule {

    const val AUTO = "auto"
    const val MANUAL = "manual"

    val FORMATS = listOf("prompt", "instruction", "response", "message")
    val TONES = listOf("polite", "professional", "casual", "friendly")
    const val DEFAULT_FORMAT = "message"
    const val DEFAULT_TONE = "polite"

    // Receiver of the polished text
    const val TO_AI = "ai"
    const val TO_CUSTOMERS = "customers"
    // What the text becomes when the receiver is the AI
    const val AI_PROMPT = "prompt"            // replaces the AI instructions
    const val AI_INSTRUCTION = "instruction"  // is added as one more rule at the end of the AI instructions

    const val RULE_HEADER = "\n\nADDED RULE:"
    const val MAX_INPUT = 4000

    fun formatLabel(f: String): String = f.replaceFirstChar { it.uppercase() }
    fun toneLabel(t: String): String = t.replaceFirstChar { it.uppercase() }

    fun cleanFormat(f: String?): String = f?.takeIf { it in FORMATS } ?: DEFAULT_FORMAT
    fun cleanTone(t: String?): String = t?.takeIf { it in TONES } ?: DEFAULT_TONE
    fun cleanMode(m: String?): String = if (m == MANUAL) MANUAL else AUTO

    fun optionLine(mode: String, format: String, tone: String): String =
        if (cleanMode(mode) == AUTO) "Polish: Auto (AI picks format and tone)"
        else "Polish: ${formatLabel(cleanFormat(format))} · ${toneLabel(cleanTone(tone))}"

    private fun formatHelp(f: String): String = when (f) {
        "prompt" -> "a prompt for an AI assistant: who it is, what it does, clear and complete"
        "instruction" -> "one clear instruction or rule for an AI assistant, short and unambiguous"
        "response" -> "a reply to a customer's message in a WhatsApp chat"
        else -> "a WhatsApp message to send to customers"
    }

    // The instruction the AI gets for polishing. The receiver adds a hint about where the text goes.
    fun polishSystem(mode: String, format: String, tone: String, receiver: String, aiTarget: String): String {
        val sb = StringBuilder()
        sb.append("You polish text written by the user of a WhatsApp customer-service app. ")
        if (cleanMode(mode) == AUTO) {
            sb.append("First infer the intention of the text: is it a prompt for an AI, an instruction or rule for an AI, " +
                "a response to a customer, or a message to customers? Then choose the format and tone that fit that " +
                "intention (for example polite, professional, casual or friendly). ")
        } else {
            sb.append("Write it as ").append(formatHelp(cleanFormat(format))).append(", in a ")
                .append(cleanTone(tone)).append(" tone. ")
        }
        if (receiver == TO_AI) {
            sb.append("The result will be saved as ")
                .append(if (aiTarget == AI_PROMPT) "the AI assistant's full instructions (system prompt). "
                        else "one extra rule in the AI assistant's instructions. ")
        } else {
            sb.append("The result will be sent as a WhatsApp message to customers: keep it short, use plain text " +
                "(no markdown headings or tables). ")
        }
        sb.append("Keep the same language as the text (English or Swahili). Keep every fact, name, number, date and link " +
            "exactly as written and never invent details. Return ONLY the polished text: no title, no quotes, no " +
            "explanation, no options.")
        return sb.toString()
    }

    // Removes wrapping quotes / code fences and a leading "Here is…:" line the AI sometimes adds
    fun cleanOutput(raw: String): String {
        var t = raw.trim()
        if (t.startsWith("```")) t = t.removePrefix("```").substringAfter('\n', t).removeSuffix("```").trim()
        val first = t.substringBefore('\n')
        if (t.contains('\n') && Regex("(?i)^(here is|here's|polished)[^\\n]*:\\s*$").matches(first)) t = t.substringAfter('\n').trim()
        if (t.length >= 2 && ((t.first() == '"' && t.last() == '"') || (t.first() == '“' && t.last() == '”'))) t = t.substring(1, t.length - 1).trim()
        return t
    }

    // The AI instructions after Apply: Prompt replaces them; Instruction adds one rule at the end
    fun applied(current: String, text: String, target: String): String {
        val t = text.trim()
        return if (target == AI_PROMPT) t else current.trimEnd() + RULE_HEADER + " " + t
    }

    // What the confirmation shows before anything is saved
    fun changeSummary(current: String, text: String, target: String): String =
        if (target == AI_PROMPT)
            "Your AI instructions will be REPLACED.\n\nNow (${current.length} characters):\n" + current.take(500) +
                (if (current.length > 500) "…" else "") + "\n\nNew:\n" + text.trim()
        else
            "This rule will be ADDED at the end of your AI instructions (the rest stays as it is):\n\n" + text.trim()
}
