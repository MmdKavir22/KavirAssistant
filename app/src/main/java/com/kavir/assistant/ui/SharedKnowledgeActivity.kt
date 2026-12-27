package com.kavir.assistant.ui

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.R
import com.kavir.assistant.ai.Assistant
import com.kavir.assistant.ai.Knowledge

/** Download the shared answers, or choose your own to publish. */
class SharedKnowledgeActivity : AppCompatActivity() {
    private var assistant: Assistant? = null
    private lateinit var url: EditText
    private lateinit var status: TextView
    private lateinit var choices: LinearLayout
    private val boxes = ArrayList<Pair<CheckBox, Knowledge.Entry>>()

    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val a = assistant ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        val chosen = boxes.filter { it.first.isChecked }.map { it.second }
        try {
            // Keeps what is already downloaded, so the published file grows instead of being replaced.
            val json = Knowledge.write(Knowledge.merge(a.knowledge.entries(), chosen))
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            status.setText(R.string.share_saved)
        } catch (e: Exception) {
            status.text = e.message ?: e.javaClass.simpleName
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.share_title)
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
        box.addView(text(getString(R.string.share_intro), R.color.kavir_muted))
        url = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            textDirection = View.TEXT_DIRECTION_LTR
            setHint(R.string.share_url_hint)
            setText(a.settings.knowledgeUrl)
        }
        box.addView(url)
        box.addView(button(R.string.share_download) {
            a.settings.knowledgeUrl = url.text.toString()
            status.setText(R.string.share_downloading)
            a.downloadKnowledge { count, problem ->
                if (!isDestroyed) status.text = problem ?: getString(R.string.share_installed, count)
            }
        })
        status = text(getString(R.string.share_installed, a.knowledge.entries().size), R.color.kavir_accent)
        box.addView(status)
        box.addView(button(R.string.share_remove) {
            a.knowledge.remove()
            status.text = getString(R.string.share_installed, 0)
        })
        box.addView(text(getString(R.string.share_warning), R.color.kavir_on_bg))
        box.addView(button(R.string.share_choose) { listAnswers(a) })
        choices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(choices)

        val scroll = ScrollView(this)
        scroll.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
    }

    /** Nothing is ticked: each answer is shared only if the user picks it. */
    private fun listAnswers(a: Assistant) {
        choices.removeAllViews()
        boxes.clear()
        val facts = a.store.facts(200)
        val entries = Knowledge.merge(emptyList(), a.store.answered(200).asReversed()).asReversed()
        if (entries.isEmpty()) {
            choices.addView(text(getString(R.string.share_nothing), R.color.kavir_muted))
            return
        }
        for (e in entries) {
            val mark = if (Knowledge.looksPersonal(e, facts)) "⚠ " + getString(R.string.share_personal) + "\n" else ""
            val check = CheckBox(this).apply {
                text = "$mark❓ ${e.question}\n\n${e.answer}"
                setTextColor(ContextCompat.getColor(this@SharedKnowledgeActivity, R.color.kavir_on_bg))
                setPadding(dp(8), dp(12), 0, dp(12))
            }
            boxes.add(check to e)
            choices.addView(check)
        }
        choices.addView(button(R.string.share_export) {
            if (boxes.none { it.first.isChecked }) Toast.makeText(this, R.string.share_pick, Toast.LENGTH_SHORT).show()
            else saveFile.launch("kavir-knowledge.json")
        })
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, color: Int) = TextView(this).apply {
        text = s
        textSize = 14f
        setPadding(0, dp(12), 0, dp(4))
        setTextColor(ContextCompat.getColor(this@SharedKnowledgeActivity, color))
    }

    private fun button(label: Int, action: () -> Unit) = MaterialButton(this).apply {
        setText(label)
        setOnClickListener { action() }
    }
}
