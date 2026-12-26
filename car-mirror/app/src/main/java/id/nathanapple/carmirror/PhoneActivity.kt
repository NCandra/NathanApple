package id.nathanapple.carmirror

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import id.nathanapple.carmirror.briefing.SetupActivity

/** Phone screen: chooses what the car uses and sets it up. */
class PhoneActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var touch: Button
    private lateinit var qr: ImageView
    private lateinit var link: TextView
    private var shownLink: String? = null

    private val render: () -> Unit = {
        status.setText(
            when {
                !Mirror.capturing -> R.string.status_off
                Mirror.live != null -> if (Mirror.target == null) R.string.live_waiting else R.string.live_watched
                Mirror.target == null -> R.string.status_waiting
                else -> R.string.status_live
            },
        )
        touch.setText(if (TouchService.instance == null) R.string.touch_off else R.string.touch_on)
        button.setText(if (Mirror.capturing) R.string.stop else R.string.start)
        showLink()
    }

    private val linkRefresh = Runnable { showLink() }

    /** Rechecked while visible, because the hotspot may be turned on after mirroring starts. */
    private fun showLink() {
        link.removeCallbacks(linkRefresh)
        val running = Mirror.live
        val address = running?.link()
        if (address != shownLink) {
            shownLink = address
            qr.setImageBitmap(address?.let(::qrCode))
        }
        link.text = address ?: getString(if (running == null) R.string.live_idle else R.string.live_no_network)
        if (running != null) link.postDelayed(linkRefresh, 3000)
    }

    private fun qrCode(text: String): Bitmap {
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 600, 600)
        val pixels = IntArray(600 * 600) { if (code[it % 600, it / 600]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(pixels, 600, 600, Bitmap.Config.ARGB_8888)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()

        val briefing = column(
            note(R.string.briefing_note),
            button(R.string.briefing_open) {
                startActivity(Intent(this, SetupActivity::class.java))
            },
        )
        val address = EditText(this).apply {
            setHint(R.string.site_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(Setup.site(context))
        }
        val site = column(
            address,
            button(R.string.site_save) { saveSite(address.text.toString().trim()) },
            button(R.string.site_open) {
                if (saveSite(address.text.toString().trim()) && Setup.site(this).isNotEmpty()) {
                    startActivity(Intent(this, WebActivity::class.java))
                }
            },
        )
        status = TextView(this).apply { textSize = 20f }
        button = button(R.string.start) { if (Mirror.capturing) MirrorService.stop(this) else begin() }
        touch = button(R.string.touch_off) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        qr = ImageView(this).apply { adjustViewBounds = true }
        link = TextView(this).apply { textSize = 16f; setTextIsSelectable(true) }
        val capture = column(status, button)
        val live = column(qr, link, note(R.string.live_note))
        val options = column(
            option(R.string.one_app, "oneApp", Setup.oneApp(this)),
            option(R.string.dim, "dim", Setup.dim(this), needsOverlay = true),
            option(R.string.landscape, "landscape", Setup.landscape(this), needsOverlay = true),
            note(R.string.phone_note),
        )
        val touchPanel = column(touch, note(R.string.touch_note))

        val panels = mapOf(
            briefing to setOf(Choice.BRIEFING),
            site to setOf(Choice.SITE),
            capture to setOf(Choice.MIRROR, Choice.LIVE),
            live to setOf(Choice.LIVE),
            touchPanel to setOf(Choice.MIRROR),
            options to setOf(Choice.MIRROR, Choice.LIVE),
        )
        val choices = RadioGroup(this)
        listOf(
            Choice.BRIEFING to R.string.choice_briefing,
            Choice.SITE to R.string.choice_site,
            Choice.MIRROR to R.string.choice_mirror,
            Choice.LIVE to R.string.choice_live,
        ).forEach { (choice, label) ->
            choices.addView(RadioButton(this).apply { id = choice.ordinal + 1; setText(label); textSize = 17f })
        }
        choices.setOnCheckedChangeListener { _, id ->
            val choice = Choice.entries[id - 1]
            // Don't keep capturing the screen once something else has been chosen.
            if (choice != Setup.choice(this) && Mirror.capturing) MirrorService.stop(this)
            Setup.choose(this, choice)
            panels.forEach { (panel, choices) -> panel.visibility = if (choice in choices) View.VISIBLE else View.GONE }
            Mirror.setupChanged()
        }
        val title = TextView(this).apply { setText(R.string.choose); textSize = 22f }
        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(
                    column(title, choices, *panels.keys.toTypedArray()).apply { setPadding(pad, pad, pad, pad) },
                )
            },
        )
        choices.check(Setup.choice(this).ordinal + 1)
    }

    private fun column(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val gap = (14 * resources.displayMetrics.density).toInt()
        views.forEach {
            addView(
                it,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = gap },
            )
        }
    }

    private fun button(label: Int, action: () -> Unit) =
        Button(this).apply { setText(label); setOnClickListener { action() } }

    private fun option(label: Int, key: String, value: Boolean, needsOverlay: Boolean = false) =
        CheckBox(this).apply {
            setText(label)
            isChecked = value
            setOnCheckedChangeListener { _, checked ->
                Setup.setOption(context, key, checked)
                // The system asks what to capture only at the start, so this can't change midway.
                if (key == "oneApp" && Mirror.capturing) MirrorService.stop(context)
                if (checked && needsOverlay && !Settings.canDrawOverlays(context)) {
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                    )
                }
                Mirror.setupChanged()
            }
        }

    private fun note(text: Int) = TextView(this).apply { setText(text); textSize = 14f }

    override fun onStart() { super.onStart(); Mirror.observe(render) }
    override fun onStop() {
        Mirror.remove(render)
        link.removeCallbacks(linkRefresh)
        super.onStop()
    }

    private fun saveSite(url: String): Boolean {
        val valid = url.isEmpty() || url.startsWith("https://")
        if (valid) {
            Setup.setSite(this, url)
            Mirror.setupChanged()
        }
        val message = when {
            !valid -> R.string.site_https
            url.isEmpty() -> R.string.site_removed
            else -> R.string.site_saved
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        return valid
    }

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
            manager.createScreenCaptureIntent(
                if (Setup.oneApp(this)) {
                    MediaProjectionConfig.createConfigForUserChoice()
                } else {
                    MediaProjectionConfig.createConfigForDefaultDisplay()
                },
            ),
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
