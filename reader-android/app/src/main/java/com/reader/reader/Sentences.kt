package com.reader.reader

/** A sentence to speak and how long to pause after it (milliseconds). */
class Piece(val text: String, val pauseAfter: Int)

/** Cuts text into sentences for the speech player (same rules as speech.js). */
object Sentences {
    const val PARAGRAPH_PAUSE = 650     // between paragraphs
    const val HEADING_PAUSE = 1100      // after a title, or between sections

    private const val MAX_PIECE = 400
    private val ending = Regex("[.!?…]+[\"”’')\\]]*(?=\\s|$)|\\n")
    private val title = Regex("(?:^|[\\s(\"“])(?:Dr|Mr|Mrs|Ms|Prof|Rev|Fr|Sr|Hon|St|Gen|Col|Capt|Lt|Eng|vs|e\\.g|i\\.e|[A-Z])\\.$")

    private fun ranges(text: String): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0
        fun push(end: Int) {
            var a = start
            var b = end
            while (a < b && text[a].isWhitespace()) a++
            while (b > a && text[b - 1].isWhitespace()) b--
            while (b - a > MAX_PIECE) {                    // run-on text: cut at a space
                var e = text.lastIndexOf(' ', a + MAX_PIECE)
                if (e <= a + 50) e = a + MAX_PIECE
                out.add(a until e)
                a = e
            }
            if (b > a) out.add(a until b)
            start = end
        }
        for (m in ending.findAll(text)) {
            val end = m.range.last + 1
            if (m.value == ".") {
                val before = text.substring(maxOf(0, end - 8), end)
                if (title.containsMatchIn(before)) continue
                if (before.endsWith("No.") && text.substring(end).trimStart().firstOrNull()?.isDigit() == true) continue
            }
            push(end)
        }
        push(text.length)
        return out
    }

    fun split(text: String): List<String> = ranges(text).map { text.substring(it.first, it.last + 1) }

    /** Sentences with the pause that follows each: a blank line means a title or section break, a line break a paragraph. */
    fun pieces(text: String): List<Piece> {
        val r = ranges(text)
        return r.mapIndexed { i, x ->
            val gap = if (i + 1 < r.size) text.substring(x.last + 1, r[i + 1].first) else ""
            val breaks = gap.count { it == '\n' }
            Piece(text.substring(x.first, x.last + 1),
                if (breaks > 1) HEADING_PAUSE else if (breaks == 1) PARAGRAPH_PAUSE else 0)
        }
    }
}
