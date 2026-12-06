package com.kavir.assistant.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.AssistantState
import com.kavir.assistant.ModelManager
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.Text
import com.kavir.assistant.WakeWord
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Wake-word training: the user says "Hey Kavir" a few times, the offline recogniser writes down what
 * it heard, and those phrases become accepted wake phrases (so the assistant learns the user's voice
 * and accent instead of relying on guessed spellings).
 */
class WakeTrainActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var learnedView: TextView
    private lateinit var btnStart: MaterialButton
    @Volatile private var running = false
    @Volatile private var cancelled = false

    private val micLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) startTraining() else toast(getString(R.string.perm_needed))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        title = getString(R.string.train_title)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        root.addView(label(getString(R.string.train_intro), 15f, R.color.kavir_on_bg))
        btnStart = MaterialButton(this).apply {
            setText(R.string.btn_train_start)
            setOnClickListener { startTraining() }
        }
        root.addView(btnStart, lp(top = 16))
        status = label("", 18f, R.color.kavir_accent, bold = true)
        root.addView(status, lp(top = 16))
        log = label("", 15f, R.color.kavir_on_bg)
        root.addView(log, lp(top = 8))
        learnedView = label("", 14f, R.color.kavir_muted)
        root.addView(learnedView, lp(top = 16))
        root.addView(
            MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.btn_train_clear)
                setOnClickListener {
                    prefs.setLearnedWakeFor(prefs.language, emptyList())
                    showLearned()
                }
            },
            lp(top = 12)
        )
        val scroll = ScrollView(this)
        scroll.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        showLearned()
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
    }

    override fun onStop() {
        ServiceBus.visibleActivities--
        super.onStop()
    }

    override fun onDestroy() {
        cancelled = true
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(ContextCompat.getColor(this@WakeTrainActivity, color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun ui(block: () -> Unit) {
        runOnUiThread { if (!isDestroyed) block() }
    }

    private fun showLearned() {
        val list = prefs.learnedWakeFor(prefs.language)
        learnedView.text = getString(R.string.train_learned, if (list.isEmpty()) "-" else list.joinToString(", "))
    }

    private fun startTraining() {
        if (running) return
        if (ServiceBus.state != AssistantState.STOPPED) {
            toast(getString(R.string.train_stop_first))
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val lang = prefs.language
        if (!ModelManager.isInstalled(this, lang)) {
            toast(getString(R.string.model_missing))
            return
        }
        running = true
        cancelled = false
        btnStart.isEnabled = false
        log.text = ""
        val app = applicationContext
        Thread { runTraining(app, lang) }.start()
    }

    private fun runTraining(app: Context, lang: String) {
        var model: Model? = null
        var rec: Recognizer? = null
        var ar: AudioRecord? = null
        val heard = ArrayList<String>()
        try {
            ui { status.setText(R.string.train_loading) }
            model = ModelManager.load(app, lang) ?: return
            rec = Recognizer(model, 16000f) // full vocabulary, no grammar: we want to see what it really hears
            val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            ar = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 2
            )
            if (ar.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException(getString(R.string.err_mic))
            val buf = ByteArray(4096)
            for (round in 1..ROUNDS) {
                if (cancelled) return
                ui { status.text = getString(R.string.train_round, round, ROUNDS) }
                rec.reset()
                ar.startRecording()
                var text = ""
                val end = SystemClock.elapsedRealtime() + 6000
                while (!cancelled && SystemClock.elapsedRealtime() < end) {
                    val n = ar.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    if (rec.acceptWaveForm(buf, n)) {
                        val t = JSONObject(rec.result).optString("text", "")
                        if (t.isNotBlank()) {
                            text = t
                            break
                        }
                    }
                }
                if (text.isBlank()) text = JSONObject(rec.finalResult).optString("text", "")
                ar.stop()
                val norm = Text.normalize(text)
                heard.add(norm)
                ui {
                    log.append((if (norm.isBlank()) getString(R.string.train_nothing) else getString(R.string.train_heard, norm)) + "\n")
                }
                Thread.sleep(700)
            }
            val usable = heard
                .filter { it.isNotEmpty() && it.split(" ").size <= 4 && !WakeWord.isEveryday(it, lang) }
                .distinct()
            val saved = Prefs(app)
            saved.setLearnedWakeFor(lang, (saved.learnedWakeFor(lang) + usable).distinct())
            ui {
                status.text = if (usable.isEmpty()) getString(R.string.train_none) else getString(R.string.train_done, usable.size)
                showLearned()
            }
        } catch (e: Exception) {
            ui { status.text = e.message ?: e.javaClass.simpleName }
        } finally {
            try { ar?.release() } catch (_: Exception) {}
            try { rec?.close() } catch (_: Throwable) {}
            try { model?.close() } catch (_: Throwable) {}
            running = false
            ui { btnStart.isEnabled = true }
        }
    }

    companion object {
        private const val ROUNDS = 5
    }
}
