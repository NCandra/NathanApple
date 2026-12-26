package id.nathanapple.carmirror

import android.view.Surface

data class Size(val width: Int, val height: Int)

/** Largest size with [content]'s aspect ratio that fits inside [bounds]. */
fun fitInside(content: Size, bounds: Size): Size {
    if (content.width <= 0 || content.height <= 0) return bounds
    val widthLimited =
        content.width.toLong() * bounds.height >= bounds.width.toLong() * content.height
    return if (widthLimited) {
        Size(bounds.width, (bounds.width.toLong() * content.height / content.width).toInt().coerceAtLeast(1))
    } else {
        Size((bounds.height.toLong() * content.width / content.height).toInt().coerceAtLeast(1), bounds.height)
    }
}

/** Converts a touch on the car's picture of the phone into phone screen coordinates. */
fun mapTouch(x: Float, y: Float, view: Size, phone: Size): Pair<Float, Float> = Pair(
    (x * phone.width / view.width).coerceIn(0f, phone.width - 1f),
    (y * phone.height / view.height).coerceIn(0f, phone.height - 1f),
)

/**
 * State shared by the capture service, the phone screen and the car screen, which all
 * live in one process. Main thread only.
 */
object Mirror {
    class Target(val surface: Surface, val size: Size)

    /** The running live view, if that is what the capture is for. */
    var live: LiveView? = null
        private set

    private val listeners = LinkedHashSet<() -> Unit>()

    /** True while the user has granted screen capture and the service is running. */
    var capturing = false
        private set

    /** Current size of the phone screen; changes when it rotates. */
    var content = Size(0, 0)
        private set

    /** Where frames go; null when the car screen is not showing. */
    var target: Target? = null
        private set

    fun setCapturing(value: Boolean, liveView: LiveView? = null) {
        capturing = value
        live = liveView
        changed()
    }
    fun setContent(value: Size) { if (value != content) { content = value; changed() } }
    fun attach(value: Target) { target = value; changed() }

    /** Ignores a stale surface so an old car screen can't detach a newer one. */
    fun detach(surface: Surface) { if (target?.surface === surface) { target = null; changed() } }

    /** Tells the car screen that the choice or website changed. */
    fun setupChanged() = changed()

    fun observe(listener: () -> Unit) { listeners += listener; listener() }
    fun remove(listener: () -> Unit) { listeners -= listener }

    private fun changed() = listeners.toList().forEach { it() }
}
