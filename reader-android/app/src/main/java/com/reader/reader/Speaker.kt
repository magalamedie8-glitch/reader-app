package com.reader.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Reads text sentence by sentence with the phone's own voices.
 * Voice order: the language itself, then Swahili, then English.
 */
class Speaker(ctx: Context, private val onFinished: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var spans: List<IntRange> = emptyList()
    @Volatile private var gen = 0
    var rate = 1f

    private val tts = TextToSpeech(ctx.applicationContext) { ready = it == TextToSpeech.SUCCESS }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onError(id: String?) {}
            override fun onDone(id: String?) {
                val parts = id?.split(":") ?: return
                // Only the last sentence of the current reading counts; stale ones are ignored.
                if (parts.size == 2 && parts[0].toIntOrNull() == gen && parts[1].toIntOrNull() == spans.lastIndex)
                    main.post { onFinished() }
            }
        })
    }

    fun read(text: String, tag: String) {
        stop()
        val g = gen
        spans = Regex("[^.!?\\n]+[.!?]*").findAll(text)
            .filter { it.value.isNotBlank() }
            .flatMap { chunk(it.range) }
            .toList()
        whenReady(g) {
            val used = pickLanguage(tag)
            tts.setSpeechRate(rate)
            // Swahili/English voices stumble on the Luganda letter ŋ; 'n' is the closest sound.
            val flat = used != tag && (tag == "lg" || tag == "xog")
            spans.forEachIndexed { k, r ->
                val s = text.substring(r.first, r.last + 1)
                tts.speak(if (flat) s.replace('ŋ', 'n').replace('Ŋ', 'N') else s, TextToSpeech.QUEUE_ADD, null, "$g:$k")
            }
        }
    }

    fun stop() { gen++; tts.stop() }
    fun shutdown() { stop(); tts.shutdown() }

    // The speech engine refuses very long input, so cut run-on text into pieces.
    private fun chunk(r: IntRange): Sequence<IntRange> =
        generateSequence(r.first) { it + 1500 }.takeWhile { it <= r.last }.map { it..minOf(it + 1499, r.last) }

    private fun pickLanguage(tag: String): String {
        for (t in listOf(tag, "sw", "en"))
            if (tts.setLanguage(Locale.forLanguageTag(t)) >= TextToSpeech.LANG_AVAILABLE) return t
        return "en"
    }

    private fun whenReady(g: Int, tries: Int = 0, f: () -> Unit) {
        if (gen != g) return
        if (ready) f() else if (tries < 20) main.postDelayed({ whenReady(g, tries + 1, f) }, 250)
    }
}
