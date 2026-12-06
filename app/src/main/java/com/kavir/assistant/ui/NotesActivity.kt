package com.kavir.assistant.ui

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.NotesStore
import com.kavir.assistant.R

/** Shows the voice notes saved with "take a note". */
class NotesActivity : AppCompatActivity() {
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.notes_title)
        val scroll = ScrollView(this)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        scroll.addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        container.removeAllViews()
        val notes = NotesStore.all(this)
        val body = TextView(this).apply {
            textSize = 16f
            setTextColor(ContextCompat.getColor(this@NotesActivity, R.color.kavir_on_bg))
            text = if (notes.isEmpty()) getString(R.string.notes_empty)
            else notes.reversed().joinToString("\n\n") { it.replace('\t', '\n') }
        }
        container.addView(body)
        if (notes.isEmpty()) return
        val gap = (16 * resources.displayMetrics.density).toInt()
        container.addView(MaterialButton(this).apply {
            setText(R.string.btn_share)
            setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, notes.joinToString("\n") { it.replace('\t', ' ') })
                startActivity(Intent.createChooser(send, null))
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = gap })
        container.addView(MaterialButton(this).apply {
            setText(R.string.btn_clear_notes)
            setOnClickListener {
                AlertDialog.Builder(this@NotesActivity)
                    .setMessage(R.string.btn_clear_notes)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        NotesStore.clear(this@NotesActivity)
                        render()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = gap / 2 })
    }
}
