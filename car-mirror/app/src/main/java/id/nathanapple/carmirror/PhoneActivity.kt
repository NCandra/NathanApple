package id.nathanapple.carmirror

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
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
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import id.nathanapple.carmirror.briefing.SetupActivity

/** Phone screen: chooses what the car uses and sets it up. */
class PhoneActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var touch: Button

    private val render: () -> Unit = {
        status.setText(
            when {
                !Mirror.capturing -> R.string.status_off
                Mirror.target == null -> R.string.status_waiting
                else -> R.string.status_live
            },
        )
        touch.setText(if (TouchService.instance == null) R.string.touch_off else R.string.touch_on)
        button.setText(if (Mirror.capturing) R.string.stop else R.string.start)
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
        val mirror = column(
            status, button,
            option(R.string.one_app, "oneApp", Setup.oneApp(this)),
            option(R.string.dim, "dim", Setup.dim(this), needsOverlay = true),
            option(R.string.landscape, "landscape", Setup.landscape(this), needsOverlay = true),
            touch, note(R.string.touch_note), note(R.string.phone_note),
        )

        val panels = mapOf(Choice.BRIEFING to briefing, Choice.SITE to site, Choice.MIRROR to mirror)
        val choices = RadioGroup(this)
        listOf(
            Choice.BRIEFING to R.string.choice_briefing,
            Choice.SITE to R.string.choice_site,
            Choice.MIRROR to R.string.choice_mirror,
        ).forEach { (choice, label) ->
            choices.addView(RadioButton(this).apply { id = choice.ordinal + 1; setText(label); textSize = 17f })
        }
        choices.setOnCheckedChangeListener { _, id ->
            val choice = Choice.entries[id - 1]
            Setup.choose(this, choice)
            panels.forEach { (key, panel) -> panel.visibility = if (key == choice) View.VISIBLE else View.GONE }
            // Don't keep capturing the screen once something else has been chosen.
            if (choice != Choice.MIRROR && Mirror.capturing) MirrorService.stop(this)
            Mirror.setupChanged()
        }
        val title = TextView(this).apply { setText(R.string.choose); textSize = 22f }
        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(
                    column(title, choices, briefing, site, mirror).apply { setPadding(pad, pad, pad, pad) },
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
    override fun onStop() { Mirror.remove(render); super.onStop() }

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
