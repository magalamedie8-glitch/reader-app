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
import android.widget.ScrollView
import android.widget.TextView

/**
 * The column of big, labelled buttons that opens down the right edge of the screen when the Reader button is tapped.
 * Words next to every icon, so people who are learning to read can match the picture to the word.
 * Touching anywhere outside the column closes it.
 */
class BubbleMenu(
    ctx: Context,
    items: List<Item>,
    private val onClose: () -> Unit,
) : FrameLayout(ctx) {

    class Item(val icon: Int, val label: String, val primary: Boolean = false, val onClick: () -> Unit)

    init {
        val dp = ctx.resources.displayMetrics.density
        setBackgroundColor(Color.argb(70, 0, 0, 0))
        setOnClickListener { onClose() }

        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            isClickable = true
            setPadding((6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt())
        }
        for (item in items) {
            column.addView(row(ctx, dp, item), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f).apply {
                gravity = Gravity.END; bottomMargin = (10 * dp).toInt()
            })
        }
        // A scroll view, so every button stays reachable on a short (sideways) screen.
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(column) }
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = (8 * dp).toInt() })
    }

    private fun row(ctx: Context, dp: Float, item: Item): View {
        val line = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true; isFocusable = true
            contentDescription = item.label
            setPadding((20 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply { cornerRadius = 40 * dp; setColor(Color.WHITE) }
            elevation = 8f
            setOnClickListener { item.onClick() }
        }
        val label = TextView(ctx).apply {
            text = item.label
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1B1F2A"))
            setPadding(0, 0, (14 * dp).toInt(), 0)
        }
        line.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val size = ((if (item.primary) 60 else 52) * dp).toInt()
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
        line.addView(icon, LinearLayout.LayoutParams(size, size))
        return line
    }
}
