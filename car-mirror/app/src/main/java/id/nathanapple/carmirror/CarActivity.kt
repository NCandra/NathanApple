package id.nathanapple.carmirror

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.media.AudioManager
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Car screen: shows the website or the phone, letterboxed, whichever was chosen on the phone. Android Auto closes it when the car moves.
 */
class CarActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var root: FrameLayout
    private lateinit var video: SurfaceView
    private lateinit var message: TextView
    private lateinit var controls: LinearLayout
    private lateinit var navigation: List<Button>
    private val touch = TouchForwarder()
    private var web: WebView? = null
    private var site = ""

    private val render: () -> Unit = {
        val choice = Setup.choice(this)
        showSite(if (choice == Choice.SITE) Setup.site(this) else "")
        val mirroring = choice == Choice.MIRROR && Mirror.capturing
        controls.visibility = if (mirroring) View.VISIBLE else View.GONE
        // Leaves key focus on the phone, so Back acts there rather than closing this screen.
        val notFocusable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        window.setFlags(if (mirroring && canTouch()) notFocusable else 0, notFocusable)
        navigation.forEach { it.visibility = if (canTouch()) View.VISIBLE else View.GONE }
        video.visibility = if (mirroring) View.VISIBLE else View.GONE
        message.visibility = if (mirroring || web != null) View.GONE else View.VISIBLE
        fitVideo()
    }

    /** With one app shown, a touch could land on something the car isn't showing, so it stays off. */
    private fun canTouch() = TouchService.instance != null && !Setup.oneApp(this)

    private fun phoneButton(label: Int, action: (TouchService) -> Unit) = Button(this).apply {
        setText(label)
        setOnClickListener { TouchService.instance?.let(action) }
    }

    private fun mediaButton(label: Int, key: Int) = Button(this).apply {
        setText(label)
        setOnClickListener {
            val audio = getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
    }

    private fun showSite(url: String) {
        if (url == site) return
        site = url
        closeSite()
        message.setText(R.string.car_idle)
        if (url.isNotEmpty()) {
            web = Setup.webView(this, onCrash = ::onSiteCrashed).also { root.addView(it); it.loadUrl(url) }
        }
    }

    private fun closeSite() {
        web?.let { root.removeView(it); it.destroy() }
        web = null
    }

    /** Leaves [site] set, so the page isn't reloaded into the same crash; a tap tries again. */
    private fun onSiteCrashed() {
        closeSite()
        message.setText(R.string.site_crashed)
        message.visibility = View.VISIBLE
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val page = web
        @Suppress("DEPRECATION")
        if (page?.canGoBack() == true) page.goBack() else super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (display?.displayId == Display.DEFAULT_DISPLAY) {
            finish() // On the phone itself this would only mirror the mirror.
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        video = SurfaceView(this).apply {
            holder.addCallback(this@CarActivity)
            @SuppressLint("ClickableViewAccessibility") // The touch belongs to the phone, not this view.
            setOnTouchListener { _, event ->
                if (canTouch()) touch.onTouch(event, Size(width, height), Mirror.content)
                true
            }
        }
        navigation = listOf(
            phoneButton(R.string.back, { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }),
            phoneButton(R.string.home, { it.goHome() }),
            phoneButton(R.string.recents, { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) }),
        )
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val media = listOf(
                mediaButton(R.string.previous, KeyEvent.KEYCODE_MEDIA_PREVIOUS),
                mediaButton(R.string.play_pause, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
                mediaButton(R.string.next, KeyEvent.KEYCODE_MEDIA_NEXT),
            )
            (navigation + media).forEach { addView(it) }
        }
        message = TextView(this).apply {
            setText(R.string.car_idle)
            setTextColor(Color.WHITE)
            textSize = 24f
            gravity = Gravity.CENTER
            setOnClickListener { site = ""; render() }
        }
        root = FrameLayout(this).apply {
            addView(video, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))
            addView(message)
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) post { fitVideo() }
            }
        }
        setContentView(
            LinearLayout(this).apply {
                setBackgroundColor(Color.BLACK)
                addView(root, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                addView(
                    controls,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
            },
        )
        Mirror.observe(render)
    }

    private fun fitVideo() {
        if (root.width == 0 || root.height == 0) return
        val size = fitInside(Mirror.content, Size(root.width, root.height))
        val params = video.layoutParams
        if (params.width != size.width || params.height != size.height) {
            params.width = size.width
            params.height = size.height
            video.layoutParams = params
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        Mirror.attach(Mirror.Target(holder.surface, Size(width, height)))

    override fun surfaceDestroyed(holder: SurfaceHolder) = Mirror.detach(holder.surface)

    override fun onDestroy() {
        Mirror.remove(render)
        web?.destroy()
        super.onDestroy()
    }
}
