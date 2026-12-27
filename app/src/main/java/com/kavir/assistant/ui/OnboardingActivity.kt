package com.kavir.assistant.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.ModelManager
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.SpeechOutput
import com.kavir.assistant.voice.AvaVoice

/** First-run setup: welcome, voice, permissions, wake word, done. Every step can be skipped. */
class OnboardingActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var box: LinearLayout
    private var step = 0
    private var etWake: EditText? = null
    @Volatile private var busy = false

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        step = savedInstanceState?.getInt("step") ?: 0
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(24))
        }
        val scroll = ScrollView(this)
        scroll.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
    }

    /** Also after coming back from a system settings page, so the check marks are current. */
    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onStop() {
        saveWake()
        ServiceBus.visibleActivities--
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("step", step)
        super.onSaveInstanceState(outState)
    }

    // ---------- steps ----------

    private fun render() {
        saveWake()
        etWake = null
        box.removeAllViews()
        if (step in 1..3) add(label(getString(R.string.setup_step, step, 3), 12f, R.color.kavir_muted))
        when (step) {
            0 -> welcome()
            1 -> voice()
            2 -> permissions()
            3 -> wakeWord()
            else -> done()
        }
        box.alpha = 0f
        box.animate().alpha(1f).setDuration(220).start()
    }

    private fun welcome() {
        add(logo(), 8)
        add(title(R.string.setup_welcome), 16)
        add(label(getString(R.string.setup_about), 15f, R.color.kavir_muted), 10)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((lang, name) in listOf("fa" to "فارسی", "en" to "English")) {
            val button = outlined(name) { chooseLanguage(lang) }
            button.alpha = if (prefs.language == lang) 1f else 0.5f
            row.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        add(row, 20)
        add(filled(R.string.setup_start) { go(1) }, 16)
        add(outlined(getString(R.string.setup_skip_all)) { finishSetup() }, 6)
    }

    private fun chooseLanguage(lang: String) {
        prefs.language = lang
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
        render()
    }

    private fun voice() {
        add(title(R.string.setup_voice), 8)
        val group = RadioGroup(this)
        for (voice in AvaVoice.values()) {
            val button = RadioButton(this)
            button.id = View.generateViewId()
            button.setText(if (voice == AvaVoice.MANA) R.string.voice_mana else R.string.voice_parisa)
            button.textSize = 16f
            button.setTextColor(color(R.color.kavir_on_bg))
            group.addView(button)
            button.isChecked = AvaVoice.of(prefs.avaVoice) == voice
            button.setOnClickListener { prefs.avaVoice = voice.name }
        }
        add(group, 12)
        val speed = label(getString(R.string.speech_speed, prefs.ttsRate), 14f, R.color.kavir_on_bg)
        add(speed, 16)
        val bar = SeekBar(this)
        bar.max = 140 // 60 % to 200 %
        bar.progress = prefs.ttsRate - 60
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                prefs.ttsRate = p + 60
                speed.text = getString(R.string.speech_speed, p + 60)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        add(bar, 4)
        add(outlined(getString(R.string.btn_test_voice)) { preview() }, 8)
        navigation()
    }

    private fun preview() {
        if (busy) return
        busy = true
        Toast.makeText(this, R.string.voice_testing, Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread {
            val out = SpeechOutput(app, Prefs(app), "fa")
            val ok = out.awaitReady()
            if (ok) out.speakAndWait("سلام! من دستیار تو هستم. چطور می‌توانم کمک کنم؟")
            out.shutdown()
            busy = false
            if (!ok) runOnUiThread { Toast.makeText(app, R.string.voice_ava_failed, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun permissions() {
        add(title(R.string.setup_permissions), 8)
        add(label(getString(R.string.setup_permissions_about), 13f, R.color.kavir_muted), 6)
        permission(R.string.setup_mic, R.string.setup_mic_why, granted(Manifest.permission.RECORD_AUDIO)) {
            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
        permission(
            R.string.setup_contacts, R.string.setup_contacts_why,
            granted(Manifest.permission.READ_CONTACTS) && granted(Manifest.permission.CALL_PHONE)
        ) { permLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)) }
        if (Build.VERSION.SDK_INT >= 33) {
            permission(R.string.setup_notify, R.string.setup_notify_why, granted(Manifest.permission.POST_NOTIFICATIONS)) {
                permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        }
        permission(
            R.string.setup_listener, R.string.setup_listener_why,
            NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        ) { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        permission(R.string.setup_overlay, R.string.setup_overlay_why, Settings.canDrawOverlays(this)) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        val power = getSystemService(PowerManager::class.java)
        permission(R.string.setup_battery, R.string.setup_battery_why, power.isIgnoringBatteryOptimizations(packageName)) {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        navigation()
    }

    private fun permission(name: Int, why: Int, done: Boolean, ask: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(14), dp(12), dp(14), dp(10))
        }
        card.addView(label((if (done) "✅ " else "") + getString(name), 15f, R.color.kavir_accent))
        card.addView(label(getString(why), 13f, R.color.kavir_muted))
        if (!done) card.addView(outlined(getString(R.string.setup_allow), ask))
        add(card, 8)
    }

    private fun wakeWord() {
        add(title(R.string.setup_wake), 8)
        add(label(getString(R.string.setup_wake_about), 14f, R.color.kavir_muted), 8)
        val input = EditText(this)
        input.setText(prefs.wakeWordsFor(prefs.language))
        etWake = input
        add(input, 10)
        if (ModelManager.isInstalled(this, prefs.language)) {
            add(outlined(getString(R.string.setup_wake_test)) {
                saveWake()
                if (granted(Manifest.permission.RECORD_AUDIO)) startActivity(Intent(this, WakeTrainActivity::class.java))
                else permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }, 8)
        } else {
            add(label(getString(R.string.model_missing), 13f, R.color.kavir_muted), 8)
            add(outlined(getString(R.string.btn_download_model)) { downloadModel() }, 4)
        }
        navigation()
    }

    private fun downloadModel() {
        if (busy) return
        busy = true
        val status = label(getString(R.string.downloading, 0), 13f, R.color.kavir_accent)
        add(status, 6)
        val app = applicationContext
        val lang = prefs.language
        Thread {
            val error = ModelManager.download(app, lang) { p -> runOnUiThread { status.text = app.getString(R.string.downloading, p) } }
            busy = false
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (error != null) Toast.makeText(this, getString(R.string.download_failed, error), Toast.LENGTH_LONG).show()
                if (step == 3) render()
            }
        }.start()
    }

    private fun saveWake() {
        val text = etWake?.text?.toString()?.trim() ?: return
        if (text.isNotEmpty()) prefs.setWakeWordsFor(prefs.language, text)
    }

    private fun done() {
        val logo = logo()
        logo.scaleX = 0.3f
        logo.scaleY = 0.3f
        add(logo, 60)
        logo.animate().scaleX(1.25f).scaleY(1.25f).setDuration(600).setInterpolator(OvershootInterpolator()).start()
        add(title(R.string.setup_done), 36)
        prefs.setupDone = true
        Handler(Looper.getMainLooper()).postDelayed({ if (!isDestroyed && !isFinishing) finishSetup() }, 1600)
    }

    private fun finishSetup() {
        prefs.setupDone = true
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    // ---------- views ----------

    private fun go(next: Int) {
        saveWake()
        etWake = null
        step = next
        render()
    }

    private fun navigation() {
        add(filled(R.string.setup_next) { go(step + 1) }, 18)
        add(outlined(getString(R.string.setup_back)) { go(step - 1) }, 4)
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun color(id: Int) = ContextCompat.getColor(this, id)

    private fun add(view: View, top: Int = 0) {
        val width = if (view is ImageView) dp(96) else ViewGroup.LayoutParams.MATCH_PARENT
        val height = if (view is ImageView) dp(96) else ViewGroup.LayoutParams.WRAP_CONTENT
        box.addView(view, LinearLayout.LayoutParams(width, height).apply {
            topMargin = dp(top)
            gravity = Gravity.CENTER_HORIZONTAL
        })
    }

    private fun logo() = ImageView(this).apply { setImageResource(R.drawable.ic_logo) }

    private fun label(value: String, size: Float, colorId: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color(colorId))
        setLineSpacing(0f, 1.2f)
    }

    private fun title(id: Int) = label(getString(id), 22f, R.color.kavir_on_bg).apply { gravity = Gravity.CENTER }

    private fun filled(id: Int, action: () -> Unit) = MaterialButton(this).apply {
        setText(id)
        setOnClickListener { action() }
    }

    private fun outlined(value: String, action: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = value
            setOnClickListener { action() }
        }
}
