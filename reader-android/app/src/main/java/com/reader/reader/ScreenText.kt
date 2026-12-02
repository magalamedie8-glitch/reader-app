package com.reader.reader

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

/** A piece of readable text on the screen and where it sits. */
data class TextBlock(val text: String, val box: Rect, val heading: Boolean = false)

/**
 * Reads the text that apps show on screen straight from Android's accessibility tree: no picture, no OCR.
 * Only what is visible right now is read, nothing is stored, and password fields are skipped.
 */
object ScreenText {
    // Buttons, switches and pictures are controls, not reading material.
    private val controls = setOf(
        "android.widget.Button", "android.widget.ImageButton", "android.widget.ImageView",
        "android.widget.ToggleButton", "android.widget.Switch", "android.widget.CheckBox",
        "android.widget.RadioButton", "android.widget.ProgressBar", "android.widget.SeekBar",
        "androidx.appcompat.widget.AppCompatButton", "androidx.appcompat.widget.AppCompatImageButton",
        "com.google.android.material.button.MaterialButton",
    )

    /** Visible text blocks in the order the app lists them (which is reading order for pages and lists). */
    fun collect(root: AccessibilityNodeInfo, screen: Rect): List<TextBlock> {
        val out = ArrayList<TextBlock>()
        val seen = HashSet<String>()
        var budget = 4000                                   // never walk forever on a huge tree

        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || budget-- <= 0 || depth > 60) return
            if (!n.isVisibleToUser || n.isPassword) return   // a hidden or secret node hides its children too
            val cls = n.className?.toString() ?: ""
            if (cls !in controls && !n.isShowingHintText) {
                val raw = n.text?.toString()?.replace(Regex("\\s+"), " ")?.trim()
                if (!raw.isNullOrEmpty()) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    if (r.intersect(screen) && r.width() > 4 && r.height() > 4 && seen.add(raw + "@" + r.flattenToString()))
                        out.add(TextBlock(speakable(raw), Rect(r), isHeading(n, raw)))
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out
    }

    /** A title: marked as a heading by the app or page, or a short line with no full stop that looks like one. */
    private fun isHeading(n: AccessibilityNodeInfo, raw: String): Boolean {
        if (Build.VERSION.SDK_INT >= 28 && n.isHeading) return true
        return raw.length <= 90 && raw.split(' ').size <= 12 && !Regex("[.!?…:;,]$").containsMatchIn(raw)
    }

    /** Headings, buttons and list rows rarely end with a full stop; add one so the voice pauses. */
    private fun speakable(s: String) = if (Regex("[.!?:;…\"')]$").containsMatchIn(s)) s else "$s."

    fun totalChars(blocks: List<TextBlock>) = blocks.sumOf { it.text.length }
}
