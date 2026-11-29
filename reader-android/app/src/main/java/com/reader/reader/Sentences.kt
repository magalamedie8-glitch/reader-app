package com.reader.reader

/** Cuts text into sentences for the speech player (same rules as sentenceSpans in speaker.js). */
object Sentences {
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
}
