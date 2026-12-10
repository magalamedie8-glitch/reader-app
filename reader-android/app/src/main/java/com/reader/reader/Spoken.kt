package com.reader.reader

/** How awkward text is spoken, and which screen lines are only clutter. */
object Spoken {
    private val link = Regex("(https?://|www\\.)\\S*[^\\s.,;:!?)]")
    private val skip = Regex("#[\\p{L}\\p{N}_]+|[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}\\x{200D}]+")
    private val phone = Regex("\\+256\\d{9}|\\b0[37]\\d{8}\\b")
    private val money = Regex("\\b(?:UGX|Ugx|Shs?\\.?)\\s?(\\d[\\d,.]*\\d|\\d)(?![KMB\\d])")
    private val big = Regex("\\b(\\d+(?:\\.\\d+)?)([KMB])\\b")
    private val units = mapOf("K" to "thousand", "M" to "million", "B" to "billion")

    fun clean(s: String, lang: String): String {
        var t = s.replace(link, "link").replace(skip, "")
        t = t.replace(phone) { it.value.toList().joinToString(" ") }
        if (lang == "en") {
            t = t.replace(money) { "${it.groupValues[1]} shillings" }
            t = t.replace(big) { "${it.groupValues[1]} ${units[it.groupValues[2]]}" }
        }
        if (lang == "sw") t = t.replace(money) { "shilingi ${it.groupValues[1]}" }
        return t
    }

    // Whole lines only, so a sentence that merely mentions "share" is kept.
    private val clutter = Regex("(share|like|reply|follow|subscribe|advertisement|sponsored|sign in|log in|menu|read more|see more" +
        "|\\d+ ?(s|m|h|d|min|mins|minutes?|hours?|days?) ago|[\\d.,]+[KM]? (likes?|comments?|views?|shares?))[.…]*", RegexOption.IGNORE_CASE)

    fun isClutter(s: String) = clutter.matches(s.trim())

    /**
     * Which blocks of a screen are the main text. With two or more long paragraphs, keep from their title to the
     * last of them, without tiny lines. Otherwise (a chat, a notice) only obvious clutter is dropped.
     */
    fun mainText(texts: List<String>, headings: List<Boolean>): Set<Int> {
        val kept = texts.indices.filter { !isClutter(texts[it]) }
        val long = kept.filter { texts[it].length >= 100 }
        if (long.size < 2) return kept.toSet()
        val before = kept.filter { it < long.first() && headings[it] && texts[it].length >= 15 }.takeLast(2)
        val from = before.firstOrNull() ?: long.first()
        return kept.filter { it in from..long.last() && (headings[it] || texts[it].length >= 25) }.toSet()
    }
}
