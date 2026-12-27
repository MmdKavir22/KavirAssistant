package com.kavir.assistant.ui

import android.content.Intent
import android.os.Bundle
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
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.ai.Assistant

/** What the assistant remembers on this phone, and ways to clear it. */
class MemoryActivity : AppCompatActivity() {
    private var assistant: Assistant? = null
    private lateinit var info: TextView
    private lateinit var factBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        assistant = Assistant.get(this)
        val a = assistant
        if (a == null) {
            Toast.makeText(this, R.string.memory_unavailable, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        box.addView(text(getString(R.string.memory_title), 20f, R.color.kavir_on_bg))
        box.addView(text(getString(R.string.memory_intro), 13f, R.color.kavir_muted), lp(4))
        info = text("", 14f, R.color.kavir_accent)
        info.setBackgroundResource(R.drawable.bg_card)
        info.setPadding(dp(14), dp(12), dp(14), dp(12))
        box.addView(info, lp(12))
        box.addView(text(getString(R.string.memory_items), 14f, R.color.kavir_accent), lp(14))
        factBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(factBox, lp(4))

        box.addView(button(R.string.share_title) { startActivity(Intent(this, SharedKnowledgeActivity::class.java)) }, lp(12))
        box.addView(button(R.string.memory_clear_cache) { a.store.clearAnswerCache(); done() }, lp(4))
        box.addView(button(R.string.memory_clear_facts) { a.store.clearFacts(); done() }, lp(4))
        box.addView(button(R.string.memory_clear_all) {
            AlertDialog.Builder(this)
                .setMessage(R.string.memory_clear_all_confirm)
                .setPositiveButton(android.R.string.ok) { _, _ -> a.clearEverything(); done() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }, lp(4))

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
        ServiceBus.visibleActivities--
        super.onStop()
    }

    private fun done() {
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        refresh()
    }

    private fun refresh() {
        val a = assistant ?: return
        info.text = getString(R.string.memory_info, a.store.count().toInt(), a.store.facts(1000).size)
        factBox.removeAllViews()
        for ((tag, sentence) in a.store.factRows()) {
            val row = text(sentence, 14f, R.color.kavir_on_bg)
            row.setBackgroundResource(R.drawable.bg_card)
            row.setPadding(dp(14), dp(10), dp(14), dp(10))
            row.setOnClickListener { editFact(tag, sentence) }
            factBox.addView(row, lp(4))
        }
    }

    private fun editFact(tag: String, sentence: String) {
        val a = assistant ?: return
        val input = EditText(this)
        input.setText(sentence)
        AlertDialog.Builder(this)
            .setTitle(R.string.memory_edit)
            .setView(input)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty()) a.store.updateFact(tag, value)
                done()
            }
            .setNeutralButton(R.string.memory_delete) { _, _ -> a.store.deleteFact(tag); done() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(ContextCompat.getColor(this@MemoryActivity, color))
    }

    private fun button(label: Int, action: () -> Unit) = MaterialButton(this).apply {
        setText(label)
        setOnClickListener { action() }
    }
}
