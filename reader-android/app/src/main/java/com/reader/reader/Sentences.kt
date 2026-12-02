package com.reader.reader

/** A sentence to speak and how long to pause after it (milliseconds). */
class Piece(val text: String, val pauseAfter: Int)

/** Cuts text into sentences for the speech player (same rules as sentenceSpans in speaker.js). */
object Sentences {
    const val PARAGRAPH_PAUSE = 650     // between paragraphs
    const val HEADING_PAUSE = 1100      // after a title, or between sections

    private const val MAX_PIECE = 400
    private val sentence = Regex("[^.!?\\n]+[.!?]*")

    fun split(text: String): List<String> {
        val out = ArrayList<String>()
        for (m in sentence.findAll(text)) {
            if (m.value.isBlank()) continue
            var s = m.range.first
            val end = m.range.last + 1
            while (end - s > MAX_PIECE) {                  // run-on text without full stops: cut at a space
                var e = text.lastIndexOf(' ', s + MAX_PIECE)
                if (e <= s + 50) e = s + MAX_PIECE
                out.add(text.substring(s, e))
                s = e
            }
            out.add(text.substring(s, end))
        }
        return out
    }

    /** Sentences with the pause that follows each: a blank line means a title or section break, a line break a paragraph. */
    fun pieces(text: String): List<Piece> {
        val out = ArrayList<Piece>()
        val ranges = ArrayList<IntRange>()
        for (m in sentence.findAll(text)) if (m.value.isNotBlank()) ranges.add(m.range)
        for ((i, r) in ranges.withIndex()) {
            val gap = if (i + 1 < ranges.size) text.substring(r.last + 1, ranges[i + 1].first) else ""
            val pause = when {
                Regex("\\n\\s*\\n").containsMatchIn(gap) -> HEADING_PAUSE
                gap.contains('\n') -> PARAGRAPH_PAUSE
                else -> 0
            }
            var s0 = r.first
            val end = r.last + 1
            while (end - s0 > MAX_PIECE) {
                var e = text.lastIndexOf(' ', s0 + MAX_PIECE)
                if (e <= s0 + 50) e = s0 + MAX_PIECE
                out.add(Piece(text.substring(s0, e), 0))
                s0 = e
            }
            out.add(Piece(text.substring(s0, end), pause))
        }
        return out
    }
}
