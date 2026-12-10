package com.reader.reader

import android.content.Context

/** Settings the floating bubble needs. The web screens send them over with ReaderNative.syncPrefs. */
class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("reader", Context.MODE_PRIVATE)
    var lang: String
        get() = p.getString("lang", "lg")!!
        set(v) = p.edit().putString("lang", v).apply()
    var rate: Float
        get() = p.getFloat("rate", 1f)
        set(v) = p.edit().putFloat("rate", v).apply()
    /** How high or low the voice sounds (1 = normal). */
    var pitch: Float
        get() = p.getFloat("pitch", 1f)
        set(v) = p.edit().putFloat("pitch", v).apply()
    /** The voice the person picked from the Reader button; null = the phone's default for the language. */
    var voiceName: String?
        get() = voiceFor(lang)
        set(v) = setVoice(lang, v)
    /** One remembered voice for each language. */
    fun voiceFor(tag: String): String? = p.getString("voiceName_$tag", p.getString("voiceName", null))
    fun setVoice(tag: String, name: String?) {
        val e = p.edit().remove("voiceName")
        if (name == null) e.remove("voiceName_$tag") else e.putString("voiceName_$tag", name)
        e.apply()
    }
    /** "Read all" keeps to the main text; false = everything on the screen. */
    var mainOnly: Boolean
        get() = p.getBoolean("mainOnly", true)
        set(v) = p.edit().putBoolean("mainOnly", v).apply()
    /** The Reader button is shown over other apps (on by default; "Hide" in its menu turns it off). */
    var bubbleOn: Boolean
        get() = p.getBoolean("bubbleOn", true)
        set(v) = p.edit().putBoolean("bubbleOn", v).apply()
    /** true = after the bubble is tapped, let the person drag over the text to read; false = read the whole screen. */
    var pick: Boolean
        get() = p.getBoolean("pick", true)
        set(v) = p.edit().putBoolean("pick", v).apply()
}
