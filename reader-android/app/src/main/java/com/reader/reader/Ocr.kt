package com.reader.reader

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** On-device text detection. The Latin model covers Luganda, Lusoga, English and Swahili. */
object Ocr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    fun read(image: InputImage, done: (String) -> Unit, fail: (Exception) -> Unit) {
        recognizer.process(image)
            .addOnSuccessListener { done(clean(it.text)) }
            .addOnFailureListener { fail(it) }
    }

    // Join hard line-wraps inside paragraphs so speech flows naturally.
    private fun clean(s: String) = s.replace(Regex("-\\n"), "").replace(Regex("(?<![.!?:])\\n"), " ").trim()
}
