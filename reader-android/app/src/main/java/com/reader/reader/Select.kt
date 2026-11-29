package com.reader.reader

import android.graphics.RectF
import kotlin.math.hypot

/** Rules for picking words with a dragged rectangle. Same rules as select.js on the web side. */
object Select {
    private fun overlap(r: RectF, w: OcrWord): Float {
        val b = w.box
        val ix = minOf(r.right, b.right.toFloat()) - maxOf(r.left, b.left.toFloat())
        val iy = minOf(r.bottom, b.bottom.toFloat()) - maxOf(r.top, b.top.toFloat())
        return if (ix <= 0f || iy <= 0f) 0f else ix * iy
    }

    /** Share (0..1) of the word's box that lies inside the rectangle. */
    fun coverage(r: RectF, w: OcrWord): Float {
        val area = (w.box.width() * w.box.height()).toFloat()
        return if (area > 0f) overlap(r, w) / area else 0f
    }

    /**
     * Words that are at least half inside the rectangle. With [loose] (big blocks of real text, such as a
     * paragraph), a block also counts when the rectangle was drawn mostly inside it.
     */
    fun pick(words: List<OcrWord>, r: RectF, min: Float = 0.5f, loose: Boolean = false): Set<Int> {
        val rectArea = r.width() * r.height()
        return words.indices.filter { i ->
            coverage(r, words[i]) >= min || (loose && rectArea > 0f && overlap(r, words[i]) / rectArea >= 0.5f)
        }.toSet()
    }

    /** The word under a tap (slop = extra pixels around each word), or -1. */
    fun hit(words: List<OcrWord>, x: Float, y: Float, slop: Float): Int {
        var best = -1
        var bestD = Float.MAX_VALUE
        words.forEachIndexed { i, w ->
            val b = w.box
            if (x >= b.left - slop && x <= b.right + slop && y >= b.top - slop && y <= b.bottom + slop) {
                val d = hypot(b.exactCenterX() - x, b.exactCenterY() - y)
                if (d < bestD) { bestD = d; best = i }
            }
        }
        return best
    }

    /** The chosen words as reading text, in page order, with line wraps joined. */
    fun textOf(words: List<OcrWord>, chosen: Set<Int>): String {
        val lines = chosen.sorted().map { words[it] }
            .groupBy { it.line }.toSortedMap().values
            .map { ws -> ws.joinToString(" ") { it.text } }
        return Ocr.clean(lines.joinToString("\n"))
    }
}
