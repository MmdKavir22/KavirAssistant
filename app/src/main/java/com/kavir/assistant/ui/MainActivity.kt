package com.kavir.assistant.ui

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.AssistantState
import com.kavir.assistant.Changelog
import com.kavir.assistant.KavirService
import com.kavir.assistant.ModelManager
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.Updater
import com.kavir.assistant.commands.CommandRouter
import kotlin.math.abs

class MainActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_AUTOSTART = "autostart"
    }

    private lateinit var prefs: Prefs
    private lateinit var pulse: View
    private lateinit var ring: View
    private var spin: ObjectAnimator? = null
    private lateinit var tvStatus: TextView
    private lateinit var tvDetail: TextView
    private lateinit var tvModel: TextView
    private lateinit var btnDownload: MaterialButton
    private lateinit var btnUpdate: MaterialButton
    private var animator: ObjectAnimator? = null
    private var startAfterPerms = false
    private var downloading = false
    private var announcement: AlertDialog? = null

    private val listener: (AssistantState, String) -> Unit = { s, d -> render(s, d) }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val mic = hasPerm(Manifest.permission.RECORD_AUDIO)
            if (!mic) {
                toast(getString(R.string.perm_needed))
            } else if (startAfterPerms) {
                doStart()
            }
            startAfterPerms = false
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(R.layout.activity_main)
        pulse = findViewById(R.id.pulse)
        ring = findViewById(R.id.ring)
        tvStatus = findViewById(R.id.tvStatus)
        tvDetail = findViewById(R.id.tvDetail)
        tvModel = findViewById(R.id.tvModel)
        btnDownload = findViewById(R.id.btnDownload)

        findViewById<MaterialButton>(R.id.btnStart).setOnClickListener { startAssistant() }
        findViewById<MaterialButton>(R.id.btnStop).setOnClickListener { stopAssistant() }
        findViewById<MaterialButton>(R.id.btnTest).setOnClickListener { testMic() }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnChat).setOnClickListener {
            startActivity(Intent(this, ChatActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnMemory).setOnClickListener {
            startActivity(Intent(this, MemoryActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnNotes).setOnClickListener {
            startActivity(Intent(this, NotesActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnHelp).setOnClickListener {
            startActivity(Intent(this, HelpActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnRide).setOnClickListener {
            toast(CommandRouter(this, prefs).handle("اسنپ رو باز کن", null).speech)
        }
        btnUpdate = findViewById(R.id.btnUpdate)
        btnUpdate.setOnClickListener { startActivity(Intent(this, UpdateActivity::class.java)) }
        btnDownload.setOnClickListener { downloadModel() }

        val sp = findViewById<Spinner>(R.id.spLanguage)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("English (US)", "فارسی (Persian)"))
        sp.setSelection(if (prefs.language == "fa") 1 else 0)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val lang = if (pos == 1) "fa" else "en"
                if (lang != prefs.language) changeLanguage(lang)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_AUTOSTART, false) == true) {
            i.removeExtra(EXTRA_AUTOSTART)
            startAssistant()
        }
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
        ServiceBus.add(listener)
        render(ServiceBus.state, ServiceBus.detail)
        refreshModel()
        refreshUpdateButton()
        maybeCheckUpdate()
        announce()
    }

    override fun onStop() {
        ServiceBus.remove(listener)
        ServiceBus.visibleActivities--
        animator?.cancel()
        animator = null
        spin?.cancel()
        spin = null
        super.onStop()
    }

    // ---------- actions ----------

    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun startAssistant() {
        val need = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = need.filter { !hasPerm(it) }
        if (missing.isNotEmpty()) {
            startAfterPerms = true
            permLauncher.launch(missing.toTypedArray())
            return
        }
        doStart()
    }

    private fun doStart() {
        if (!ModelManager.isInstalled(this, prefs.language)) {
            toast(getString(R.string.model_missing))
            refreshModel()
            return
        }
        if (ServiceBus.state != AssistantState.STOPPED && ServiceBus.state != AssistantState.ERROR) return
        KavirService.start(this, KavirService.ACTION_START)
    }

    private fun stopAssistant() {
        prefs.serviceEnabled = false
        KavirService.stop(this)
    }

    private fun changeLanguage(lang: String) {
        val wasRunning = ServiceBus.state != AssistantState.STOPPED
        prefs.language = lang
        if (wasRunning) {
            KavirService.stop(this)
            if (ModelManager.isInstalled(this, lang)) {
                val app = applicationContext
                Handler(Looper.getMainLooper()).postDelayed({ KavirService.start(app, KavirService.ACTION_START) }, 900)
            }
        }
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
    }

    private fun downloadModel() {
        if (downloading) return
        downloading = true
        btnDownload.isEnabled = false
        val lang = prefs.language
        val app = applicationContext
        Thread {
            val err = ModelManager.download(app, lang) { p ->
                runOnUiThread { if (!isDestroyed) tvModel.text = getString(R.string.downloading, p) }
            }
            runOnUiThread {
                downloading = false
                if (isDestroyed) return@runOnUiThread
                btnDownload.isEnabled = true
                toast(if (err == null) getString(R.string.download_done) else getString(R.string.download_failed, err))
                refreshModel()
            }
        }.start()
    }

    private fun testMic() {
        if (ServiceBus.state != AssistantState.STOPPED) {
            toast(getString(R.string.stop_first))
            return
        }
        if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
            startAfterPerms = false
            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        Thread {
            var peak = 0
            try {
                val rate = 16000
                val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096) * 2
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    val buf = ShortArray(2048)
                    rec.startRecording()
                    val end = System.currentTimeMillis() + 2500
                    while (System.currentTimeMillis() < end) {
                        val n = rec.read(buf, 0, buf.size)
                        for (i in 0 until maxOf(n, 0)) peak = maxOf(peak, abs(buf[i].toInt()))
                    }
                    rec.stop()
                }
                rec.release()
            } catch (_: Exception) {
            }
            val pct = peak * 100 / 32767
            runOnUiThread {
                if (!isDestroyed) toast(if (pct > 3) getString(R.string.mic_test_ok, pct) else getString(R.string.mic_test_silent))
            }
        }.start()
        toast(getString(R.string.status_listening))
    }

    // ---------- rendering ----------

    private fun refreshUpdateButton() {
        val newer = prefs.updateCode > Updater.installedCode(this)
        btnUpdate.text = if (newer) getString(R.string.btn_update_available, prefs.updateName) else getString(R.string.btn_update)
    }

    /** At most every 3 hours: look for a newer release in the background and mark the button. */
    private fun maybeCheckUpdate() {
        if (System.currentTimeMillis() - prefs.lastUpdateCheck < 3 * 3600_000L) return
        val app = applicationContext
        Thread {
            Updater.check(app)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                refreshUpdateButton()
                announce()
            }
        }.start()
    }

    /** Shows each announcement once: first a newer version, otherwise what the last update changed. */
    private fun announce() {
        if (announcement?.isShowing == true || isFinishing || isDestroyed) return
        val installed = Updater.installedCode(this)
        if (prefs.updateCode > installed && prefs.announcedUpdateCode != prefs.updateCode) {
            prefs.announcedUpdateCode = prefs.updateCode
            val entry = Changelog.load(this).firstOrNull { it.code == prefs.updateCode }
            popup(getString(R.string.rel_announce, prefs.updateName), entry, UpdateActivity::class.java)
        } else if (prefs.seenNotesCode != installed) {
            val entry = Changelog.load(this).firstOrNull { it.code == installed }
            prefs.seenNotesCode = installed
            if (entry != null) {
                popup(getString(R.string.rel_whats_new, entry.version), entry, ReleaseNotesActivity::class.java)
            }
        }
    }

    private fun popup(heading: String, entry: Changelog.Entry?, screen: Class<*>) {
        val lang = ReleaseCards.lang(this)
        val lines = mutableListOf<String>()
        if (entry != null) {
            lines.add("📅 " + ReleaseCards.date(this, entry.date))
            if (entry.summaryFor(lang).isNotBlank()) lines.add(entry.summaryFor(lang))
        }
        announcement = MaterialAlertDialogBuilder(this)
            .setTitle("🚀 $heading")
            .setMessage(lines.joinToString("\n\n"))
            .setPositiveButton(R.string.rel_details) { _, _ -> startActivity(Intent(this, screen)) }
            .setNegativeButton(R.string.rel_later, null)
            .show()
    }

    private fun refreshModel() {
        val ok = ModelManager.isInstalled(this, prefs.language)
        tvModel.text = getString(if (ok) R.string.model_ready else R.string.model_missing)
        // The whole card is only needed until the speech model is there.
        findViewById<View>(R.id.cardModel).visibility = if (ok) View.GONE else View.VISIBLE
    }

    private fun render(state: AssistantState, detail: String) {
        tvStatus.setText(
            when (state) {
                AssistantState.STOPPED -> R.string.status_stopped
                AssistantState.SLEEPING -> R.string.status_sleeping
                AssistantState.LISTENING -> R.string.status_listening
                AssistantState.PROCESSING -> R.string.status_processing
                AssistantState.SPEAKING -> R.string.status_speaking
                AssistantState.ERROR -> R.string.status_error
            }
        )
        tvDetail.text = detail
        animator?.cancel()
        pulse.scaleX = 1f
        pulse.scaleY = 1f
        turnRing(state)
        val (scale, dur) = when (state) {
            AssistantState.LISTENING -> 1.25f to 600L
            AssistantState.SPEAKING -> 1.15f to 450L
            AssistantState.PROCESSING -> 1.1f to 300L
            AssistantState.SLEEPING -> 1.06f to 2200L
            else -> return
        }
        animator = ObjectAnimator.ofPropertyValuesHolder(
            pulse,
            PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, scale)
        ).apply {
            duration = dur
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    /** The light ring turns while the assistant runs: faster when it is busy. */
    private fun turnRing(state: AssistantState) {
        spin?.cancel()
        val turn = when (state) {
            AssistantState.STOPPED, AssistantState.ERROR -> 0L
            AssistantState.SLEEPING -> 9000L
            else -> 1600L
        }
        ring.animate().alpha(if (turn == 0L) 0.35f else 1f).setDuration(300).start()
        if (turn == 0L) return
        spin = ObjectAnimator.ofFloat(ring, View.ROTATION, ring.rotation, ring.rotation + 360f).apply {
            duration = turn
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
