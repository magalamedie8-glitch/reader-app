package com.reader.reader

import android.graphics.RectF
import kotlin.math.hypot

/** Rules for picking words with a dragged rectangle. Same rules as select.js on the web side. */
object Select {
    /** Share (0..1) of the word's box that lies inside the rectangle. */
    fun coverage(r: RectF, w: OcrWord): Float {
        val b = w.box
        val ix = minOf(r.right, b.right.toFloat()) - maxOf(r.left, b.left.toFloat())
        val iy = minOf(r.bottom, b.bottom.toFloat()) - maxOf(r.top, b.top.toFloat())
        if (ix <= 0f || iy <= 0f) return 0f
        val area = (b.width() * b.height()).toFloat()
        return if (area > 0f) ix * iy / area else 0f
    }

    /** Words that are at least half inside the rectangle. */
    fun pick(words: List<OcrWord>, r: RectF, min: Float = 0.5f): Set<Int> =
        words.indices.filter { coverage(r, words[it]) >= min }.toSet()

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
