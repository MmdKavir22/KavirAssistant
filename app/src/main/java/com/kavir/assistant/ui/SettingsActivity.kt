package com.kavir.assistant.ui

import android.Manifest
import android.app.role.RoleManager
import android.app.Activity
import android.content.Intent
import android.provider.ContactsContract
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.kavir.assistant.AssistantState
import com.kavir.assistant.ModelManager
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus

class SettingsActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var etWake: EditText
    private lateinit var etAliases: EditText
    private lateinit var tvPerms: TextView
    private lateinit var tvService: TextView
    private lateinit var tvModel: TextView
    private lateinit var btnDownload: MaterialButton
    private var tts: TextToSpeech? = null
    private var voices: List<Voice> = emptyList()
    private var busy = false

    private val listener: (AssistantState, String) -> Unit = { _, _ -> refresh() }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    private val roleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val uri = r.data?.data
            if (r.resultCode == Activity.RESULT_OK && uri != null) askSpokenWord(uri)
        }
    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) importModel(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(R.layout.activity_settings)

        val swWake = findViewById<MaterialSwitch>(R.id.swWake)
        swWake.isChecked = prefs.wakeEnabled
        swWake.setOnCheckedChangeListener { _, c -> prefs.wakeEnabled = c }

        etWake = findViewById(R.id.etWakeWords)
        etWake.setText(prefs.wakeWordsFor(prefs.language))
        etAliases = findViewById(R.id.etAliases)
        etAliases.setText(prefs.aliases)
        tvPerms = findViewById(R.id.tvPerms)
        tvService = findViewById(R.id.tvService)
        tvModel = findViewById(R.id.tvModel)
        btnDownload = findViewById(R.id.btnDownload)

        val spLang = findViewById<Spinner>(R.id.spLanguage)
        spLang.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("English (US)", "فارسی (Persian)"))
        spLang.setSelection(if (prefs.language == "fa") 1 else 0)
        spLang.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val lang = if (pos == 1) "fa" else "en"
                if (lang != prefs.language) {
                    saveTexts()
                    prefs.language = lang
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        seek(R.id.seekSpeed, R.id.tvSpeed, R.string.speech_speed, 50, 200, prefs.ttsRate) { prefs.ttsRate = it }
        seek(R.id.seekVolume, R.id.tvVolume, R.string.response_volume, 0, 100, prefs.ttsVolume) { prefs.ttsVolume = it }
        seek(R.id.seekTimeout, R.id.tvTimeout, R.string.listen_timeout, 3, 20, prefs.listenTimeoutSec) { prefs.listenTimeoutSec = it }

        findViewById<MaterialButton>(R.id.btnSave).setOnClickListener {
            saveTexts()
            Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialButton>(R.id.btnAddShortcut).setOnClickListener {
            pickLauncher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
        }
        findViewById<MaterialButton>(R.id.btnRemoveShortcut).setOnClickListener { removeShortcut() }
        findViewById<MaterialButton>(R.id.btnGrant).setOnClickListener { grantPermissions() }
        findViewById<MaterialButton>(R.id.btnBattery).setOnClickListener { batterySettings() }
        findViewById<MaterialButton>(R.id.btnSamsung).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.samsung_title)
                .setMessage(R.string.samsung_body)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
        findViewById<MaterialButton>(R.id.btnOverlay).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        findViewById<MaterialButton>(R.id.btnAssistant).setOnClickListener { chooseAssistant() }
        btnDownload.setOnClickListener { downloadModel() }
        findViewById<MaterialButton>(R.id.btnImport).setOnClickListener {
            importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) runOnUiThread { if (!isDestroyed) fillVoices() }
        }
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
        ServiceBus.add(listener)
        refresh()
    }

    override fun onStop() {
        saveTexts()
        ServiceBus.remove(listener)
        ServiceBus.visibleActivities--
        super.onStop()
    }

    override fun onDestroy() {
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        tts = null
        super.onDestroy()
    }

    private fun askSpokenWord(uri: Uri) {
        var name = ""
        var number = ""
        contentResolver.query(
            uri,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0) ?: ""
                number = c.getString(1) ?: ""
            }
        }
        if (number.isEmpty()) return
        val input = EditText(this)
        input.setText(name)
        input.setSelection(input.text.length)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.shortcut_say, name))
            .setView(input)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val keys = input.text.toString().split(",", "،")
                    .map { com.kavir.assistant.Text.normalize(it) }.filter { it.isNotEmpty() }
                if (keys.isNotEmpty()) {
                    var list = prefs.shortcuts().filter { it.first !in keys }
                    for (k in keys) list = list + Triple(k, name, number)
                    prefs.saveShortcuts(list)
                    Toast.makeText(this, getString(R.string.shortcut_saved, keys[0]), Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun removeShortcut() {
        val list = prefs.shortcuts()
        if (list.isEmpty()) {
            Toast.makeText(this, R.string.shortcut_none, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setItems(list.map { "${it.first} → ${it.second}" }.toTypedArray()) { _, i ->
                prefs.saveShortcuts(list.filterIndexed { idx, _ -> idx != i })
            }
            .show()
    }

    private fun saveTexts() {
        prefs.setWakeWordsFor(prefs.language, etWake.text.toString())
        prefs.aliases = etAliases.text.toString()
    }

    private fun seek(seekId: Int, labelId: Int, fmt: Int, min: Int, max: Int, value: Int, save: (Int) -> Unit) {
        val sb = findViewById<SeekBar>(seekId)
        val tv = findViewById<TextView>(labelId)
        sb.max = max - min
        sb.progress = value.coerceIn(min, max) - min
        tv.text = getString(fmt, value)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p + min
                tv.text = getString(fmt, v)
                if (fromUser) save(v)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun fillVoices() {
        val t = tts ?: return
        voices = try {
            t.voices?.filter { !it.isNetworkConnectionRequired }?.sortedBy { it.locale.toString() + it.name } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        val labels = listOf(getString(R.string.voice_default)) + voices.map { "${it.locale.displayName} · ${it.name}" }
        val sp = findViewById<Spinner>(R.id.spVoice)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        sp.setSelection(voices.indexOfFirst { it.name == prefs.voiceName } + 1)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                prefs.voiceName = if (pos == 0) "" else voices[pos - 1].name
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun grantPermissions() {
        val need = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = need.filter { !hasPerm(it) }
        if (missing.isEmpty()) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            permLauncher.launch(missing.toTypedArray())
        }
    }

    private fun batterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun chooseAssistant() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val rm = getSystemService(RoleManager::class.java)
                if (rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                    roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                    return
                }
            }
        } catch (_: Exception) {
        }
        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
    }

    private fun downloadModel() {
        if (busy) return
        busy = true
        btnDownload.isEnabled = false
        val lang = prefs.language
        val app = applicationContext
        Thread {
            val err = ModelManager.download(app, lang) { p ->
                runOnUiThread { if (!isDestroyed) tvModel.text = getString(R.string.downloading, p) }
            }
            finishModelJob(err)
        }.start()
    }

    private fun importModel(uri: Uri) {
        if (busy) return
        busy = true
        tvModel.setText(R.string.importing)
        val lang = prefs.language
        val app = applicationContext
        Thread {
            val err = try {
                val input = contentResolver.openInputStream(uri) ?: throw IllegalStateException("Cannot open file")
                input.use { ModelManager.extract(app, lang, it) }
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            finishModelJob(err)
        }.start()
    }

    private fun finishModelJob(err: String?) {
        runOnUiThread {
            busy = false
            if (isDestroyed) return@runOnUiThread
            btnDownload.isEnabled = true
            Toast.makeText(
                this,
                if (err == null) getString(R.string.download_done) else getString(R.string.download_failed, err),
                Toast.LENGTH_LONG
            ).show()
            refresh()
        }
    }

    private fun refresh() {
        fun line(name: String, ok: Boolean) = "${if (ok) "✔" else "✘"} $name — ${getString(if (ok) R.string.granted else R.string.denied)}"
        val lines = mutableListOf(
            line("Microphone", hasPerm(Manifest.permission.RECORD_AUDIO)),
            line("Contacts", hasPerm(Manifest.permission.READ_CONTACTS)),
            line("Phone calls", hasPerm(Manifest.permission.CALL_PHONE))
        )
        if (Build.VERSION.SDK_INT >= 33) lines.add(line("Notifications", hasPerm(Manifest.permission.POST_NOTIFICATIONS)))
        val pm = getSystemService(PowerManager::class.java)
        lines.add(line("Unrestricted battery", pm.isIgnoringBatteryOptimizations(packageName)))
        lines.add(line("Display over other apps", Settings.canDrawOverlays(this)))
        tvPerms.text = lines.joinToString("\n")

        val running = ServiceBus.state != AssistantState.STOPPED
        tvService.text = getString(R.string.service_status, getString(if (running) R.string.running else R.string.not_running))

        val ok = ModelManager.isInstalled(this, prefs.language)
        tvModel.text = getString(if (ok) R.string.model_ready else R.string.model_missing)
        btnDownload.visibility = if (ok) View.GONE else View.VISIBLE
    }
}
