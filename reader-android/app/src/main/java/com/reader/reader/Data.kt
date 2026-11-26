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
}
