package id.nathanapple.carmirror

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * Shows the phone screen in another device's browser over this phone's hotspot or Wi-Fi.
 * It only captures while someone is watching. Main thread only, except where noted.
 */
class LiveView(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = HandlerThread("live-frames").apply { start() }
    private val frames = Handler(worker.looper)
    private val token = SecureRandom().let { random -> String(CharArray(12) { ALPHABET[random.nextInt(ALPHABET.length)] }) }
    private val server: LiveServer
    private var reader: ImageReader? = null
    private var size = Size(0, 0)
    private var closed = false

    // Worker thread only.
    private var bitmap: Bitmap? = null
    private var encodeQueued = false
    private var lastEncode = 0L

    private val check = Runnable { update() }

    init {
        val page = context.resources.openRawResource(R.raw.live).bufferedReader().use { it.readText() }
        fun open(port: Int) = LiveServer(
            port, token, page,
            accepts = { it.isLoopbackAddress || it in localAddresses() },
            onAsked = { if (reader == null) main.post(check) },
        )
        server = runCatching { open(PORT) }.getOrElse { open(0) } // 0: any free port.
    }

    /** The link to open, or null when there is no hotspot or Wi-Fi to reach this phone on. */
    fun link(): String? =
        localAddresses().firstOrNull()?.let { "http://${it.hostAddress}:${server.port}/?k=$token" }

    /** Starts, resizes or stops capturing to match who is watching and how the phone is held. */
    fun update() {
        main.removeCallbacks(check)
        if (closed) return
        val wanted = if (server.watched()) fitInside(Mirror.content, longestSide(Mirror.content)) else Size(0, 0)
        if (wanted != size) {
            release()
            size = wanted
            if (wanted.width > 0) start(wanted)
        }
        if (wanted.width > 0) main.postDelayed(check, 2000)
    }

    private fun longestSide(content: Size) = maxOf(content.width, content.height).coerceAtMost(MAX_SIDE).let { Size(it, it) }

    private fun start(size: Size) {
        val reader = ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, 3)
        this.reader = reader
        reader.setOnImageAvailableListener(::onImage, frames)
        Mirror.attach(Mirror.Target(reader.surface, size))
    }

    private fun release() {
        val old = reader ?: return
        reader = null
        Mirror.detach(old.surface)
        frames.post { // After any picture still being read.
            old.close()
            server.clear()
        }
    }

    /** Keeps every picture but sends at most [FRAME_MS] apart, so the final one is never lost. */
    private fun onImage(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        image.use {
            val plane = it.planes[0]
            val rowWidth = plane.rowStride / plane.pixelStride
            val target = bitmap?.takeIf { b -> b.width == rowWidth && b.height == it.height }
                ?: Bitmap.createBitmap(rowWidth, it.height, Bitmap.Config.ARGB_8888)
            target.copyPixelsFromBuffer(plane.buffer)
            bitmap = target
        }
        if (!encodeQueued) {
            encodeQueued = true
            val width = reader.width
            frames.postAtTime({ encode(width) }, lastEncode + FRAME_MS)
        }
    }

    private fun encode(width: Int) {
        encodeQueued = false
        lastEncode = SystemClock.uptimeMillis()
        val full = bitmap ?: return
        // Rows can be padded; cut that off.
        val picture = if (full.width > width) Bitmap.createBitmap(full, 0, 0, width, full.height) else full
        val jpeg = ByteArrayOutputStream(200_000)
        picture.compress(Bitmap.CompressFormat.JPEG, 70, jpeg)
        server.publish(jpeg.toByteArray())
    }

    fun close() {
        release()
        closed = true
        main.removeCallbacks(check)
        server.close()
        worker.quitSafely()
    }

    private companion object {
        const val PORT = 8080
        const val MAX_SIDE = 1280
        const val FRAME_MS = 80L
        const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

        /** Hotspot and Wi-Fi addresses. Mobile data and VPNs are left out. */
        fun localAddresses(): List<Inet4Address> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && LOCAL_NETWORK.matches(it.name) }
                // The phone's own hotspot first: that is what a passenger will most likely be on.
                .sortedBy { it.name.startsWith("wlan0") }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress }
        }.getOrDefault(emptyList())

        val LOCAL_NETWORK = Regex("(wlan|swlan|ap|softap|ap_br_|eth|rndis|bt-pan).*")
    }
}
