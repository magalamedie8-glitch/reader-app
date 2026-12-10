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
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset
import org.json.JSONArray
import org.json.JSONObject

/**
 * The whole app UI is the web app from the reader-web folder, shown in a WebView.
 * Native code only does what a browser cannot: the floating bubble and the camera/gallery hand-off.
 */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: PermissionRequest? = null

    // Something shared to Reader, waiting for the page to pick it up (JSON), and a shared picture's address.
    @Volatile private var pendingShare: String? = null
    @Volatile private var sharedUri: Uri? = null
    @Volatile private var sharedMime: String? = null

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

    // Asked once before the first background reading, so the player's notification can show (Android 13+).
    private var askedPlayerNotification = false
    private val playerNotification = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Progress from the background player goes to the page while it is on screen.
    private val playerObserver: (String) -> Unit = { json ->
        runOnUiThread { if (::web.isInitialized) web.evaluateJavascript("window.onNative&&window.onNative($json)", null) }
    }
    private fun bubbleIsOn() = BubbleService.running || ReaderAccessibilityService.bubbleShown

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
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/shared/", SharedFile())
            .build()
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
                val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
                val book = p.acceptTypes.any { it.contains("epub") }
                pick.setType(if (book) "*/*" else "image/*")      // some phones do not label EPUB files
                return try { files.launch(Intent.createChooser(pick, if (book) "Choose a book" else "Choose a photo")); true }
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

        PlayerService.observers.add(playerObserver)

        if (b == null) handleIntent(intent)   // a fresh start (not a screen rotation)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })
    }

    // The page reads a shared picture from https://appassets.androidplatform.net/shared/file
    private inner class SharedFile : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            val uri = sharedUri ?: return null
            return try { WebResourceResponse(sharedMime ?: "image/*", null, contentResolver.openInputStream(uri)) }
            catch (e: Exception) { null }
        }
    }

    /** Text or a link shared to Reader, a shared picture, or "Read with Reader" from a text selection. */
    private fun handleIntent(i: Intent?) {
        i ?: return
        // A book tapped in the file manager, or shared to Reader.
        if (i.type == "application/epub+zip") {
            val uri = i.data ?: IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
            if (uri != null) {
                sharedUri = uri; sharedMime = i.type
                pendingShare = JSONObject().put("kind", "book").toString()
            }
        } else when (i.action) {
            Intent.ACTION_SEND -> {
                val type = i.type ?: ""
                if (type.startsWith("image/")) {
                    val uri = IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
                    if (uri != null) {
                        sharedUri = uri; sharedMime = type
                        pendingShare = JSONObject().put("kind", "image").toString()
                    }
                } else {
                    val text = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    if (!text.isNullOrBlank())
                        pendingShare = JSONObject().put("kind", "text").put("text", text)
                            .put("title", i.getStringExtra(Intent.EXTRA_SUBJECT) ?: "").toString()
                }
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val text = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                if (!text.isNullOrBlank()) pendingShare = JSONObject().put("kind", "text").put("text", text).toString()
            }
        }
        if (pendingShare != null && ::web.isInitialized) web.post { web.evaluateJavascript("window.onShared&&window.onShared()", null) }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }

    override fun onResume() {
        super.onResume()
        if (::web.isInitialized) {
            if (Prefs(this).bubbleOn) ReaderAccessibilityService.instance?.showBubble()   // always there once allowed
            pushBubble(bubbleIsOn())
            // Reading went on while the app was away: let the page catch up.
            web.post { web.evaluateJavascript("window.onNative&&window.onNative(${PlayerService.state()})", null) }
        }
    }

    override fun onDestroy() {
        sampler?.shutdown()
        sampler = null
        PlayerService.observers.remove(playerObserver)
        super.onDestroy()
    }

    // ---- what the web page can call: window.ReaderNative.* ----
    // Used only to list voices and play samples on the voice cards.
    private var sampler: android.speech.tts.TextToSpeech? = null

    private fun withSampler(block: (android.speech.tts.TextToSpeech) -> Unit) {
        sampler?.let { block(it); return }
        var made: android.speech.tts.TextToSpeech? = null
        made = android.speech.tts.TextToSpeech(this) { status ->
            runOnUiThread { made?.let { if (status == android.speech.tts.TextToSpeech.SUCCESS) { sampler = it; block(it) } else it.shutdown() } }
        }
    }

    inner class Bridge {
        @JavascriptInterface fun updateRepo(): String = getString(R.string.update_repo)
        /** Opens the download in the browser; Android then asks the person to approve the install. */
        @JavascriptInterface fun openUpdate(url: String) = runOnUiThread {
            if (url.startsWith("https://github.com/${getString(R.string.update_repo)}/releases/")) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                catch (e: Exception) { Toast.makeText(this@MainActivity, "No browser found", Toast.LENGTH_SHORT).show() }
            }
        }
        @JavascriptInterface fun mainOnly(): Boolean = Prefs(this@MainActivity).mainOnly
        @JavascriptInterface fun setMainOnly(on: Boolean) { Prefs(this@MainActivity).mainOnly = on }
        /** Installed voices for the language (else Swahili, else English), sent to window.onVoices. */
        @JavascriptInterface fun listVoices(tag: String) = runOnUiThread {
            withSampler { t ->
                val all = t.voices?.filter { "notInstalled" !in it.features } ?: emptyList()
                val found = listOf(tag.substringBefore(":"), "sw", "en").map { code ->
                    val language = java.util.Locale.forLanguageTag(code).language
                    all.filter { it.locale.language == language }.sortedBy { it.name }
                }.firstOrNull { it.isNotEmpty() } ?: emptyList()
                val list = JSONArray()
                for (v in found) list.put(JSONObject().put("id", v.name).put("lang", v.locale.toLanguageTag()).put("online", v.isNetworkConnectionRequired))
                val out = JSONObject().put("selected", Prefs(this@MainActivity).voiceFor(tag) ?: "").put("list", list)
                web.evaluateJavascript("window.onVoices&&window.onVoices(${JSONObject.quote(out.toString())})", null)
            }
        }
        @JavascriptInterface fun hearVoice(name: String, sample: String) = runOnUiThread {
            withSampler { t ->
                t.voices?.firstOrNull { it.name == name }?.let { t.voice = it }
                t.speak(sample, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "sample")
            }
        }
        @JavascriptInterface fun useVoice(tag: String, name: String) { Prefs(this@MainActivity).setVoice(tag, name.ifEmpty { null }) }
        @JavascriptInterface fun isBubbleOn(): Boolean = bubbleIsOn()

        /** Is Reader allowed to read the real text of pages (Accessibility settings)? */
        @JavascriptInterface fun accessibilityOn(): Boolean = isAccessibilityEnabled()
        @JavascriptInterface fun openAccessibility() {
            Prefs(this@MainActivity).bubbleOn = true            // the button appears as soon as Reader is switched on there
            runOnUiThread { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        /** Android 13+ greys out Accessibility for apps installed from a file until "Allow restricted settings" is chosen here. */
        @JavascriptInterface fun openAppInfo() {
            runOnUiThread { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        }
        /** The other way, for phones where Accessibility cannot be used: read a picture of the screen. */
        @JavascriptInterface fun startCaptureMode() { runOnUiThread { startCaptureBubble() } }
        @JavascriptInterface fun nativeRate(): Double = Prefs(this@MainActivity).rate.toDouble()
        @JavascriptInterface fun appVersion(): String =
            try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }

        // ---- Saved texts: the only thing Reader keeps, and only when the person presses Save ----
        @JavascriptInterface fun savedAll(): String = SavedStore.all(this@MainActivity).toString()
        @JavascriptInterface fun savedAdd(text: String, lang: String) { SavedStore.add(this@MainActivity, text, lang) }
        @JavascriptInterface fun savedClear() { SavedStore.clear(this@MainActivity) }

        // ---- background player (the page's play button, when it runs inside the app) ----
        @JavascriptInterface fun playerLoad(itemsJson: String, lang: String, title: String, token: String, pausesJson: String) {
            val a = JSONArray(itemsJson)
            PlayerService.items = List(a.length()) { a.getString(it) }
            PlayerService.pauses = try { val p = JSONArray(pausesJson); List(p.length()) { p.getInt(it) } } catch (e: Exception) { emptyList() }
            PlayerService.lang = lang
            PlayerService.title = title
            PlayerService.token = token
        }
        /** Who loaded the player's text last; lets the page notice when the Reader button replaced it. */
        @JavascriptInterface fun playerToken(): String = PlayerService.token
        @JavascriptInterface fun playerPlay(from: Int, rate: Double, sleepMinutes: Int) {
            PlayerService.rate = rate.toFloat()
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= 33 && !askedPlayerNotification &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    askedPlayerNotification = true
                    playerNotification.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                PlayerService.pendingSleep = sleepMinutes
                val running = PlayerService.instance
                if (running != null) { running.play(from); running.sleep(sleepMinutes) }
                else ContextCompat.startForegroundService(this@MainActivity,
                    Intent(this@MainActivity, PlayerService::class.java).setAction(PlayerService.ACTION_PLAY).putExtra("from", from))
            }
        }
        @JavascriptInterface fun playerPause() { runOnUiThread { PlayerService.instance?.pause() } }
        @JavascriptInterface fun playerStop() { runOnUiThread { PlayerService.instance?.stopAll() } }
        @JavascriptInterface fun playerSleep(minutes: Int) { runOnUiThread { PlayerService.instance?.sleep(minutes) } }

        /** What was shared to Reader (JSON), or "" if nothing. Taking it clears it, so nothing is kept. */
        @JavascriptInterface fun takeShare(): String { val s = pendingShare ?: ""; pendingShare = null; return s }

        /** Downloads a web page here in the app, which has none of the browser's cross-site limits. */
        @JavascriptInterface fun fetchPage(id: String, url: String) {
            Thread {
                var ok = false
                var out = ""
                try {
                    val u = URL(url)
                    require(u.protocol == "https") { "Only https links can be opened." }
                    val c = (u.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 12000; readTimeout = 15000; instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36")
                        setRequestProperty("Accept", "text/html,application/xhtml+xml")
                        setRequestProperty("Accept-Language", "en,lg;q=0.8,sw;q=0.6")
                    }
                    if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
                    val type = c.contentType ?: ""
                    if (type.isNotEmpty() && !type.contains("html", true) && !type.contains("text", true)) error("That link is not a web page.")
                    val buf = ByteArrayOutputStream()
                    val tmp = ByteArray(8192)
                    var total = 0
                    c.inputStream.use { s -> while (total < 2_500_000) { val n = s.read(tmp); if (n < 0) break; buf.write(tmp, 0, n); total += n } }
                    val name = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1) ?: "UTF-8"
                    val cs = try { Charset.forName(name) } catch (e: Exception) { Charsets.UTF_8 }
                    out = String(buf.toByteArray(), cs)
                    ok = true
                } catch (e: Exception) { out = e.message ?: "failed" }
                val js = "window.onPage&&window.onPage(${JSONObject.quote(id)},$ok,${JSONObject.quote(out)})"
                runOnUiThread { web.evaluateJavascript(js, null) }
            }.start()
        }
        /** Reads a photo with ML Kit, which is inside the APK, so it works with no internet. */
        @JavascriptInterface fun ocrImage(id: String, base64: String) {
            fun reply(ok: Boolean, out: String) = runOnUiThread {
                web.evaluateJavascript("window.onOcr&&window.onOcr(${JSONObject.quote(id)},$ok,${JSONObject.quote(out)})", null)
            }
            try {
                val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Not a picture")
                Ocr.words(com.google.mlkit.vision.common.InputImage.fromBitmap(bmp, 0), { words ->
                    val list = JSONArray()
                    for (w in words) list.put(JSONObject().put("text", w.text).put("line", w.line).put("block", w.block)
                        .put("bbox", JSONObject().put("x0", w.box.left).put("y0", w.box.top).put("x1", w.box.right).put("y1", w.box.bottom)))
                    reply(true, list.toString())
                }, { reply(false, it.message ?: "failed") })
            } catch (e: Exception) { reply(false, e.message ?: "failed") }
        }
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

    /** Turns the Reader button on. When Reader is not yet allowed in Accessibility settings, the page shows the setup steps. */
    private fun enableBubble() {
        Prefs(this).bubbleOn = true
        val service = ReaderAccessibilityService.instance
        if (service != null) { service.showBubble(); pushBubble(true) } else pushBubble(false)
    }

    private fun isAccessibilityEnabled() = Access.enabled(this)

    private fun startCaptureBubble() {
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
        Prefs(this).bubbleOn = false
        ReaderAccessibilityService.instance?.hideBubble()
        if (BubbleService.running) startService(Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_STOP))
        pushBubble(false)
    }
}
