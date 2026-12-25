package id.nathanapple.briefing

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import kotlin.concurrent.thread

/** Phone screen: where updates come from, plus play/pause through the same path the car uses. */
class SetupActivity : Activity() {
    private lateinit var settings: Settings
    private lateinit var browser: MediaBrowser
    private lateinit var status: TextView
    private lateinit var play: Button
    private var controller: MediaController? = null
    private var playRequested = false

    private val updates = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = render()
        override fun onMetadataChanged(metadata: MediaMetadata?) = render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        playRequested = savedInstanceState == null &&
            intent.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH
        val pad = (20 * resources.displayMetrics.density).toInt()
        val url = field(R.string.url_hint, settings.url, InputType.TYPE_TEXT_VARIATION_URI)
        val token = field(R.string.token_hint, settings.token, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val language = Spinner(this).apply {
            adapter = ArrayAdapter(
                context, android.R.layout.simple_spinner_dropdown_item, LANGUAGES.map { it.second },
            )
            setSelection(LANGUAGES.indexOfFirst { it.first == settings.language }.coerceAtLeast(0))
        }
        val result = label("")
        val save = Button(this).apply {
            setText(R.string.save)
            setOnClickListener {
                val address = url.text.toString().trim()
                if (address.isNotEmpty() && !address.startsWith("https://")) {
                    result.setText(R.string.need_https)
                } else {
                    settings.url = address
                    settings.token = token.text.toString().trim()
                    settings.language = LANGUAGES[language.selectedItemPosition].first
                    controller?.transportControls?.sendCustomAction(BriefingService.ACTION_RELOAD, null)
                    check(result)
                }
            }
        }
        status = label("").apply { textSize = 20f }
        play = Button(this).apply {
            isEnabled = false
            setOnClickListener {
                controller?.transportControls?.run { if (playing()) pause() else play() }
            }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            listOf(
                label(getString(R.string.intro)), status, play, url, token,
                label(getString(R.string.url_note)), language, save, result,
            ).forEach { view: View ->
                addView(
                    view,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = pad / 2 },
                )
            }
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(column) })

        browser = MediaBrowser(
            this, ComponentName(this, BriefingService::class.java),
            object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() {
                    controller = MediaController(this@SetupActivity, browser.sessionToken)
                        .also { it.registerCallback(updates) }
                    play.isEnabled = true
                    playIfRequested()
                    render()
                }
            },
            null,
        )
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playRequested = intent.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH
        playIfRequested()
    }

    private fun playIfRequested() {
        val controls = controller?.transportControls ?: return
        if (playRequested) controls.play()
        playRequested = false
    }

    override fun onStart() { super.onStart(); browser.connect() }

    override fun onStop() {
        controller?.unregisterCallback(updates)
        controller = null
        play.isEnabled = false
        browser.disconnect()
        super.onStop()
    }

    private fun playing() = controller?.playbackState?.state == PlaybackState.STATE_PLAYING

    private fun render() {
        val metadata = controller?.metadata
        status.text = listOf(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_ARTIST)
            .mapNotNull { metadata?.getString(it) }.filter { it.isNotEmpty() }.joinToString("\n")
        play.setText(if (playing()) R.string.pause else R.string.play)
    }

    private fun check(result: TextView) {
        result.setText(R.string.checking)
        thread {
            val text = runCatching { settings.fetch() }.fold(
                { if (settings.url.isEmpty()) getString(R.string.loaded_sample) else getString(R.string.loaded, it.size) },
                { getString(R.string.load_failed, it.message ?: it.javaClass.simpleName) },
            )
            runOnUiThread { result.text = text }
        }
    }

    private fun label(value: String) = TextView(this).apply { text = value; textSize = 15f }

    private fun field(hintId: Int, value: String, variation: Int) = EditText(this).apply {
        setHint(hintId)
        inputType = InputType.TYPE_CLASS_TEXT or variation
        setText(value)
    }

    private companion object {
        val LANGUAGES = listOf("en-US" to "English", "id-ID" to "Bahasa Indonesia")
    }
}
