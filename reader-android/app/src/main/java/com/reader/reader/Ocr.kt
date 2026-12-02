package com.reader.reader

import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * One piece of text: its words, where it sits on the screen, which line and paragraph (block) it belongs to,
 * and whether it is a heading (a pause follows headings).
 */
data class OcrWord(val text: String, val box: Rect, val line: Int, val block: Int = line, val heading: Boolean = false)

/** On-device text detection. The Latin model covers Luganda, Lusoga, English and Swahili. */
object Ocr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    fun read(image: InputImage, done: (String) -> Unit, fail: (Exception) -> Unit) {
        recognizer.process(image)
            .addOnSuccessListener { done(clean(it.text)) }
            .addOnFailureListener { fail(it) }
    }

    /** Every word with its box, in reading order. */
    fun words(image: InputImage, done: (List<OcrWord>) -> Unit, fail: (Exception) -> Unit) {
        recognizer.process(image)
            .addOnSuccessListener { t ->
                val out = ArrayList<OcrWord>()
                var line = 0
                for ((bi, block) in t.textBlocks.withIndex()) for (l in block.lines) {
                    for (e in l.elements) {
                        val box = e.boundingBox
                        if (box != null && e.text.isNotBlank()) out.add(OcrWord(e.text, box, line, bi))
                    }
                    line++
                }
                done(out)
            }
            .addOnFailureListener { fail(it) }
    }

    // Join hard line-wraps inside paragraphs so speech flows naturally.
    fun clean(s: String) = s.replace(Regex("-\\n"), "").replace(Regex("(?<![.!?:\\n])\\n"), " ").trim()
}
