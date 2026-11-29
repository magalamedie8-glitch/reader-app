package com.reader.reader

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.google.mlkit.vision.common.InputImage
import org.json.JSONObject

/**
 * Lets Reader read the real text of any page. It shows the Reader button over other apps (no overlay or
 * screen-recording permission needed) and, when the button is tapped, reads that screen's text.
 * It does nothing else: it never listens to events, never stores text, and only looks at the screen on a tap.
 * Pictures of text (no real text on screen) fall back to a screenshot and on-device OCR (Android 11+).
 */
class ReaderAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: ReaderAccessibilityService? = null
        /** Set by the app just before it opens Accessibility settings, so the button appears once the person is back. */
        @Volatile var wantBubble = false
        val bubbleShown: Boolean get() = instance?.bubble?.shown == true
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var bubble: FloatingBubble? = null
    private var overlay: SelectOverlay? = null

    // Keeps the button's icon (play / pause) in step with the player.
    private val observer: (String) -> Unit = { json ->
        ui.post {
            try {
                val o = JSONObject(json)
                when (o.optString("t")) {
                    "state" -> bubble?.setReading(o.optBoolean("playing"))
                    "done" -> bubble?.setReading(false)
                }
            } catch (e: Exception) { /* ignore */ }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bubble = FloatingBubble(this, wm, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, { onTap() }, { onHold() })
        PlayerService.observers.add(observer)
        if (wantBubble) { wantBubble = false; showBubble() }
    }

    fun showBubble() {
        bubble?.show()
        bubble?.setReading(PlayerService.instance?.playing == true)
    }

    fun hideBubble() {
        closeSelect()
        bubble?.remove()
    }

    // No events are used; the service only works when the button is tapped.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cleanUp()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanUp()
        super.onDestroy()
    }

    private fun cleanUp() {
        PlayerService.observers.remove(observer)
        hideBubble()
        instance = null
    }

    // ---- the button ----
    private fun onTap() {
        val player = PlayerService.instance
        if (player?.playing == true) { player.pause(); return }       // tap again to stop
        read(pick = false)
    }

    private fun onHold() = read(pick = true)

    private fun read(pick: Boolean) {
        bubble?.hide()                                  // keep the button out of the text and the screenshot
        ui.postDelayed({ capture(pick) }, 150)
    }

    private fun capture(pick: Boolean) {
        val dm = resources.displayMetrics
        val root = rootInActiveWindow
        val blocks = if (root != null) ScreenText.collect(root, Rect(0, 0, dm.widthPixels, dm.heightPixels)) else emptyList()
        if (ScreenText.totalChars(blocks) >= 80) {
            // Real text: read it as it is.
            deliver(null, blocks.mapIndexed { i, b -> OcrWord(b.text, b.box, i) }, pick, loose = true)
        } else if (Build.VERSION.SDK_INT >= 30) {
            ocrFallback(pick)                           // a picture of text, a game, a drawing app...
        } else {
            bubble?.unhide()
            toast("Nothing readable here. Screen-capture mode can read pictures of text.")
        }
    }

    @RequiresApi(30)
    private fun ocrFallback(pick: Boolean) {
        toast("Reading the picture…")
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                val hw = r.hardwareBuffer
                val bmp = Bitmap.wrapHardwareBuffer(hw, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                hw.close()
                if (bmp == null) { bubble?.unhide(); toast("Could not read the screen"); return }
                Ocr.words(InputImage.fromBitmap(bmp, 0),
                    { words -> deliver(bmp, words, pick, loose = false) },
                    { bubble?.unhide(); toast("Could not read the screen") })
            }
            override fun onFailure(errorCode: Int) { bubble?.unhide(); toast("Could not look at the screen. Try again in a moment.") }
        })
    }

    /** Read everything, or let the person drag over what they want. */
    private fun deliver(shot: Bitmap?, words: List<OcrWord>, pick: Boolean, loose: Boolean) {
        if (words.isEmpty()) { bubble?.unhide(); toast("No text found on this screen"); return }
        if (pick) showSelect(shot, words, loose)
        else { bubble?.unhide(); PlayerService.read(this, Select.textOf(words, words.indices.toSet()), "Reader") }
    }

    private fun showSelect(shot: Bitmap?, words: List<OcrWord>, loose: Boolean) {
        val dm = resources.displayMetrics
        val o = SelectOverlay(this, shot, words, loose,
            { text -> closeSelect(); PlayerService.read(this, text, "Reader") }, { closeSelect() })
        val lp = WindowManager.LayoutParams(dm.widthPixels, dm.heightPixels, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
        wm.addView(o, lp)
        overlay = o
    }

    private fun closeSelect() {
        overlay?.let { try { wm.removeView(it) } catch (e: Exception) { /* already gone */ } }
        overlay = null
        bubble?.unhide()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
