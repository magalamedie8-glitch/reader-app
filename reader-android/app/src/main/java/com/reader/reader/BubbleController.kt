package com.reader.reader

import android.content.Context
import android.graphics.PixelFormat
import android.view.WindowManager
import android.widget.Toast

/**
 * The Reader button together with its menu. Both services (Accessibility, and screen-capture mode) use it,
 * so the button looks and behaves the same everywhere. [readPage] does the reading of the current screen.
 */
class BubbleController(
    private val ctx: Context,
    private val wm: WindowManager,
    private val type: Int,
    private val readPage: (pick: Boolean) -> Unit,
    private val onHidden: () -> Unit = {},
) {
    private val bubble = FloatingBubble(ctx, wm, type) { toggleMenu() }
    private var menu: BubbleMenu? = null
    private val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

    val shown: Boolean get() = bubble.shown

    fun show() { bubble.show(); bubble.setReading(PlayerService.instance?.playing == true) }
    fun remove() { closeMenu(); bubble.remove() }
    fun hide() { closeMenu(); bubble.hide() }
    fun unhide() = bubble.unhide()
    fun setReading(on: Boolean) = bubble.setReading(on)

    private fun toggleMenu() { if (menu != null) closeMenu() else openMenu() }

    private fun openMenu() {
        val player = PlayerService.instance
        val rate = Prefs(ctx).rate
        val items = listOf(
            if (player?.playing == true)
                BubbleMenu.Item(R.drawable.ic_pause, "Pause", primary = true) { closeMenu(); player?.pause() }
            else
                BubbleMenu.Item(R.drawable.ic_play, "Read", primary = true) { closeMenu(); readPage(false) },
            BubbleMenu.Item(R.drawable.ic_pick, "Pick") { closeMenu(); readPage(true) },
            BubbleMenu.Item(R.drawable.ic_save, "Save") { save() },
            BubbleMenu.Item(R.drawable.ic_speed, "Speed ${fmt(rate)}x") { changeSpeed(rate) },
            BubbleMenu.Item(R.drawable.ic_close, "Hide") { hideButton() },
        )
        val dm = ctx.resources.displayMetrics
        val top = bubble.y.coerceIn((24 * dm.density).toInt(), dm.heightPixels - (170 * dm.density).toInt())
        val m = BubbleMenu(ctx, items, top) { closeMenu() }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT)
        wm.addView(m, lp)
        menu = m
        bubble.hide()                                   // the menu takes the button's place while it is open
    }

    fun closeMenu() {
        menu?.let { try { wm.removeView(it) } catch (e: Exception) { /* already gone */ } }
        if (menu != null) bubble.unhide()
        menu = null
    }

    /** Keeps the text that is being read. This is the only thing Reader ever stores. */
    private fun save() {
        closeMenu()
        val text = PlayerService.currentText()
        if (text.isBlank()) { toast("Read something first, then press Save."); return }
        SavedStore.add(ctx, text, Prefs(ctx).lang)
        toast("Saved. Find it in the Reader app, under Saved.")
    }

    private fun changeSpeed(current: Float) {
        val next = speeds[(speeds.indexOf(current).let { if (it < 0) speeds.indexOf(1f) else it } + 1) % speeds.size]
        Prefs(ctx).rate = next
        PlayerService.rate = next
        PlayerService.instance?.let { if (it.playing) it.play(it.current) }      // carry on from this sentence at the new speed
        toast("Speed ${fmt(next)}x")
        closeMenu(); openMenu()                                       // show the new speed on the button
    }

    private fun hideButton() {
        closeMenu()
        Prefs(ctx).bubbleOn = false
        remove()
        toast("The Reader button is hidden. Open the Reader app to bring it back.")
        onHidden()
    }

    private fun fmt(r: Float) = if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    private fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
}
