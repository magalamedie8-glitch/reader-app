package com.reader.reader

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import kotlin.math.abs

/**
 * The big round Reader button that floats over other apps. Tap = open the menu, drag = move.
 * [type] is the window type: an accessibility overlay (no permission needed) or an application overlay.
 */
class FloatingBubble(
    private val ctx: Context,
    private val wm: WindowManager,
    private val type: Int,
    private val onTap: () -> Unit,
) {
    private var view: ImageView? = null
    private var lp: WindowManager.LayoutParams? = null
    val shown: Boolean get() = view != null

    /** Where the button is, so the menu can open next to it. */
    val y: Int get() = lp?.y ?: 0

    fun show() {
        if (view != null) return
        val dm = ctx.resources.displayMetrics
        val size = (64 * dm.density).toInt()                    // big enough for shaky hands and weak eyes
        val v = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_play); setColorFilter(Color.WHITE)
            setPadding(size / 4, size / 4, size / 4, size / 4)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(0xFF0F766E.toInt()); setStroke((3 * dm.density).toInt(), Color.WHITE)
            }
            elevation = 14f; contentDescription = "Reader. Press to read this page."
        }
        val params = WindowManager.LayoutParams(size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = dm.widthPixels - size - 16; y = dm.heightPixels / 3 }
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = params.x; sy = params.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val mx = (e.rawX - dx).toInt(); val my = (e.rawY - dy).toInt()
                    if (abs(mx) > 12 || abs(my) > 12) moved = true
                    if (moved) { params.x = sx + mx; params.y = sy + my; wm.updateViewLayout(v, params) }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!moved) { v.performClick(); onTap() }; true }
                else -> false
            }
        }
        wm.addView(v, params)
        view = v
        lp = params
    }

    /** Keeps the button out of a screenshot or out of the way while something else is shown. */
    fun hide() { view?.visibility = View.INVISIBLE }
    fun unhide() { view?.visibility = View.VISIBLE }

    fun setReading(on: Boolean) {
        view?.setImageResource(if (on) R.drawable.ic_pause else R.drawable.ic_play)
    }

    fun remove() {
        view?.let { try { wm.removeView(it) } catch (e: Exception) { /* already gone */ } }
        view = null
        lp = null
    }
}
