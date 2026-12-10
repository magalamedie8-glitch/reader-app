package com.reader.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

/**
 * Full-screen "snip" layer, like the Windows screenshot tool: the screen is frozen and dimmed,
 * the person drags a rectangle (or taps words), and only that text is read.
 */
class SelectOverlay(
    ctx: Context,
    private val shot: Bitmap?,            // frozen screenshot, or null to dim the live screen instead
    private val words: List<OcrWord>,
    private val loose: Boolean,           // true when the words are big blocks of real text
    private val onRead: (String) -> Unit,
    private val onCancel: () -> Unit,
) : FrameLayout(ctx) {

    private val dp = ctx.resources.displayMetrics.density
    private var selected: Set<Int> = emptySet()
    private var only: Set<Int> = emptySet()   // the tapped paragraph by itself

    private val readBtn = pill("Read", true) { onRead(Select.textOf(words, selected)) }
    private val onlyBtn = pill("Only this", false) { onRead(Select.textOf(words, only)) }

    init {
        addView(Surface(ctx), LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val hint = TextView(ctx).apply {
            text = "Tap where to start reading, or drag over text"
            setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { cornerRadius = 22 * dp; setColor(Color.argb(210, 27, 31, 42)) }
        }
        addView(hint, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = (56 * dp).toInt() })

        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val all = pill("Read all", false) {
            val chosen = if (loose && Prefs(context).mainOnly) Spoken.mainText(words.map { it.text }, words.map { it.heading })
                else words.indices.toSet()
            onRead(Select.textOf(words, chosen))
        }
        listOf(pill("Cancel", false) { onCancel() }, all, onlyBtn, readBtn).forEach {
            bar.addView(it, LinearLayout.LayoutParams(0, (48 * dp).toInt(), 1f).apply {
                marginStart = (4 * dp).toInt(); marginEnd = (4 * dp).toInt()
            })
        }
        addView(bar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
            .apply { setMargins((12 * dp).toInt(), 0, (12 * dp).toInt(), (40 * dp).toInt()) })
        refresh()
    }

    private fun pill(label: String, filled: Boolean, onClick: () -> Unit) = Button(context).apply {
        text = label; isAllCaps = false; textSize = 14f
        setTextColor(if (filled) Color.WHITE else Color.parseColor("#1B1F2A"))
        background = GradientDrawable().apply { cornerRadius = 28 * dp; setColor(if (filled) Color.parseColor("#0F766E") else Color.WHITE) }
        stateListAnimator = null; minHeight = 0; minimumHeight = 0
        setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
        setOnClickListener { onClick() }
    }

    /** A tap picks that paragraph and everything after it on this screen. */
    private fun startAt(i: Int) {
        val block = words[i].block
        only = words.indices.filter { words[it].block == block }.toSet()
        val rest = words.indices.filter { words[it].block >= block }.toSet()
        selected = if (loose && Prefs(context).mainOnly)
            only + rest.intersect(Spoken.mainText(words.map { it.text }, words.map { it.heading })) else rest
    }

    private fun refresh() {
        readBtn.isEnabled = selected.isNotEmpty()
        readBtn.alpha = if (selected.isEmpty()) 0.45f else 1f
        readBtn.text = if (only.isEmpty()) "Read" else "From here"
        onlyBtn.visibility = if (only.isEmpty()) View.INVISIBLE else View.VISIBLE
    }

    /** Draws the frozen screen and handles the drag. */
    private inner class Surface(c: Context) : View(c) {
        private val scrim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
        private val chosen = Paint().apply { color = Color.argb(90, 15, 118, 110) }
        private val faint = Paint().apply { color = Color.argb(45, 204, 233, 228) }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F766E"); style = Paint.Style.STROKE; strokeWidth = 2.5f * dp
        }
        private var sx = 0f
        private var sy = 0f
        private var moved = false
        private var rect: RectF? = null
        private var preview: Set<Int> = emptySet()

        override fun onDraw(c: Canvas) {
            shot?.let { c.drawBitmap(it, 0f, 0f, null) }
            val r = rect
            val show = if (r != null) preview else selected

            // dim everything except the words and area being picked
            val bright = Path()
            for (i in show) bright.addRect(RectF(words[i].box), Path.Direction.CW)
            r?.let { bright.addRect(it, Path.Direction.CW) }
            c.save()
            if (!bright.isEmpty) c.clipOutPath(bright)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
            c.restore()

            for ((i, w) in words.withIndex()) c.drawRect(w.box, if (i in show) chosen else faint)
            r?.let { c.drawRect(it, stroke) }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.x; sy = e.y; moved = false
                    rect = null; preview = emptySet()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && hypot(e.x - sx, e.y - sy) > 10 * dp) moved = true
                    if (moved) {
                        val r = RectF(minOf(sx, e.x), minOf(sy, e.y), maxOf(sx, e.x), maxOf(sy, e.y))
                        rect = r
                        preview = Select.pick(words, r, loose = loose)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        selected = preview
                        only = emptySet()
                    } else {
                        val i = Select.hit(words, e.x, e.y, 8 * dp)
                        if (i >= 0) startAt(i)
                    }
                    rect = null; preview = emptySet()
                    refresh(); invalidate()
                }
                MotionEvent.ACTION_CANCEL -> { rect = null; preview = emptySet(); invalidate() }
            }
            return true
        }
    }
}
