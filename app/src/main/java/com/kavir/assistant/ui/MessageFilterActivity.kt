package com.kavir.assistant.ui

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
import com.google.android.material.materialswitch.MaterialSwitch
import com.kavir.assistant.MessageStore
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.commands.AppResolver

/** Choose which chat messages are never read aloud: links, some people, some words, some apps. */
class MessageFilterActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var etSenders: EditText
    private lateinit var etWords: EditText
    private lateinit var appsInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        title = getString(R.string.filters_title)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        box.addView(text(getString(R.string.filters_intro), 14f, R.color.kavir_muted))

        box.addView(MaterialSwitch(this).apply {
            setText(R.string.filters_skip_links)
            setTextColor(ContextCompat.getColor(this@MessageFilterActivity, R.color.kavir_on_bg))
            isChecked = prefs.msgSkipLinks
            setOnCheckedChangeListener { _, c -> prefs.msgSkipLinks = c }
        }, lp(16))

        box.addView(text(getString(R.string.filters_senders), 14f, R.color.kavir_accent, bold = true), lp(24))
        etSenders = multiLine(prefs.msgBlockSenders)
        box.addView(etSenders, lp(4))
        box.addView(outlined(R.string.btn_pick_sender) { pickSender() }, lp(4))

        box.addView(text(getString(R.string.filters_words), 14f, R.color.kavir_accent, bold = true), lp(24))
        etWords = multiLine(prefs.msgBlockWords)
        box.addView(etWords, lp(4))

        box.addView(text(getString(R.string.filters_apps), 14f, R.color.kavir_accent, bold = true), lp(24))
        appsInfo = text("", 13f, R.color.kavir_on_bg)
        box.addView(appsInfo, lp(4))
        box.addView(outlined(R.string.btn_pick_apps) { pickApps() }, lp(4))
        refreshApps()

        val scroll = ScrollView(this)
        scroll.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
    }

    override fun onStop() {
        prefs.msgBlockSenders = etSenders.text.toString()
        prefs.msgBlockWords = etWords.text.toString()
        ServiceBus.visibleActivities--
        super.onStop()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = s
        textSize = size
        setTextColor(ContextCompat.getColor(this@MessageFilterActivity, color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun multiLine(initial: String) = EditText(this).apply {
        setText(initial)
        gravity = android.view.Gravity.TOP
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        minLines = 3
        setTextColor(ContextCompat.getColor(this@MessageFilterActivity, R.color.kavir_on_bg))
    }

    private fun outlined(label: Int, onClick: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(label)
            setOnClickListener { onClick() }
        }

    /** Add someone who recently sent a message to the blocked list. */
    private fun pickSender() {
        val senders = MessageStore.all(this).map { it.sender }.filter { it.isNotBlank() }.distinct().reversed()
        if (senders.isEmpty()) {
            Toast.makeText(this, R.string.filters_no_recent, Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.btn_pick_sender)
            .setItems(senders.toTypedArray()) { _, i ->
                val current = etSenders.text.toString().trimEnd()
                etSenders.setText(if (current.isEmpty()) senders[i] else current + "\n" + senders[i])
            }
            .show()
    }

    private fun pickApps() {
        val apps = AppResolver(this).installed().sortedBy { it.label.lowercase() }
        val chosen = prefs.msgBlockApps.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        val checked = BooleanArray(apps.size) { apps[it].pkg in chosen }
        AlertDialog.Builder(this)
            .setTitle(R.string.btn_pick_apps)
            .setMultiChoiceItems(apps.map { it.label }.toTypedArray(), checked) { _, i, on ->
                if (on) chosen.add(apps[i].pkg) else chosen.remove(apps[i].pkg)
            }
            .setPositiveButton(R.string.btn_save) { _, _ ->
                prefs.msgBlockApps = chosen.joinToString("\n")
                refreshApps()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refreshApps() {
        val n = prefs.msgBlockApps.lines().count { it.isNotBlank() }
        appsInfo.text = getString(R.string.filters_apps_count, n)
    }
}
