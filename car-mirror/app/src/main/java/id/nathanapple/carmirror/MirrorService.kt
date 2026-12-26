package id.nathanapple.carmirror

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/** Captures the phone screen and draws it onto the surface that the car screen or live view provides. */
class MirrorService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var shown: Mirror.Target? = null
    private var live: LiveView? = null
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var overlay: PhoneOverlay

    private val route: () -> Unit = {
        val target = Mirror.target
        if (display != null && target !== shown) {
            if (target != null) {
                display?.resize(target.size.width, target.size.height, resources.configuration.densityDpi)
            }
            display?.surface = target?.surface
            shown = target
        }
        // Android ends screen capture when the phone locks, so keep it awake while in use.
        val awake = target != null || live != null
        if (awake && !wakeLock.isHeld) wakeLock.acquire()
        if (!awake && wakeLock.isHeld) wakeLock.release()
        overlay.update(active = target != null)
    }

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()
        override fun onCapturedContentResize(width: Int, height: Int) {
            Mirror.setContent(Size(width, height))
            live?.update()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        overlay = PhoneOverlay(this)
        @Suppress("DEPRECATION") // The window being kept on belongs to other apps, so a flag won't do.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "carmirror:screen")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val consent = intent?.getParcelableExtra(EXTRA_CONSENT, Intent::class.java)
        if (projection == null) {
            if (consent == null) stopSelf() else startCapture(consent)
        }
        return START_NOT_STICKY // Consent can't be reused, so there is nothing to restart with.
    }

    private fun startCapture(consent: Intent) {
        val handler = Handler(Looper.getMainLooper())
        val projection = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(Activity.RESULT_OK, consent)
        this.projection = projection
        projection.registerCallback(callback, handler)

        val phone = resources.displayMetrics
        Mirror.setContent(Size(phone.widthPixels, phone.heightPixels))
        // One virtual display per consent: it is kept, and its surface swapped as the car comes and goes.
        display = projection.createVirtualDisplay(
            "CarMirror", phone.widthPixels, phone.heightPixels, phone.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, handler,
        )
        if (Setup.choice(this) == Choice.LIVE) live = LiveView(this)
        Mirror.observe(route)
        Mirror.setCapturing(true, live)
    }

    override fun onDestroy() {
        Mirror.remove(route)
        live?.close()
        overlay.update(active = false)
        if (wakeLock.isHeld) wakeLock.release()
        display?.release()
        projection?.unregisterCallback(callback)
        projection?.stop()
        Mirror.setCapturing(false)
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, PhoneActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(Icon.createWithResource(this, android.R.drawable.ic_menu_share))
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "mirror"
        private const val EXTRA_CONSENT = "consent"

        fun start(context: Context, consent: Intent) {
            context.startForegroundService(
                Intent(context, MirrorService::class.java).putExtra(EXTRA_CONSENT, consent),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MirrorService::class.java))
        }
    }
}
