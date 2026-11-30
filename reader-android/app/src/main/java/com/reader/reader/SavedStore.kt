package com.reader.reader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The only place Reader keeps anything: texts the person chose to Save.
 * Nothing is saved automatically. Stays on the phone (backup is switched off in the manifest).
 */
object SavedStore {
    private const val MAX = 200

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("reader_saved", Context.MODE_PRIVATE)

    /** Newest first: [{"text":..,"lang":..,"time":..}] */
    fun all(ctx: Context): JSONArray =
        try { JSONArray(prefs(ctx).getString("items", "[]")) } catch (e: Exception) { JSONArray() }

    fun add(ctx: Context, text: String, lang: String) {
        val old = all(ctx)
        val out = JSONArray()
        out.put(JSONObject().put("text", text).put("lang", lang).put("time", System.currentTimeMillis()))
        for (i in 0 until minOf(old.length(), MAX - 1)) {
            val o = old.getJSONObject(i)
            if (o.optString("text") != text) out.put(o)        // saving the same text again moves it to the top
        }
        prefs(ctx).edit().putString("items", out.toString()).apply()
    }

    fun clear(ctx: Context) { prefs(ctx).edit().remove("items").apply() }
}
