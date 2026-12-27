package com.kavir.assistant.ui

import android.os.Bundle
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.kavir.assistant.R

/** Plain-text guide listing everything the assistant understands. */
class HelpActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.help_title)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val text = TextView(this).apply {
            setPadding(pad, pad, pad, pad)
            textSize = 16f
            setLineSpacing(0f, 1.15f)
            setTextColor(ContextCompat.getColor(this@HelpActivity, R.color.kavir_on_bg))
            text = getString(R.string.help_text) + "\n\n" + getString(R.string.voice_credit)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this)
        scroll.addView(text, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
    }
}
