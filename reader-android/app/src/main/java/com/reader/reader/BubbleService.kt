package com.reader.reader

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.*
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.google.mlkit.vision.common.InputImage
import kotlin.math.abs

/** Floating bubble: tap to read the current screen aloud, tap again to stop, drag to move. */
class BubbleService : Service() {
    companion object {
        const val ACTION_STOP = "com.reader.reader.STOP"
        @Volatile var running = false
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var view: ImageView? = null
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vdisplay: VirtualDisplay? = null
    private var speaker: Speaker? = null
    private var overlay: SelectOverlay? = null
    private var reading = false
    private var w = 0
    private var h = 0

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
        speaker = Speaker(this) { setReading(false) }
        showBubble()
        running = true
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("reader", "Reader bubble", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "reader").setContentTitle("Reader bubble is on")
            .setSmallIcon(R.drawable.ic_audio_lines).addAction(0, "Turn off", stop).build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun showBubble() {
        val size = (56 * resources.displayMetrics.density).toInt()
        val v = ImageView(this).apply {
            setImageResource(R.drawable.ic_audio_lines); setColorFilter(Color.WHITE)
            setPadding(size / 4, size / 4, size / 4, size / 4)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF0F766E.toInt()) }
            elevation = 12f; contentDescription = "Read this screen"
        }
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = w - size - 16; y = h / 3 }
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
                MotionEvent.ACTION_UP -> { if (!moved) { v.performClick(); onTap() }; true }
                else -> false
            }
        }
        wm.addView(v, lp); view = v
    }

    private fun onTap() {
        if (reading) { speaker?.stop(); setReading(false); return }
        view?.visibility = View.INVISIBLE   // keep the bubble out of the screenshot
        ui.postDelayed({ grab() }, 200)
    }

    private fun grab() {
        val img = reader?.acquireLatestImage()
        if (img == null) { view?.visibility = View.VISIBLE; toast("Nothing captured yet, tap again"); return }
        val p = img.planes[0]
        val pad = (p.rowStride - p.pixelStride * img.width) / p.pixelStride
        val full = Bitmap.createBitmap(img.width + pad, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(p.buffer); img.close()
        val shot = Bitmap.createBitmap(full, 0, 0, w, h)
        toast("Reading…")
        Ocr.words(InputImage.fromBitmap(shot, 0), { words ->
            if (words.isEmpty()) { view?.visibility = View.VISIBLE; toast("No text found on this screen") }
            else if (Prefs(this).pick) showSelect(shot, words)
            else { view?.visibility = View.VISIBLE; startReading(Select.textOf(words, words.indices.toSet())) }
        }, { view?.visibility = View.VISIBLE; toast("Could not read the screen") })
    }

    /** Freeze the screen and let the person drag over the text they want read (like the Windows snip tool). */
    private fun showSelect(shot: Bitmap, words: List<OcrWord>) {
        val o = SelectOverlay(this, shot, words, { text -> closeSelect(); startReading(text) }, { closeSelect() })
        val lp = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
        wm.addView(o, lp)
        overlay = o
    }

    private fun closeSelect() {
        overlay?.let { wm.removeView(it) }
        overlay = null
        view?.visibility = View.VISIBLE
    }

    private fun startReading(text: String) {
        PlayerService.instance?.pause()      // one voice at a time
        val prefs = Prefs(this)
        speaker?.apply { rate = prefs.rate; read(text, prefs.lang) }
        setReading(true)
    }

    private fun setReading(on: Boolean) {
        reading = on
        view?.setImageResource(if (on) R.drawable.ic_pause else R.drawable.ic_audio_lines)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        running = false
        overlay?.let { wm.removeView(it) }; overlay = null
        view?.let { wm.removeView(it) }; view = null
        vdisplay?.release(); reader?.close(); projection?.stop(); speaker?.shutdown()
        super.onDestroy()
    }
}
