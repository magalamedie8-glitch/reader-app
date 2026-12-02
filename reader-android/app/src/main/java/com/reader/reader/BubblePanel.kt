package com.reader.reader

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

/**
 * A card with a slider (or two) and, for the voice, a list to choose from, shown over the page so nobody
 * has to go back into the Reader app to change how it sounds.
 *  SPEED: how fast it reads.   VOICE: pitch (high or low) and which voice.
 */
class BubblePanel(
    private val ctx: Context,
    private val mode: Mode,
    private val onChanged: () -> Unit,       // a setting changed: carry on reading with it
    private val onDone: () -> Unit,
) : FrameLayout(ctx) {
    enum class Mode { SPEED, VOICE }

    private val dp = ctx.resources.displayMetrics.density
    private val prefs = Prefs(ctx)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val voiceList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var voices: List<android.speech.tts.Voice> = emptyList()

    init {
        setBackgroundColor(Color.argb(110, 0, 0, 0))
        setOnClickListener { onDone() }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(px(22), px(20), px(22), px(16))
            background = GradientDrawable().apply { cornerRadius = 28 * dp; setColor(Color.WHITE) }
            elevation = 20f
        }
        card.addView(text(if (mode == Mode.SPEED) "Speed" else "Voice", 26f, bold = true))

        if (mode == Mode.SPEED) {
            val value = text(fmtRate(prefs.rate), 40f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, px(8), 0, px(4)) }
            card.addView(value)
            card.addView(slider(0.5f, 2.5f, 0.1f, prefs.rate, "Slow", "Fast",
                onMove = { v -> value.text = fmtRate(v) },
                onSet = { v -> prefs.rate = v; PlayerService.rate = v; onChanged() }))
        } else {
            card.addView(text("Pitch", 20f, bold = true).apply { setPadding(0, px(10), 0, 0) })
            card.addView(slider(0.5f, 1.5f, 0.05f, prefs.pitch, "Low", "High",
                onMove = {}, onSet = { v -> prefs.pitch = v; onChanged() }))
            card.addView(text("Choose a voice", 20f, bold = true).apply { setPadding(0, px(14), 0, px(4)) })
            voiceList.addView(text("Loading voices…", 17f))
            val scroll = ScrollView(ctx).apply { addView(voiceList) }
            card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(230)))
            tts = TextToSpeech(ctx) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                post { if (ttsReady) fillVoices() else { voiceList.removeAllViews(); voiceList.addView(text("No voices found on this phone.", 17f)) } }
            }
        }

        card.addView(Button(ctx).apply {
            text = "Done"; isAllCaps = false; textSize = 20f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { cornerRadius = 30 * dp; setColor(Color.parseColor("#0F766E")) }
            stateListAnimator = null
            setOnClickListener { onDone() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(58)).apply { topMargin = px(14) })

        addView(card, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            marginStart = px(16); marginEnd = px(16)
        })
    }

    /** Call when the panel is closed. */
    fun release() { tts?.stop(); tts?.shutdown(); tts = null }

    // ---- pieces ----
    private fun px(v: Int) = (v * dp).toInt()
    private fun fmtRate(r: Float) = String.format(Locale.US, "%.1fx", r)

    private fun text(s: String, size: Float, bold: Boolean = false) = TextView(ctx).apply {
        text = s; textSize = size; setTextColor(Color.parseColor("#1B1F2A"))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    /** A big slider with words at each end; [onSet] fires when the finger lifts. */
    private fun slider(min: Float, max: Float, step: Float, start: Float, low: String, high: String,
                       onMove: (Float) -> Unit, onSet: (Float) -> Unit): View {
        val steps = Math.round((max - min) / step)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val bar = SeekBar(ctx).apply {
            this.max = steps
            progress = Math.round((start - min) / step).coerceIn(0, steps)
            val teal = ColorStateList.valueOf(Color.parseColor("#0F766E"))
            progressTintList = teal; thumbTintList = teal
            setPadding(px(10), px(16), px(10), px(16))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { onMove(min + p * step) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { onSet(min + (s?.progress ?: 0) * step) }
            })
        }
        box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(56)))
        val ends = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        ends.addView(text(low, 16f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        ends.addView(text(high, 16f).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(ends)
        return box
    }

    // ---- voices ----
    private fun fillVoices() {
        val all = try { tts?.voices?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
        // The language being read first, then Swahili and English (the same fallback the player uses).
        val order = listOf(Locale.forLanguageTag(prefs.lang).language, "sw", "en").distinct()
        voices = order.flatMap { lg -> all.filter { it.locale.language == lg }.sortedBy { it.name } }.take(14)
        voiceList.removeAllViews()
        addVoiceRow("Automatic (the phone's usual voice)", null)
        if (voices.isEmpty()) voiceList.addView(text("No other voices installed. Add voices in your phone's text-to-speech settings.", 16f))
        voices.forEachIndexed { i, v ->
            val net = if (v.isNetworkConnectionRequired) ", needs internet" else ""
            addVoiceRow("Voice ${i + 1}: ${v.locale.displayLanguage}${if (v.locale.displayCountry.isNotEmpty()) " (" + v.locale.displayCountry + ")" else ""}$net", v)
        }
    }

    private fun addVoiceRow(label: String, voice: android.speech.tts.Voice?) {
        val chosen = prefs.voiceName == voice?.name
        val row = TextView(ctx).apply {
            text = (if (chosen) "●  " else "○  ") + label
            textSize = 18f
            setTextColor(if (chosen) Color.parseColor("#0F766E") else Color.parseColor("#1B1F2A"))
            if (chosen) typeface = Typeface.DEFAULT_BOLD
            setPadding(px(4), px(14), px(4), px(14))
            isClickable = true
            setOnClickListener { pick(voice) }
        }
        voiceList.addView(row)
    }

    /** Choose a voice and let the person hear it straight away. */
    private fun pick(voice: android.speech.tts.Voice?) {
        prefs.voiceName = voice?.name
        PlayerService.instance?.pause()                       // do not talk over the page that was being read
        val engine = tts
        if (engine != null && ttsReady) {
            engine.setPitch(prefs.pitch); engine.setSpeechRate(prefs.rate)
            if (voice != null) engine.voice = voice
            else engine.setLanguage(Locale.forLanguageTag(prefs.lang).takeIf { engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE } ?: Locale.ENGLISH)
            val lg = voice?.locale?.language ?: "en"
            engine.speak(if (lg == "sw") "Habari. Mimi ni sauti ya Reader." else "Hello. This is how your Reader voice sounds.", TextToSpeech.QUEUE_FLUSH, null, "sample")
        }
        fillVoices()                                          // move the marker
        onChanged()
    }
}
