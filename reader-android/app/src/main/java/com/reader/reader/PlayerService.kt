package com.reader.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.content.Context
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale

/**
 * Reads the page's sentences aloud in the background, with notification and lock-screen controls.
 * The page sends the sentences (PlayerService.items) and hears back about progress through [listener].
 */
class PlayerService : Service() {
    companion object {
        const val ACTION_PLAY = "com.reader.reader.PLAY"
        const val ACTION_PAUSE = "com.reader.reader.PAUSE"
        const val ACTION_NEXT = "com.reader.reader.NEXT"
        const val ACTION_PREV = "com.reader.reader.PREV"
        const val ACTION_STOP = "com.reader.reader.PLAYER_STOP"   // not the bubble's STOP
        private const val CHANNEL = "reader_player"
        private const val NOTIFICATION_ID = 2
        private const val AHEAD = 4          // sentences waiting in the speech queue

        @Volatile var instance: PlayerService? = null
        @Volatile var items: List<String> = emptyList()
        @Volatile var lang: String = "en"
        @Volatile var title: String = "Reader"
        @Volatile var rate: Float = 1f
        /** Pause (ms) after each sentence; longer after titles and between paragraphs. */
        @Volatile var pauses: List<Int> = emptyList()
        /** Sleep minutes the page asked for, applied when the service starts. */
        @Volatile var pendingSleep: Int = 0
        /** Which page-side player loaded [items] (empty when the floating button did), so a page never replays someone else's text. */
        @Volatile var token: String = ""
        /** Everything that wants to hear about progress (the page, the floating button), as JSON text. */
        val observers = java.util.concurrent.CopyOnWriteArraySet<(String) -> Unit>()

        /** Read this text now, in the background (used by the floating button). */
        fun read(ctx: Context, text: String, title: String) {
            val pieces = Sentences.pieces(text)
            if (pieces.isEmpty()) return
            val prefs = Prefs(ctx)
            items = pieces.map { it.text }
            pauses = pieces.map { it.pauseAfter }
            lang = prefs.lang
            rate = prefs.rate
            PlayerService.title = title
            token = ""
            pendingSleep = 0
            val running = instance
            if (running != null) {
                Handler(Looper.getMainLooper()).post { running.play(0) }
                return
            }
            val i = Intent(ctx, PlayerService::class.java).setAction(ACTION_PLAY).putExtra("from", 0)
            try { ContextCompat.startForegroundService(ctx, i) }
            catch (e: Exception) { try { ctx.startService(i) } catch (e2: Exception) { /* not allowed right now */ } }
        }

        /** The text now loaded in the player (what was last read), for the Save button. Held in memory only. */
        fun currentText(): String = items.joinToString(" ") { it.trim() }

        fun state(): String = JSONObject().put("t", "state")
            .put("playing", instance?.playing == true).put("k", instance?.current ?: 0).toString()
    }

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    @Volatile private var gen = 0
    @Volatile var current = 0
        private set
    @Volatile var playing = false
        private set
    private var active = false        // the notification and lock-screen session are live
    private var foreground = false    // Android treats this as a foreground service right now
    private var flat = false
    private var usedLanguage = "en"
    private var baseVoice: android.speech.tts.Voice? = null     // the phone's default for the language
    private lateinit var session: MediaSession
    private var focus: AudioFocusRequest? = null
    private var sleepTask: Runnable? = null
    private var sleepSetting = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Reader playback", NotificationManager.IMPORTANCE_LOW))

