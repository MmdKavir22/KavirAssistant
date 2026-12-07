package com.kavir.assistant.ui

import android.os.Bundle
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.commands.QuickSwitch
import com.kavir.assistant.commands.QuickSwitches

/** Set your own spoken phrases for the buttons in the swipe-down quick settings panel. */
class SwitchesActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        title = getString(R.string.switches_title)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        val scroll = ScrollView(this)
        scroll.addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        render()
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
    }

    override fun onStop() {
        ServiceBus.visibleActivities--
        super.onStop()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = s
        textSize = size
        setTextColor(ContextCompat.getColor(this@SwitchesActivity, color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun outlined(label: Int, onClick: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(label)
            setOnClickListener { onClick() }
        }

    private fun render() {
        container.removeAllViews()
        container.addView(text(getString(R.string.switches_intro), 14f, R.color.kavir_muted))
        val custom = prefs.customSwitches().toSet()
        for (sw in QuickSwitches.all(prefs)) {
            val (on, off) = prefs.switchRule(sw.key)
            container.addView(text(sw.title, 18f, R.color.kavir_accent, bold = true), lp(24))
            container.addView(text(getString(R.string.switch_on, on.ifBlank { getString(R.string.switch_none) }), 14f, R.color.kavir_on_bg), lp(4))
            container.addView(text(getString(R.string.switch_off, off.ifBlank { getString(R.string.switch_none) }), 14f, R.color.kavir_on_bg), lp(2))
            container.addView(outlined(R.string.btn_set_phrases) { editPhrases(sw, on, off) }, lp(6))
            if (sw.title in custom) {
                container.addView(outlined(R.string.btn_remove) { removeCustom(sw) }, lp(4))
            }
        }
        container.addView(MaterialButton(this).apply {
            setText(R.string.btn_add_switch)
            setOnClickListener { addCustom() }
        }, lp(32))
    }

    private fun editPhrases(sw: QuickSwitch, on: String, off: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val etOn = EditText(this).apply { setText(on); hint = getString(R.string.switch_dialog_on) }
        val etOff = EditText(this).apply { setText(off); hint = getString(R.string.switch_dialog_off) }
        box.addView(etOn)
        box.addView(etOff)
        AlertDialog.Builder(this)
            .setTitle(sw.title)
            .setView(box)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                prefs.setSwitchRule(sw.key, etOn.text.toString(), etOff.text.toString())
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun addCustom() {
        val input = EditText(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.switch_add_title)
            .setView(input)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty() && name !in prefs.customSwitches()) {
                    prefs.setCustomSwitches(prefs.customSwitches() + name)
                    render()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun removeCustom(sw: QuickSwitch) {
        prefs.setCustomSwitches(prefs.customSwitches().filter { it != sw.title })
        prefs.setSwitchRule(sw.key, "", "")
        render()
    }
}
