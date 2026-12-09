package com.kavir.assistant.ui

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.HistoryStore
import com.kavir.assistant.R

/** What the assistant heard and said recently: the quickest way to see why a command failed. */
class HistoryActivity : AppCompatActivity() {
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.history_title)
        val pad = (20 * resources.displayMetrics.density).toInt()
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val scroll = ScrollView(this)
        scroll.addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        container.removeAllViews()
        val rows = HistoryStore.all(this).reversed()
        val body = TextView(this).apply {
            textSize = 15f
            setLineSpacing(0f, 1.1f)
            setTextColor(ContextCompat.getColor(this@HistoryActivity, R.color.kavir_on_bg))
            text = if (rows.isEmpty()) getString(R.string.history_empty) else rows.joinToString("\n\n") {
                val p = it.split("\t")
                if (p.size >= 3) "${p[0]}\n${getString(R.string.history_heard, p[1])}\n${getString(R.string.history_said, p[2])}" else it
            }
        }
        container.addView(body)
        val gap = (16 * resources.displayMetrics.density).toInt()
        container.addView(MaterialButton(this).apply {
            setText(R.string.btn_forget_learned)
            setOnClickListener {
                com.kavir.assistant.Prefs(this@HistoryActivity).clearLearned()
                android.widget.Toast.makeText(this@HistoryActivity, R.string.saved, android.widget.Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = gap })
        if (rows.isEmpty()) return
        container.addView(MaterialButton(this).apply {
            setText(R.string.btn_clear_history)
            setOnClickListener {
                HistoryStore.clear(this@HistoryActivity)
                render()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = gap })
    }
}
