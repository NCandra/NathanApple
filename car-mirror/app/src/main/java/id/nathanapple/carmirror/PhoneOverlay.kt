package id.nathanapple.carmirror

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.View
import android.view.WindowManager

/**
 * An invisible window on the phone that dims its backlight and turns it sideways while the car is
 * showing it. The backlight isn't part of the picture, so the car screen stays bright.
 */
class PhoneOverlay(private val context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var shown: Pair<Boolean, Boolean>? = null

    fun update(active: Boolean) {
        val wanted = Pair(Setup.dim(context), Setup.landscape(context))
            .takeIf { active && (it.first || it.second) && Settings.canDrawOverlays(context) }
        if (wanted == shown) return
        view?.let(windows::removeView)
        view = null
        shown = wanted
        val (dim, landscape) = wanted ?: return
        val params = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        )
        if (dim) params.screenBrightness = 0.01f
        if (landscape) params.screenOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        view = View(context).also { windows.addView(it, params) }
    }
}
