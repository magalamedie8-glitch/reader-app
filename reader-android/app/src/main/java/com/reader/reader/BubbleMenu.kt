package com.reader.reader

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The row of big, labelled buttons that opens when the Reader button is tapped.
 * Words under every icon, so people who are learning to read can match the picture to the word.
 * Touching anywhere outside the row closes it.
 */
class BubbleMenu(
    ctx: Context,
    items: List<Item>,
    topPx: Int,
    private val onClose: () -> Unit,
) : FrameLayout(ctx) {

    class Item(val icon: Int, val label: String, val primary: Boolean = false, val onClick: () -> Unit)

    init {
        val dp = ctx.resources.displayMetrics.density
        setBackgroundColor(Color.argb(70, 0, 0, 0))
        setOnClickListener { onClose() }

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true                                  // taps on the row itself do not close it
            setPadding((6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { cornerRadius = 28 * dp; setColor(Color.WHITE) }
            elevation = 16f
        }
        for (item in items) panel.addView(cell(ctx, dp, item), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        addView(panel, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            topMargin = topPx; marginStart = (8 * dp).toInt(); marginEnd = (8 * dp).toInt()
        })
    }

    private fun cell(ctx: Context, dp: Float, item: Item): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true; isFocusable = true
            contentDescription = item.label
            setPadding((2 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt())
            setOnClickListener { item.onClick() }
        }
        val size = ((if (item.primary) 62 else 54) * dp).toInt()
        val icon = ImageView(ctx).apply {
            setImageResource(item.icon)
            setColorFilter(if (item.primary) Color.WHITE else Color.parseColor("#0F766E"))
            val pad = (size * 0.25f).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (item.primary) Color.parseColor("#0F766E") else Color.parseColor("#CCE9E4"))
            }
        }
        col.addView(icon, LinearLayout.LayoutParams(size, size))
        val label = TextView(ctx).apply {
            text = item.label
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1B1F2A"))
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(0, (6 * dp).toInt(), 0, 0)
        }
        col.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return col
    }
}
