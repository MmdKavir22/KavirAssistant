package com.kavir.assistant.ui

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.ModelManager
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus

/** Download, choose and delete speech models. */
class ModelsActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var container: LinearLayout
    private var progress: TextView? = null
    @Volatile private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        title = getString(R.string.models_title)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        val scroll = ScrollView(this)
        scroll.addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
        render()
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
        setTextColor(ContextCompat.getColor(this@ModelsActivity, color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun outlined(label: Int, enabled: Boolean = true, onClick: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(label)
            isEnabled = enabled
            setOnClickListener { onClick() }
        }

    private fun render() {
        container.removeAllViews()
        container.addView(text(getString(R.string.models_intro), 14f, R.color.kavir_muted))
        progress = text("", 15f, R.color.kavir_accent, bold = true)
        container.addView(progress, lp(12))

        for (lang in listOf("en", "fa")) {
            container.addView(text(getString(if (lang == "en") R.string.models_lang_en else R.string.models_lang_fa), 20f, R.color.kavir_accent, bold = true), lp(28))
            val active = ModelManager.activeId(this, lang)
            for (m in ModelManager.catalog.filter { it.lang == lang }) {
                val downloaded = ModelManager.isDownloaded(this, m.id)
                container.addView(text(m.title, 16f, R.color.kavir_on_bg, bold = true), lp(16))
                container.addView(text(getString(R.string.model_line, m.sizeMb), 13f, R.color.kavir_muted), lp(2))
                val state = when {
                    !downloaded -> R.string.model_state_none
                    m.id == active -> R.string.model_state_active
                    else -> R.string.model_state_installed
                }
                container.addView(text(getString(state), 14f, if (m.id == active) R.color.kavir_accent else R.color.kavir_on_bg), lp(2))
                if (m.large) container.addView(text(getString(R.string.model_large_warn), 12f, R.color.kavir_muted), lp(2))
                if (!downloaded) {
                    container.addView(outlined(R.string.btn_dl, !busy) { download(m) }, lp(6))
                } else {
                    if (m.id != active) container.addView(outlined(R.string.btn_use_model, !busy) { use(m) }, lp(6))
                    container.addView(outlined(R.string.btn_del, !busy) { confirmDelete(m) }, lp(4))
                }
            }
        }
    }

    private fun use(m: ModelManager.ModelInfo) {
        prefs.setActiveModel(m.lang, m.id)
        Toast.makeText(this, R.string.model_restart, Toast.LENGTH_LONG).show()
        render()
    }

    private fun confirmDelete(m: ModelManager.ModelInfo) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.model_delete_confirm, m.title))
            .setPositiveButton(R.string.btn_del) { _, _ ->
                ModelManager.delete(this, m.id)
                Toast.makeText(this, R.string.model_deleted, Toast.LENGTH_SHORT).show()
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun download(m: ModelManager.ModelInfo) {
        if (busy) return
        busy = true
        render()
        val app = applicationContext
        Thread {
            val err = ModelManager.download(app, m.id) { p ->
                runOnUiThread { if (!isDestroyed) progress?.text = getString(R.string.downloading, p) }
            }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                if (err == null) {
                    prefs.setActiveModel(m.lang, m.id)
                    Toast.makeText(this, R.string.download_done, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, getString(R.string.download_failed, err), Toast.LENGTH_LONG).show()
                }
                render()
            }
        }.start()
    }
}
