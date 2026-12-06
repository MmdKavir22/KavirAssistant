package com.kavir.assistant.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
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
import androidx.core.os.LocaleListCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.Text
import com.kavir.assistant.commands.AppInfo
import com.kavir.assistant.commands.AppResolver

class SettingsActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var etWake: EditText
    private lateinit var etSleep: EditText
    private lateinit var etEnd: EditText
    private lateinit var etAliases: EditText
    private var tts: TextToSpeech? = null
    private var voices: List<Voice> = emptyList()

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val uri = r.data?.data
            if (r.resultCode == Activity.RESULT_OK && uri != null) askContactWord(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(R.layout.activity_settings)

        val swWake = findViewById<MaterialSwitch>(R.id.swWake)
        swWake.isChecked = prefs.wakeEnabled
        swWake.setOnCheckedChangeListener { _, c -> prefs.wakeEnabled = c }

        val swGreeting = findViewById<MaterialSwitch>(R.id.swGreeting)
        swGreeting.isChecked = prefs.wakeNeedsGreeting
        swGreeting.setOnCheckedChangeListener { _, c -> prefs.wakeNeedsGreeting = c }
        val swReply = findViewById<MaterialSwitch>(R.id.swReply)
        swReply.isChecked = prefs.wakeReply
        swReply.setOnCheckedChangeListener { _, c -> prefs.wakeReply = c }
        seek(R.id.seekStrict, R.id.tvStrict, R.string.wake_strictness, 30, 95, prefs.wakeStrictness) { prefs.wakeStrictness = it }

        etWake = findViewById(R.id.etWakeWords)
        etWake.setText(prefs.wakeWordsFor(prefs.language))
        etSleep = findViewById(R.id.etSleep)
        etSleep.setText(prefs.sleepPhrasesFor(prefs.language))
        etEnd = findViewById(R.id.etEnd)
        etEnd.setText(prefs.endPhraseFor(prefs.language))
        etAliases = findViewById(R.id.etAliases)
        etAliases.setText(prefs.aliases)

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
        findViewById<MaterialButton>(R.id.btnWakeTrain).setOnClickListener {
            saveTexts()
            startActivity(Intent(this, WakeTrainActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnShortcuts).setOnClickListener { shortcutsMenu() }
        findViewById<MaterialButton>(R.id.btnPermissions).setOnClickListener {
            saveTexts()
            startActivity(Intent(this, PermissionsActivity::class.java))
        }

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) runOnUiThread { if (!isDestroyed) fillVoices() }
        }
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
    }

    override fun onStop() {
        saveTexts()
        ServiceBus.visibleActivities--
        super.onStop()
    }

    override fun onDestroy() {
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        tts = null
        super.onDestroy()
    }

    private fun saveTexts() {
        prefs.setWakeWordsFor(prefs.language, etWake.text.toString())
        prefs.setSleepPhrasesFor(prefs.language, etSleep.text.toString())
        prefs.setEndPhraseFor(prefs.language, etEnd.text.toString())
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

    // ---------- shortcuts (one button, one menu) ----------

    private fun shortcutsMenu() {
        val items = arrayOf(getString(R.string.sc_add_contact), getString(R.string.sc_add_app), getString(R.string.sc_remove))
        AlertDialog.Builder(this)
            .setItems(items) { _, i ->
                when (i) {
                    0 -> pickLauncher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                    1 -> pickApp()
                    else -> removeShortcut()
                }
            }
            .show()
    }

    private fun splitKeys(raw: String): List<String> =
        raw.split(",", "،").map { Text.normalize(it) }.filter { it.isNotEmpty() }

    private fun askContactWord(uri: Uri) {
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
                val keys = splitKeys(input.text.toString())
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

    private fun pickApp() {
        val apps = AppResolver(this).installed().sortedBy { it.label.lowercase() }
        AlertDialog.Builder(this)
            .setTitle(R.string.sc_pick_app)
            .setItems(apps.map { it.label }.toTypedArray()) { _, i -> askAppWord(apps[i]) }
            .show()
    }

    private fun askAppWord(app: AppInfo) {
        val input = EditText(this)
        input.setText(app.label.lowercase())
        input.setSelection(input.text.length)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.shortcut_say_app, app.label))
            .setView(input)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val keys = splitKeys(input.text.toString())
                if (keys.isNotEmpty()) {
                    var list = prefs.appShortcuts().filter { it.first !in keys }
                    for (k in keys) list = list + Triple(k, app.label, app.pkg)
                    prefs.saveAppShortcuts(list)
                    Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun removeShortcut() {
        val contacts = prefs.shortcuts()
        val apps = prefs.appShortcuts()
        if (contacts.isEmpty() && apps.isEmpty()) {
            Toast.makeText(this, R.string.shortcut_none, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = contacts.map { "☎ ${it.first} → ${it.second}" } + apps.map { "▣ ${it.first} → ${it.second}" }
        AlertDialog.Builder(this)
            .setItems(labels.toTypedArray()) { _, i ->
                if (i < contacts.size) {
                    prefs.saveShortcuts(contacts.filterIndexed { idx, _ -> idx != i })
                } else {
                    val j = i - contacts.size
                    prefs.saveAppShortcuts(apps.filterIndexed { idx, _ -> idx != j })
                }
            }
            .show()
    }
}
