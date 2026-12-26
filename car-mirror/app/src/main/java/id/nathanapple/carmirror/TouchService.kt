package id.nathanapple.carmirror

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Path
import android.view.Display
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent

/** Repeats touches made on the car screen on the phone. The user turns it on in Accessibility settings. */
class TouchService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
        Mirror.setupChanged()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        Mirror.setupChanged()
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /** Opens the phone's home screen. The built-in Home action goes to the last touched display instead. */
    fun goHome() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val onPhone = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        startActivity(home, onPhone.toBundle())
    }

    companion object {
        /** Null while the user has it turned off. */
        var instance: TouchService? = null
            private set
    }
}

/** Collects one finger's movement on the car screen and replays it on the phone when it lifts. */
class TouchForwarder {
    private var path: Path? = null
    private var downX = 0f
    private var downY = 0f

    fun onTouch(event: MotionEvent, view: Size, phone: Size) {
        fun add(x: Float, y: Float, first: Boolean = false) {
            val point = mapTouch(x, y, view, phone)
            if (first) path?.moveTo(point.first, point.second) else path?.lineTo(point.first, point.second)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                path = Path()
                downX = event.x
                downY = event.y
                add(event.x, event.y, first = true)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.historySize) add(event.getHistoricalX(i), event.getHistoricalY(i))
                add(event.x, event.y)
            }
            MotionEvent.ACTION_UP -> {
                val finished = path ?: return
                // A quick swipe can arrive with no moves in between, only where it ended.
                if (event.x != downX || event.y != downY) add(event.x, event.y)
                path = null
                val duration = (event.eventTime - event.downTime)
                    .coerceIn(1, GestureDescription.getMaxGestureDuration())
                val stroke = GestureDescription.StrokeDescription(finished, 0, duration)
                TouchService.instance?.dispatchGesture(
                    GestureDescription.Builder().addStroke(stroke).build(), null, null,
                )
            }
            // A second finger would replay as a wrong one-finger gesture, so drop it.
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> path = null
        }
    }
}
