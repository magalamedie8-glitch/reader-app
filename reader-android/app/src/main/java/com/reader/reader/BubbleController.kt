package com.reader.reader

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.View
import android.view.WindowManager
import android.widget.Toast

/**
 * The Reader button together with its menu and panels. Both services (Accessibility, and screen-capture mode) use it,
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
    private var panel: BubblePanel? = null

    val shown: Boolean get() = bubble.shown

    fun show() { bubble.show(); bubble.setReading(PlayerService.instance?.playing == true) }
    fun remove() { closeAll(); bubble.remove() }
    fun hide() { closeAll(); bubble.hide() }
    fun unhide() = bubble.unhide()
    fun setReading(on: Boolean) = bubble.setReading(on)

    private fun toggleMenu() { if (menu != null || panel != null) closeAll() else openMenu() }

    // ---- the menu: a column down the right edge ----
    private fun openMenu() {
        val player = PlayerService.instance
        val rate = Prefs(ctx).rate
        val items = listOf(
            if (player?.playing == true)
                BubbleMenu.Item(R.drawable.ic_pause, "Pause", primary = true) { closeAll(); player?.pause() }
            else
                BubbleMenu.Item(R.drawable.ic_play, "Read", primary = true) { closeAll(); readPage(false) },
            BubbleMenu.Item(R.drawable.ic_pick, "Pick") { closeAll(); readPage(true) },
            BubbleMenu.Item(R.drawable.ic_save, "Save") { save() },
            BubbleMenu.Item(R.drawable.ic_speed, "Speed ${fmt(rate)}x") { openPanel(BubblePanel.Mode.SPEED) },
            BubbleMenu.Item(R.drawable.ic_voice, "Voice") { openPanel(BubblePanel.Mode.VOICE) },
            BubbleMenu.Item(R.drawable.ic_house, "Reader") { openApp() },
            BubbleMenu.Item(R.drawable.ic_close, "Hide") { hideButton() },
        )
        val m = BubbleMenu(ctx, items) { closeAll() }
        addWindow(m)
        menu = m
        bubble.hide()                                   // the menu takes the button's place while it is open
    }

    // ---- sliders and voices, over the page ----
    private fun openPanel(mode: BubblePanel.Mode) {
        removeWindow(menu); menu = null
        val p = BubblePanel(ctx, mode, onChanged = { restartIfReading() }, onDone = { closeAll(); openMenu() })
        addWindow(p)
        panel = p
    }

    /** A setting changed while reading: carry on from the sentence being read, with the new setting. */
    private fun restartIfReading() {
        PlayerService.instance?.let { if (it.playing) it.play(it.current) }
    }

    fun closeAll() {
        val open = menu != null || panel != null
        removeWindow(menu); menu = null
        panel?.let { it.release(); removeWindow(it) }; panel = null
        if (open) bubble.unhide()
    }

    private fun addWindow(v: View) {
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT)
        wm.addView(v, lp)
    }

    private fun removeWindow(v: View?) {
        if (v != null) try { wm.removeView(v) } catch (e: Exception) { /* already gone */ }
    }

    // ---- actions ----
    /** Keeps the text that is being read. This is the only thing Reader ever stores. */
    private fun save() {
        closeAll()
        val text = PlayerService.currentText()
        if (text.isBlank()) { toast("Read something first, then press Save."); return }
        SavedStore.add(ctx, text, Prefs(ctx).lang)
        toast("Saved. Find it in the Reader app, under Saved.")
    }

    private fun openApp() {
        closeAll()
        try {
            ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (e: Exception) {
            toast("Open Reader from your list of apps.")
        }
    }

    private fun hideButton() {
        closeAll()
        Prefs(ctx).bubbleOn = false
        bubble.remove()
        toast("The Reader button is hidden. Press the Reader icon on your phone to bring it back.")
        onHidden()
    }

    private fun fmt(r: Float) = if (r == r.toInt().toFloat()) r.toInt().toString() else String.format(java.util.Locale.US, "%.1f", r)
    private fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
}
