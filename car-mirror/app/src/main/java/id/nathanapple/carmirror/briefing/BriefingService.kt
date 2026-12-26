package id.nathanapple.carmirror.briefing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.service.media.MediaBrowserService
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import id.nathanapple.carmirror.R
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Reads updates aloud as an Android Auto media app. While playing it reads everything unheard,
 * then keeps checking for new updates, releasing the speakers in between. State is main thread only.
 */
class BriefingService : MediaBrowserService() {
    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor()
    private val playlist = Playlist()
    private lateinit var settings: Settings
    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private var tts: TextToSpeech? = null
    private var player: MediaPlayer? = null

    private var ttsReady: Boolean? = null // null until the engine has answered
    private var live = false // the user pressed play and hasn't paused
    private var speaking = false
    private var interrupted = false // another app holds the speakers briefly, e.g. a phone call
    private var resumeCurrent = false // paused part-way through an update
    private var utterance = 0
    private var updatedAt: Date? = null
    private var error: String? = null
    private var destroyed = false

    private val speech = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(speech)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(::onFocusChange, main)
            .build()
    }

    // Don't carry on through the phone's own speaker when the car disconnects.
    private val disconnected = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }
    private var watchingDisconnect = false

    private val poll = Runnable { refresh() }

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        audio = getSystemService(AudioManager::class.java)
        session = MediaSession(this, "Briefing").apply {
            setCallback(controls, main)
            setSessionActivity(openSetup())
        }
        sessionToken = session.sessionToken
        connectSpeech()
        publish()
    }

    // --- Android Auto browsing ---

    override fun onGetRoot(client: String, uid: Int, hints: Bundle?): BrowserRoot? {
        // Updates may be confidential, so only this app, the system and Android Auto may read them.
        val owned = packageManager.getPackagesForUid(uid)?.contains(client) == true
        val allowed = uid == Process.myUid() || uid == Process.SYSTEM_UID || (owned && client == ANDROID_AUTO)
        return if (allowed) BrowserRoot(ROOT, null) else null
    }

    override fun onLoadChildren(parent: String, result: Result<List<MediaBrowser.MediaItem>>) {
        if (playlist.items.isEmpty() && error == null) refresh() // Notifies the car when it arrives.
        result.sendResult(
            playlist.items.mapIndexed { i, update ->
                MediaBrowser.MediaItem(
                    MediaDescription.Builder().setMediaId("$i").setTitle(update.title).setSubtitle(update.text).build(),
                    MediaBrowser.MediaItem.FLAG_PLAYABLE,
                )
            },
        )
    }

    // --- Controls ---

    private val controls = object : MediaSession.Callback() {
        override fun onPlay() = play()
        override fun onPlayFromSearch(query: String?, extras: Bundle?) = play()
        override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) = skipTo(mediaId.toIntOrNull() ?: 0)
        override fun onSkipToNext() = skipTo(playlist.currentIndex() + 1)
        override fun onSkipToPrevious() = skipTo((playlist.currentIndex() - 1).coerceAtLeast(0))
        override fun onPause() = pause()
        override fun onStop() = pause()
        override fun onCustomAction(action: String, extras: Bundle?) {
            if (action == ACTION_RELOAD) reloadSettings()
        }
    }

    private fun play() {
        if (live) return
        goLive()
        val current = playlist.current
        if (resumeCurrent && current != null) speak(current)
        refresh()
    }

    private fun skipTo(index: Int) {
        val update = playlist.jumpTo(index) ?: return
        if (!live) goLive()
        speak(update)
        schedulePoll()
    }

    private fun goLive() {
        live = true
        error = null
        session.isActive = true
        if (ttsReady == false) connectSpeech() // Null means a connection is already under way.
        // Keeps speech and checking going when the phone is locked.
        startForegroundService(Intent(this, BriefingService::class.java))
        if (!watchingDisconnect) {
            registerReceiver(disconnected, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            watchingDisconnect = true
        }
        publish()
    }

    private fun pause() {
        resumeCurrent = speaking || interrupted
        live = false
        interrupted = false
        silence()
        audio.abandonAudioFocusRequest(focus)
        main.removeCallbacks(poll)
        if (watchingDisconnect) {
            unregisterReceiver(disconnected)
            watchingDisconnect = false
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        publish()
    }

    private fun fail(message: String) {
        pause()
        error = message
        publish()
    }

    private fun reloadSettings() {
        pause()
        resumeCurrent = false
        error = null
        updatedAt = null
        playlist.load(emptyList())
        if (ttsReady == true) chooseVoice()
        refresh()
    }

    // --- Loading ---

    private fun schedulePoll() {
        main.removeCallbacks(poll)
        if (live) main.postDelayed(poll, POLL_MS)
    }

    private fun refresh() {
        main.removeCallbacks(poll)
        val source = settings.url
        network.execute {
            val loaded = runCatching { settings.fetch() }
            main.post { if (!destroyed && source == settings.url) onLoaded(loaded) }
        }
    }

    private fun onLoaded(loaded: kotlin.Result<List<Update>>) {
        loaded.onSuccess {
            val changed = it != playlist.items
            playlist.load(it)
            updatedAt = Date()
            error = null
            if (changed) notifyChildrenChanged(ROOT)
        }.onFailure {
            error = updatedAt?.let { time -> getString(R.string.offline_since, clock(time)) }
                ?: getString(R.string.load_failed, it.message ?: it.javaClass.simpleName)
        }
        if (live && !speaking && !interrupted) speakNext()
        schedulePoll()
        publish()
    }

    // --- Speaking ---

    /** Starts the phone's speech engine, replacing one that failed or never answered. */
    private fun connectSpeech() {
        ttsReady = null
        tts?.shutdown()
        var engine: TextToSpeech? = null
        engine = TextToSpeech(this) { status -> main.post { if (engine === tts) onSpeechEngine(status) } }
        tts = engine
        main.removeCallbacks(speechTimeout)
        main.postDelayed(speechTimeout, SPEECH_TIMEOUT_MS)
    }

    private val speechTimeout = Runnable { if (ttsReady == null) onSpeechEngine(TextToSpeech.ERROR) }

    private fun onSpeechEngine(status: Int) {
        if (destroyed) return
        main.removeCallbacks(speechTimeout)
        if (status != TextToSpeech.SUCCESS) {
            ttsReady = false
            if (live) fail(getString(R.string.speech_failed))
            return
        }
        tts?.setOnUtteranceProgressListener(progress)
        chooseVoice()
        if (live && !speaking && !interrupted) speakNext()
    }

    private fun chooseVoice() {
        val result = tts?.setLanguage(Locale.forLanguageTag(settings.language)) ?: TextToSpeech.ERROR
        ttsReady = result >= TextToSpeech.LANG_AVAILABLE
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(id: String) = Unit
        override fun onDone(id: String) = ifCurrent(id) { playSpeech(id) }
        @Deprecated("Deprecated in Java")
        override fun onError(id: String) = ifCurrent(id) { fail(getString(R.string.speech_failed)) }

        private fun ifCurrent(id: String, then: () -> Unit) {
            main.post { if (!destroyed && live && speaking && id == "$utterance") then() }
        }
    }

    private fun speakNext() {
        if (ttsReady == null) return // onSpeechEngine continues from here.
        val next = playlist.current.takeIf { resumeCurrent } ?: playlist.advance()
        if (next != null) {
            speak(next)
        } else {
            audio.abandonAudioFocusRequest(focus) // Lets music play until there is news.
            publish()
        }
    }

    private fun speak(update: Update) {
        if (ttsReady == false) return fail(getString(R.string.voice_missing))
        if (ttsReady == null) { // Still connecting: read it from the start once ready.
            playlist.jumpTo(playlist.currentIndex())
            resumeCurrent = true
            return
        }
        resumeCurrent = false
        interrupted = false
        silence()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            interrupted = true // Busy, probably with a call: keep it and pause.
            return pause()
        }
        speaking = true
        val id = "${++utterance}"
        if (tts?.synthesizeToFile(update.spoken, null, speechFile(id), id) != TextToSpeech.SUCCESS) {
            return fail(getString(R.string.speech_failed))
        }
        publish()
    }

    /**
     * Plays speech from this app rather than the speech engine: Android sends steering wheel and
     * headset buttons to whichever app is making the sound.
     */
    private fun playSpeech(id: String) {
        val started = runCatching {
            player = MediaPlayer().apply {
                setAudioAttributes(speech)
                setDataSource(speechFile(id).path)
                setOnCompletionListener { if (it === player) { silence(); speakNext() } }
                setOnErrorListener { it, _, _ ->
                    if (it === player) fail(getString(R.string.speech_failed))
                    true
                }
                prepare()
                start()
            }
        }
        if (started.isFailure) fail(getString(R.string.speech_failed))
    }

    private fun speechFile(id: String) = File(cacheDir, "speech-$id.wav")

    private fun silence() {
        speaking = false
        player?.release()
        player = null
        tts?.stop()
        speechFile("$utterance").delete()
        utterance++ // Ignore late callbacks from what was being said.
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                if (speaking) {
                    interrupted = true
                    silence()
                    publish()
                }
            AudioManager.AUDIOFOCUS_GAIN ->
                if (live && interrupted) playlist.current?.let(::speak)
        }
    }

    // --- What the car and notification show ---

    private fun publish() {
        // Not while the voice or the first updates are still loading.
        val waiting = live && !speaking && !interrupted && ttsReady == true && updatedAt != null
        val current = playlist.current
        val freshness = error ?: when {
            settings.url.isEmpty() -> getString(R.string.sample_data)
            else -> updatedAt?.let { getString(R.string.updated_at, clock(it)) } ?: ""
        }
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(
                    MediaMetadata.METADATA_KEY_TITLE,
                    if (waiting) getString(R.string.up_to_date) else current?.title ?: getString(R.string.briefing_name),
                )
                .putString(
                    MediaMetadata.METADATA_KEY_ARTIST,
                    if (waiting && error == null) getString(R.string.waiting) else freshness,
                )
                .build(),
        )
        val state = when {
            live && interrupted -> PlaybackState.STATE_PAUSED
            live -> PlaybackState.STATE_PLAYING
            error != null -> PlaybackState.STATE_ERROR
            else -> PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (speaking) 1f else 0f)
                .setErrorMessage(error)
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or
                        PlaybackState.ACTION_PLAY_FROM_SEARCH,
                )
                .build(),
        )
    }

    private fun clock(time: Date) = DateFormat.getTimeInstance(DateFormat.SHORT).format(time)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.briefing_name), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.briefing_name))
            .setContentIntent(openSetup())
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
            .build()
        // Must follow every startForegroundService, even if pause was pressed in between.
        startForeground(2, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (!live) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun openSetup() = PendingIntent.getActivity(
        this, 0, Intent(this, SetupActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    override fun onDestroy() {
        if (live) pause()
        destroyed = true
        main.removeCallbacksAndMessages(null)
        network.shutdownNow()
        silence()
        tts?.shutdown()
        session.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_RELOAD = "reload"
        private const val ANDROID_AUTO = "com.google.android.projection.gearhead"
        private const val ROOT = "updates"
        private const val CHANNEL = "briefing"
        private const val POLL_MS = 60_000L
        private const val SPEECH_TIMEOUT_MS = 60_000L
    }
}
