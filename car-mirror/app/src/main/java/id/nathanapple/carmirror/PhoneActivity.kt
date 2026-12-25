package id.nathanapple.carmirror

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Phone screen: turns mirroring on and off. */
class PhoneActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var button: Button

    private val render: () -> Unit = {
        status.setText(
            when {
                !Mirror.capturing -> R.string.status_off
                Mirror.target == null -> R.string.status_waiting
                else -> R.string.status_live
            },
        )
        button.setText(if (Mirror.capturing) R.string.stop else R.string.start)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 22f; gravity = Gravity.CENTER }
        button = Button(this).apply {
            setOnClickListener { if (Mirror.capturing) MirrorService.stop(context) else begin() }
        }
        val note = TextView(this).apply {
            setText(R.string.phone_note); textSize = 14f; gravity = Gravity.CENTER
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(pad, pad, pad, pad)
                listOf(status, button, note).forEach { view ->
                    addView(
                        view,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = pad },
                    )
                }
            },
        )
    }

    override fun onStart() { super.onStart(); Mirror.observe(render) }
    override fun onStop() { Mirror.remove(render); super.onStop() }

    private fun begin() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            askForCapture()
        } else {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    // Mirroring works without the notification, so carry on whatever the answer was.
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        if (requestCode == REQUEST_NOTIFICATIONS) askForCapture()
    }

    @Suppress("DEPRECATION") // The replacement needs AndroidX, which nothing else here uses.
    private fun askForCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()),
            REQUEST_CAPTURE,
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_CAPTURE && resultCode == RESULT_OK && data != null) {
            MirrorService.start(this, data)
        }
    }

    private companion object {
        const val REQUEST_NOTIFICATIONS = 1
        const val REQUEST_CAPTURE = 2
    }
}
