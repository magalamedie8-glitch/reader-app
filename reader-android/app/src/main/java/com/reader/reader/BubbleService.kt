package com.reader.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.google.mlkit.vision.common.InputImage
import org.json.JSONObject

/**
 * Screen-capture mode of the Reader button, for phones where Accessibility is not turned on (or older than Android 11).
 * It reads a picture of the screen with on-device OCR. Tap = read everything, press and hold = pick an area.
 * (With Accessibility on, ReaderAccessibilityService shows the button instead and reads the real text.)
 */
class BubbleService : Service() {
    companion object {
        const val ACTION_STOP = "com.reader.reader.STOP"
        @Volatile var running = false
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var bubble: FloatingBubble? = null
    private var overlay: SelectOverlay? = null
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vdisplay: VirtualDisplay? = null
    private var w = 0
    private var h = 0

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

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i == null || i.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val code = i.getIntExtra("code", 0)
        val data = IntentCompat.getParcelableExtra(i, "data", Intent::class.java)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        startAsForeground()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val m = resources.displayMetrics; w = m.widthPixels; h = m.heightPixels
        projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data).also {
            it.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, ui)
        }
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        vdisplay = projection!!.createVirtualDisplay("reader", w, h, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, null)
        bubble = FloatingBubble(this, wm, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, { onTap() }, { grab(pick = true) })
            .also { it.show(); it.setReading(PlayerService.instance?.playing == true) }
        PlayerService.observers.add(observer)
        running = true
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("reader", "Reader button", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "reader").setContentTitle("Reader button is on")
            .setSmallIcon(R.drawable.ic_audio_lines).addAction(0, "Turn off", stop).build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun onTap() {
        val player = PlayerService.instance
        if (player?.playing == true) { player.pause(); return }      // tap again to stop
        grab(pick = false)
    }

    private fun grab(pick: Boolean) {
        bubble?.hide()                                  // keep the button out of the screenshot
        ui.postDelayed({ capture(pick) }, 200)
    }

    private fun capture(pick: Boolean) {
        val img = reader?.acquireLatestImage()
        if (img == null) { bubble?.unhide(); toast("Nothing captured yet, tap again"); return }
        val p = img.planes[0]
        val pad = (p.rowStride - p.pixelStride * img.width) / p.pixelStride
        val full = Bitmap.createBitmap(img.width + pad, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(p.buffer); img.close()
        val shot = Bitmap.createBitmap(full, 0, 0, w, h)
        toast("Reading…")
        Ocr.words(InputImage.fromBitmap(shot, 0), { words ->
            if (words.isEmpty()) { bubble?.unhide(); toast("No text found on this screen") }
            else if (pick) showSelect(shot, words)
            else { bubble?.unhide(); PlayerService.read(this, Select.textOf(words, words.indices.toSet()), "Reader") }
        }, { bubble?.unhide(); toast("Could not read the screen") })
    }

    private fun showSelect(shot: Bitmap, words: List<OcrWord>) {
        val o = SelectOverlay(this, shot, words, false,
            { text -> closeSelect(); PlayerService.read(this, text, "Reader") }, { closeSelect() })
        val lp = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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

    override fun onDestroy() {
        running = false
        PlayerService.observers.remove(observer)
        closeSelect()
        bubble?.remove(); bubble = null
        vdisplay?.release(); reader?.close(); projection?.stop()
        super.onDestroy()
    }
}
