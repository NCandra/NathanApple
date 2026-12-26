package id.nathanapple.carmirror

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient

enum class Choice { BRIEFING, SITE, MIRROR, LIVE } // Saved by position: add new ones at the end.

/** What the user picked for the car, and the website address (empty for none). */
object Setup {
    private fun prefs(context: Context) = context.getSharedPreferences("website", Context.MODE_PRIVATE)
    fun choice(context: Context) =
        Choice.entries.getOrElse(prefs(context).getInt("choice", -1)) { Choice.MIRROR }
    fun choose(context: Context, choice: Choice) =
        prefs(context).edit().putInt("choice", choice.ordinal).apply()
    fun site(context: Context): String = prefs(context).getString("url", "")!!
    fun setSite(context: Context, url: String) = prefs(context).edit().putString("url", url).apply()

    /** Capture a single app, picked in the system dialog, instead of the whole screen. */
    fun oneApp(context: Context) = prefs(context).getBoolean("oneApp", false)
    fun dim(context: Context) = prefs(context).getBoolean("dim", false)
    fun landscape(context: Context) = prefs(context).getBoolean("landscape", false)
    fun setOption(context: Context, key: String, value: Boolean) =
        prefs(context).edit().putBoolean(key, value).apply()

    @SuppressLint("SetJavaScriptEnabled") // Most sites need it; no native bridge is exposed.
    fun webView(context: Context, onCrash: () -> Unit) = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        // Having a client keeps links inside this view.
        webViewClient = object : WebViewClient() {
            // Without this, a page that crashes or runs out of memory takes the whole app down.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onCrash()
                return true
            }
        }
    }
}

class WebActivity : Activity() {
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = Setup.webView(this, onCrash = ::finish).apply { fitsSystemWindows = true }
        setContentView(web)
        web.loadUrl(Setup.site(this))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onStop() {
        CookieManager.getInstance().flush()
        super.onStop()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
