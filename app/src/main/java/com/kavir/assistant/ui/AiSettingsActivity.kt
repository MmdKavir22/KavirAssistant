package com.kavir.assistant.ui

import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.ai.Assistant
import com.kavir.assistant.ai.GeminiClient

/** Worker address, app token, model, and what the memory keeps. */
class AiSettingsActivity : AppCompatActivity() {
    private var assistant: Assistant? = null
    private lateinit var url: EditText
    private lateinit var token: EditText
    private lateinit var model: EditText
    private lateinit var result: TextView
    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.ai_title)
        assistant = Assistant.get(this)
        val a = assistant
        if (a == null) {
            Toast.makeText(this, R.string.memory_unavailable, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        box.addView(text(getString(R.string.ai_intro), R.color.kavir_muted))
        url = field(box, R.string.ai_url, a.settings.workerUrl, InputType.TYPE_TEXT_VARIATION_URI)
        token = field(box, R.string.ai_token, a.token, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        model = field(box, R.string.ai_model, a.settings.model, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)

        box.addView(button(R.string.ai_save_test) { saveAndTest(a) }, lp(16))
        result = text("", R.color.kavir_accent)
        box.addView(result, lp(8))
        box.addView(button(R.string.share_title) {
            startActivity(android.content.Intent(this, SharedKnowledgeActivity::class.java))
        }, lp(8))

        box.addView(switch(R.string.ai_ears, a.settings.cloudEars) { a.settings.cloudEars = it }, lp(16))
        box.addView(switch(R.string.ai_voice, a.settings.cloudVoice) { a.settings.cloudVoice = it }, lp(8))
        box.addView(switch(R.string.ai_share, a.settings.shareMemory) { a.settings.shareMemory = it }, lp(16))
        box.addView(switch(R.string.ai_queue, a.settings.queueOffline) {
            a.settings.queueOffline = it
            if (!it) a.store.clearQueue()
            a.changed()
        }, lp(8))

        info = text("", R.color.kavir_on_bg)
        box.addView(info, lp(24))
        box.addView(button(R.string.ai_clear_queue) { a.store.clearQueue(); a.changed(); done() }, lp(8))
        box.addView(button(R.string.ai_clear_cache) { a.store.clearAnswerCache(); done() }, lp(8))
        box.addView(button(R.string.ai_clear_facts) { a.store.clearFacts(); done() }, lp(8))
        box.addView(button(R.string.ai_clear_all) {
            AlertDialog.Builder(this)
                .setMessage(R.string.ai_clear_all_confirm)
                .setPositiveButton(android.R.string.ok) { _, _ -> a.clearEverything(); done() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }, lp(8))

        val scroll = ScrollView(this)
        scroll.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        refresh()
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
    }

    override fun onStop() {
        assistant?.let { save(it) }
        ServiceBus.visibleActivities--
        super.onStop()
    }

    private fun save(a: Assistant) {
        val changed = url.text.toString().trim() != a.settings.workerUrl ||
            token.text.toString().trim() != a.token ||
            model.text.toString().trim() != a.settings.model
        if (!changed) return
        a.settings.workerUrl = url.text.toString()
        a.settings.model = model.text.toString()
        a.token = token.text.toString()
        a.settingsChanged()
    }

    private fun saveAndTest(a: Assistant) {
        save(a)
        if (GeminiClient.cleanUrl(a.settings.workerUrl) == null) {
            result.setText(R.string.ai_bad_url)
            return
        }
        result.setText(R.string.ai_testing)
        a.test { problem ->
            if (!isDestroyed) result.text = problem ?: getString(R.string.ai_test_ok)
        }
    }

    private fun done() {
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        refresh()
    }

    private fun refresh() {
        val a = assistant ?: return
        info.text = getString(R.string.ai_memory_info, a.store.count().toInt(), a.store.facts(1000).size, a.store.waiting())
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lp(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(s: String, color: Int) = TextView(this).apply {
        this.text = s
        textSize = 14f
        setTextColor(ContextCompat.getColor(this@AiSettingsActivity, color))
    }

    private fun field(box: LinearLayout, label: Int, value: String, type: Int): EditText {
        box.addView(text(getString(label), R.color.kavir_on_bg), lp(16))
        val e = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or type
            textDirection = android.view.View.TEXT_DIRECTION_LTR
            setText(value)
        }
        box.addView(e, lp(0))
        return e
    }

    private fun button(label: Int, action: () -> Unit) = MaterialButton(this).apply {
        setText(label)
        setOnClickListener { action() }
    }

    private fun switch(label: Int, value: Boolean, change: (Boolean) -> Unit) = MaterialSwitch(this).apply {
        setText(label)
        setTextColor(ContextCompat.getColor(this@AiSettingsActivity, R.color.kavir_on_bg))
        isChecked = value
        setOnCheckedChangeListener { _, c -> change(c) }
    }
}
