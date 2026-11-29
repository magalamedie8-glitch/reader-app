package com.reader.reader

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import kotlin.math.abs

/**
 * The round Reader button that floats over other apps. Tap = read, press and hold = pick an area, drag = move.
 * [type] is the window type: an accessibility overlay (no permission needed) or an application overlay.
 */
class FloatingBubble(
    private val ctx: Context,
    private val wm: WindowManager,
    private val type: Int,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit,
) {
    private var view: ImageView? = null
    val shown: Boolean get() = view != null

    fun show() {
        if (view != null) return
        val dm = ctx.resources.displayMetrics
        val size = (56 * dm.density).toInt()
        val v = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_audio_lines); setColorFilter(Color.WHITE)
            setPadding(size / 4, size / 4, size / 4, size / 4)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF0F766E.toInt()) }
            elevation = 12f; contentDescription = "Read this screen"
        }
        val lp = WindowManager.LayoutParams(size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = dm.widthPixels - size - 16; y = dm.heightPixels / 3 }
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val mx = (e.rawX - dx).toInt(); val my = (e.rawY - dy).toInt()
                    if (abs(mx) > 12 || abs(my) > 12) moved = true
                    if (moved) { lp.x = sx + mx; lp.y = sy + my; wm.updateViewLayout(v, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        v.performClick()
                        if (e.eventTime - e.downTime >= ViewConfiguration.getLongPressTimeout()) onLongPress() else onTap()
                    }
                    true
                }
                else -> false
            }
        }
        wm.addView(v, lp)
        view = v
    }

    /** Keeps the button out of a screenshot or out of the way while something else is shown. */
    fun hide() { view?.visibility = View.INVISIBLE }
    fun unhide() { view?.visibility = View.VISIBLE }

    fun setReading(on: Boolean) {
        view?.setImageResource(if (on) R.drawable.ic_pause else R.drawable.ic_audio_lines)
    }

    fun remove() {
        view?.let { try { wm.removeView(it) } catch (e: Exception) { /* already gone */ } }
        view = null
    }
}
