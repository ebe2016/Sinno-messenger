/*
 * File: ChatImport.kt
 * Purpose: Understands the text file WhatsApp makes with "Export chat".
 * What it does: Splits the file into messages (date, time, sender, text), joins multi-line
 *               messages, recognises attached photos (Android "IMG-…jpg (file attached)", iPhone
 *               "<attached: …jpg>") and omitted media, works out the chat name from the file name,
 *               and finds the customer's messages that came after the last reply from your side.
 * Created: 2026-12-05 (ver003)
 */
package tz.sinnovate.messenger

import java.util.Calendar

object ChatImport {

    // One message from the export
    data class Line(val stamp: String, val time: Long, val sender: String, val text: String, val photo: String?)

    // [P001] Message header: "05/12/2026, 14:03 - Name: text" or "[05/12/2026, 2:03:22 PM] Name: text"
    private val HEAD = Regex(
        "^[\\u200e\\u200f]?\\[?(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{2,4}),?\\s+(\\d{1,2})[:.](\\d{2})(?:[:.](\\d{2}))?" +
        "[\\s\\u202f]*([AaPp]\\.?\\s?[Mm]\\.?)?\\]?\\s*(?:[-–]\\s*)?(.*)$"
    )
    private val PHOTO_FILE = Regex("([\\w\\-]+\\.(?:jpe?g|png|webp))", RegexOption.IGNORE_CASE)
    private val OMITTED = Regex("(media omitted|image omitted|<media|omitted>)", RegexOption.IGNORE_CASE)
    private val CHAT_NAME = Regex("WhatsApp Chat (?:with|-) (.+?)(?:\\.(?:txt|zip))?$", RegexOption.IGNORE_CASE)

    // [P002] Chat name from "WhatsApp Chat with Juma.txt" / "WhatsApp Chat - Juma.zip"
    fun chatNameFromFile(fileName: String?): String? =
        fileName?.let { CHAT_NAME.find(it.trim())?.groupValues?.get(1)?.trim() }

    // [P003] Read the whole export into messages (system lines without a sender are skipped)
    fun parse(text: String): List<Line> {
        val out = mutableListOf<Line>()
        var cur: MutableList<String>? = null
        var head: Triple<String, Long, String>? = null

        fun flush() {
            val h = head ?: return
            val body = cur?.joinToString("\n") ?: ""
            val colon = body.indexOf(": ")
            if (colon > 0) {
                val sender = body.substring(0, colon).trim().trim('‎', '‪', '‬')
                val msg = body.substring(colon + 2).replace("‎", "").trim()
                out.add(photoLine(h.first, h.second, sender, msg))
            }
            head = null; cur = null
        }

        for (raw in text.lines()) {
            val m = HEAD.find(raw)
            if (m != null) {
                flush()
                val g = m.groupValues
                head = Triple("${g[1]}/${g[2]}/${g[3]} ${g[4]}:${g[5]}${if (g[7].isNotEmpty()) " " + g[7] else ""}",
                    toMillis(g), g[8])
                cur = mutableListOf(g[8])
            } else if (cur != null) {
                cur!!.add(raw)
            }
        }
        flush()
        return out
    }

    // [P004] Turn attachment text into "📷 Photo" (+caption), remembering the photo file name
    private fun photoLine(stamp: String, time: Long, sender: String, msg: String): Line {
        val f = PHOTO_FILE.find(msg)
        if (f != null && (msg.contains("attached", true) || msg.startsWith("<") || msg.startsWith(f.value))) {
            val caption = msg.replace(f.value, "").replace("(file attached)", "", true)
                .replace("<attached:", "", true).replace(">", "").trim()
            return Line(stamp, time, sender, ("📷 Photo " + caption).trim(), f.value)
        }
        if (OMITTED.containsMatchIn(msg) && msg.length < 40)
            return Line(stamp, time, sender, "📷 Media (not included in the export)", null)
        return Line(stamp, time, sender, msg, null)
    }

    // [P005] Date/time -> milliseconds (day/month first unless the second number is over 12)
    private fun toMillis(g: List<String>): Long = try {
        var a = g[1].toInt(); var b = g[2].toInt()
        var y = g[3].toInt(); if (y < 100) y += 2000
        val (day, month) = if (b > 12 && a <= 12) Pair(b, a) else Pair(a, b)
        var h = g[4].toInt()
        val ampm = g[7].lowercase().replace(".", "").replace(" ", "")
        if (ampm == "pm" && h < 12) h += 12
        if (ampm == "am" && h == 12) h = 0
        Calendar.getInstance().apply {
            set(y, month - 1, day, h, g[5].toInt(), g[6].toIntOrNull() ?: 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    } catch (e: Exception) {
        System.currentTimeMillis()
    }

    // [P006] Everyone who wrote in the chat
    fun senders(lines: List<Line>): List<String> = lines.map { it.sender }.distinct()

    // [P007] The customer's messages after the last reply from your side
    fun unanswered(lines: List<Line>, customer: String): List<Line> {
        val lastOurs = lines.indexOfLast { it.sender != customer }
        return lines.drop(lastOurs + 1).filter { it.sender == customer }
    }
}
