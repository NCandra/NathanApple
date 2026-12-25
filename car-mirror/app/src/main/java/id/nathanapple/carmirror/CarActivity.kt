package id.nathanapple.carmirror

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Car screen: shows the website or the phone, letterboxed, whichever was chosen on the phone. Android Auto closes it when the car moves.
 */
class CarActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var root: FrameLayout
    private lateinit var video: SurfaceView
    private lateinit var message: TextView
    private var web: WebView? = null
    private var site = ""

    private val render: () -> Unit = {
        val choice = Setup.choice(this)
        showSite(if (choice == Choice.SITE) Setup.site(this) else "")
        val mirroring = choice == Choice.MIRROR && Mirror.capturing
        video.visibility = if (mirroring) View.VISIBLE else View.GONE
        message.visibility = if (mirroring || web != null) View.GONE else View.VISIBLE
        fitVideo()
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
        video = SurfaceView(this).apply { holder.addCallback(this@CarActivity) }
        message = TextView(this).apply {
            setText(R.string.car_idle)
            setTextColor(Color.WHITE)
            textSize = 24f
            gravity = Gravity.CENTER
            setOnClickListener { site = ""; render() }
        }
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(video, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))
            addView(message)
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) post { fitVideo() }
            }
        }
        setContentView(root)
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
