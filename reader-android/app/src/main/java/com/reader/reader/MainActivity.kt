package com.reader.reader

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import java.io.File

/**
 * The whole app UI is the web app from the reader-web folder, shown in a WebView.
 * Native code only does what a browser cannot: the floating bubble and the camera/gallery hand-off.
 */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: PermissionRequest? = null

    // Screen-capture permission result -> start the bubble.
    private val projection = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == RESULT_OK && d != null) {
            ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java).putExtra("code", r.resultCode).putExtra("data", d))
            pushBubble(true)
        } else pushBubble(false)
    }

    // Notification permission (Android 13+) is only for showing the "Turn off" notification; continue either way.
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { askProjection() }

    // Camera permission for the in-app capture screen (the web page's live camera).
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        pendingWebPermission?.let { if (ok) it.grant(it.resources) else it.deny() }
        pendingWebPermission = null
    }

    // Photo picked from the gallery -> back to the web page's <input type="file">.
    private val files = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        fileCallback?.onReceiveValue(if (r.resultCode == RESULT_OK && uri != null) arrayOf(uri) else null)
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true

        web = WebView(this)
        setContentView(web)
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // Serves the files from assets/ at https://appassets.androidplatform.net/assets/...
        // (a real https origin, so ES modules and Tesseract's workers behave as in a browser).
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)
        }
        web.webChromeClient = object : WebChromeClient() {
            // Gallery picker for <input type="file">.
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = cb
                val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                return try { files.launch(Intent.createChooser(pick, "Choose a photo")); true }
                catch (e: Exception) { fileCallback = null; cb.onReceiveValue(null); false }
            }

            // Live camera (getUserMedia) for the capture screen.
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                        request.grant(request.resources)
                    else {
                        pendingWebPermission = request
                        cameraPermission.launch(Manifest.permission.CAMERA)
                    }
                }
            }
        }
        web.addJavascriptInterface(Bridge(), "ReaderNative")
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })
    }

    override fun onResume() { super.onResume(); if (::web.isInitialized) pushBubble(BubbleService.running) }

    // ---- what the web page can call: window.ReaderNative.* ----
    inner class Bridge {
        @JavascriptInterface fun isBubbleOn(): Boolean = BubbleService.running
        @JavascriptInterface fun openVoiceSettings() {
            runOnUiThread {
                try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            }
        }
        @JavascriptInterface fun setBubble(on: Boolean) { runOnUiThread { if (on) enableBubble() else disableBubble() } }
        @JavascriptInterface fun syncPrefs(lang: String, rate: Double, pick: Boolean) {
            val p = Prefs(this@MainActivity); p.lang = lang; p.rate = rate.toFloat(); p.pick = pick
        }
    }

    private fun pushBubble(on: Boolean) = web.post { web.evaluateJavascript("window.onBubbleState&&window.onBubbleState($on)", null) }

    private fun enableBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow \"Display over other apps\" for Reader, then turn the bubble on again.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            pushBubble(false)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        else askProjection()
    }

    private fun askProjection() =
        projection.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())

    private fun disableBubble() {
        startService(Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_STOP))
        pushBubble(false)
    }
}