        session = MediaSession(this, "Reader").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { play(current) }
                override fun onPause() { pause() }
                override fun onSkipToNext() { skip(1) }
                override fun onSkipToPrevious() { skip(-1) }
                override fun onStop() { stopAll() }
            })
            isActive = true
        }

        tts = TextToSpeech(this) { status ->
            ready = status == TextToSpeech.SUCCESS
            tts?.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                val (g, k) = ids(id) ?: return
                if (g != gen) return
                current = k
                emit(JSONObject().put("t", "range").put("k", k))
                main.post { refresh() }
            }
            override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) {
                val (g, k) = ids(id) ?: return
                if (g == gen) emit(JSONObject().put("t", "word").put("k", k).put("s", start).put("l", end - start))
            }
            override fun onDone(id: String?) = next(id)
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = next(id)
        })
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        // Android wants the foreground notice right after startForegroundService(), whatever the command.
        goForeground()
        when (i?.action) {
            ACTION_PLAY -> { play(i.getIntExtra("from", current)); sleep(pendingSleep) }
            ACTION_PAUSE -> pause()
            ACTION_NEXT -> skip(1)
            ACTION_PREV -> skip(-1)
            ACTION_STOP -> stopAll()
            else -> if (!playing) stopAll()
        }
        return START_NOT_STICKY
    }

    // ---- controls (also called by the page through MainActivity) ----
    fun play(from: Int) {
        if (items.isEmpty()) { stopAll(); return }
        current = from.coerceIn(0, items.lastIndex)
        gen++
        tts?.stop()
        playing = true
        if (!foreground) goForeground()      // coming back from pause: foreground again so it keeps going with the screen off
        requestFocus()
        val g = gen
        whenReady(g) {
            val used = pickLanguage(lang)
            emit(JSONObject().put("t", "voice").put("tag", used).put("has", true))
            tts?.setSpeechRate(rate)
            tts?.setPitch(Prefs(this).pitch)
            usedLanguage = used
            baseVoice = tts?.voice
            // Swahili/English voices stumble on the Luganda letter ŋ; 'n' is the closest sound.
            flat = used != lang && (lang == "lg" || lang == "xog")
            for (k in current..minOf(current + AHEAD - 1, items.lastIndex)) enqueue(k, g)
        }
        refresh()
        emitState()
    }

    fun pause() {
        gen++
        tts?.stop()
        playing = false
        foreground = false
        stopForeground(STOP_FOREGROUND_DETACH)    // keep the notification, but let the person swipe it away
        refresh()
        emitState()
    }

    fun skip(delta: Int) {
        if (items.isEmpty()) return
        play((current + delta).coerceIn(0, items.lastIndex))
    }

    /** Pause after this many minutes; 0 cancels. The timer lives here so it still works with the screen off. */
    fun sleep(minutes: Int) {
        if (minutes == sleepSetting && (minutes == 0 || sleepTask != null)) return   // already counting: skipping must not restart it
        sleepSetting = minutes
        sleepTask?.let { main.removeCallbacks(it) }
        sleepTask = null
        if (minutes > 0) {
            val t = Runnable { sleepTask = null; sleepSetting = 0; pause(); emit(JSONObject().put("t", "sleep")) }
            sleepTask = t
            main.postDelayed(t, minutes * 60_000L)
        }
    }

    fun stopAll() {
        gen++
        tts?.stop()
        playing = false
        active = false
        foreground = false
        sleep(0)
        abandonFocus()
        emitState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---- speaking ----
    private fun enqueue(k: Int, g: Int) {
        val s = items.getOrNull(k) ?: return
        val said = if (token.isEmpty()) Spoken.clean(s, lang).ifBlank { " " } else s     // the page cleans its own
        val text = if (flat) said.replace('ŋ', 'n').replace('Ŋ', 'N') else said
        // A title (followed by the long pause) is read a little slower and higher.
        val isTitle = (pauses.getOrNull(k) ?: 0) >= Sentences.HEADING_PAUSE
        val first = pauses.indexOfFirst { it >= Sentences.HEADING_PAUSE }
        applyChosenVoice(if (!isTitle) "" else if (k == first) "title" else "sub")
        tts?.setSpeechRate(if (isTitle) rate * 0.9f else rate)
        tts?.setPitch(Prefs(this).pitch * if (isTitle) 1.08f else 1f)
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "$g:$k")
        val pause = pauses.getOrNull(k) ?: 0
        if (pause > 0) tts?.playSilentUtterance(pause.toLong(), TextToSpeech.QUEUE_ADD, "$g:$k:pause")   // a real gap: title, paragraph
    }

    /** The voice for this role ("title", "sub" or "" for paragraphs); a role with no choice uses the paragraph voice. */
    private fun applyChosenVoice(role: String) {
        val prefs = Prefs(this)
        val language = Locale.forLanguageTag(usedLanguage).language
        fun find(name: String?) = tts?.voices?.firstOrNull { it.name == name && it.locale.language == language }
        val v = (if (role.isEmpty()) null else find(prefs.voiceFor("$lang:$role"))) ?: find(prefs.voiceFor(lang)) ?: baseVoice
        if (v != null) tts?.voice = v
    }

    private fun next(id: String?) {
        val (g, k) = ids(id) ?: return
        if (g != gen) return
        if (k >= items.lastIndex) main.post { finished() } else enqueue(k + AHEAD, g)
    }

    private fun finished() {
        emit(JSONObject().put("t", "done"))
        current = 0
        stopAll()
    }

    private fun ids(id: String?): Pair<Int, Int>? {
        val p = id?.split(":") ?: return null
        if (p.size != 2) return null
        return (p[0].toIntOrNull() ?: return null) to (p[1].toIntOrNull() ?: return null)
    }

    private fun pickLanguage(tag: String): String {
        for (t in listOf(tag, "sw", "en"))
            if ((tts?.setLanguage(Locale.forLanguageTag(t)) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE) return t
        return "en"
    }

    private fun whenReady(g: Int, tries: Int = 0, f: () -> Unit) {
        if (gen != g) return
        if (ready) f() else if (tries < 20) main.postDelayed({ whenReady(g, tries + 1, f) }, 250)
    }

    // ---- audio focus: pause for calls and other apps' sound ----
    private fun requestFocus() {
        val am = getSystemService(AudioManager::class.java)
        val req = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post { pause() }
            }.build().also { focus = it }
        am.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
    }

    // ---- notification, lock screen and the page ----
    private fun goForeground() {
        active = true
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            foreground = true
        } catch (e: Exception) {
            // Android refused a background start; harmless for pause/stop, and play from the notification is allowed.
        }
    }

    private fun refresh() {
        if (!active) return
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, current.toLong(), 1f)
            .build())
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Reader").build())
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun action(icon: Int, label: String, action: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(this, code, Intent(this, PlayerService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build()
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_audio_lines)
            .setContentTitle(title)
            .setContentText(if (items.isEmpty()) "" else "Sentence ${current + 1} of ${items.size}")
            .setContentIntent(open)
            .setDeleteIntent(PendingIntent.getService(this, 6, Intent(this, PlayerService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))   // swiping a paused notification away ends the player
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(R.drawable.ic_prev, "Previous", ACTION_PREV, 1))
            .addAction(if (playing) action(R.drawable.ic_pause, "Pause", ACTION_PAUSE, 2) else action(R.drawable.ic_play, "Play", ACTION_PLAY, 3))
            .addAction(action(R.drawable.ic_next, "Next", ACTION_NEXT, 4))
            .addAction(action(R.drawable.ic_close, "Stop", ACTION_STOP, 5))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun emit(o: JSONObject) { val s = o.toString(); observers.forEach { it(s) } }
    private fun emitState() { val s = state(); observers.forEach { it(s) } }

    override fun onDestroy() {
        instance = null
        sleepTask?.let { main.removeCallbacks(it) }
        abandonFocus()
        tts?.shutdown()
        session.release()
        super.onDestroy()
    }
}
