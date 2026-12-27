package com.kavir.assistant.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.Changelog
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.Updater

/** Shows the installed version, looks for a newer release and installs it. */
class UpdateActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var notes: TextView
    private lateinit var cards: LinearLayout
    private lateinit var btnCheck: MaterialButton
    private lateinit var btnInstall: MaterialButton
    private var info: Updater.Info? = null
    @Volatile private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.update_title)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        root.addView(label(getString(R.string.update_current, Updater.installedName(this)), 16f, R.color.kavir_on_bg))
        status = label("", 18f, R.color.kavir_accent, bold = true)
        root.addView(status, lp(16))
        notes = label("", 14f, R.color.kavir_muted)
        notes.visibility = View.GONE
        root.addView(notes, lp(12))
        cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(cards, lp(12))
        btnInstall = MaterialButton(this).apply {
            setText(R.string.btn_update_install)
            visibility = View.GONE
            setOnClickListener { installNow() }
        }
        root.addView(btnInstall, lp(20))
        btnCheck = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.btn_update_check)
            setOnClickListener { checkNow() }
        }
        root.addView(btnCheck, lp(8))
        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.notes_title)
            setOnClickListener { startActivity(Intent(this@UpdateActivity, ReleaseNotesActivity::class.java)) }
        }, lp(8))
        val scroll = ScrollView(this)
        scroll.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        checkNow()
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

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(ContextCompat.getColor(this@UpdateActivity, color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun ui(block: () -> Unit) {
        runOnUiThread { if (!isDestroyed) block() }
    }

    private fun checkNow() {
        if (busy) return
        busy = true
        status.setText(R.string.update_checking)
        btnInstall.visibility = View.GONE
        notes.visibility = View.GONE
        cards.removeAllViews()
        val app = applicationContext
        Thread {
            val r = Updater.check(app)
            ui {
                busy = false
                when (r) {
                    is Updater.Check.Available -> {
                        info = r.info
                        status.text = getString(R.string.update_available, r.info.name)
                        showNotes(r.info)
                        btnInstall.visibility = View.VISIBLE
                    }
                    Updater.Check.UpToDate -> status.setText(R.string.update_latest)
                    Updater.Check.NoRelease -> status.setText(R.string.update_no_release)
                    Updater.Check.NoNetwork -> status.setText(R.string.update_no_network)
                }
            }
        }.start()
    }

    /** Cards for every version newer than the installed one, or the release text for old releases. */
    private fun showNotes(found: Updater.Info) {
        val installed = Updater.installedCode(this)
        val newer = Changelog.load(this).filter { it.code > installed && it.code <= found.code }
        if (newer.any { it.code == found.code }) {
            for (entry in newer) cards.addView(ReleaseCards.release(this, entry), lp(10))
            ReleaseCards.appear(cards)
        } else if (found.notes.isNotBlank()) {
            notes.text = getString(R.string.update_notes, found.notes.trim())
            notes.visibility = View.VISIBLE
        }
    }

    private fun installNow() {
        val target = info ?: return
        if (busy) return
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.update_allow_install, Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        busy = true
        btnInstall.isEnabled = false
        btnCheck.isEnabled = false
        val app = applicationContext
        Thread {
            val file = Updater.download(app, target) { p -> ui { status.text = getString(R.string.update_downloading, p) } }
            if (file == null) {
                ui {
                    busy = false
                    btnInstall.isEnabled = true
                    btnCheck.isEnabled = true
                    status.setText(R.string.update_no_network)
                }
                return@Thread
            }
            ui { status.setText(R.string.update_installing) }
            try {
                Updater.install(app, file)
            } catch (_: Exception) {
                ui { status.setText(R.string.update_install_failed) }
            }
            ui {
                busy = false
                btnInstall.isEnabled = true
                btnCheck.isEnabled = true
            }
        }.start()
    }
}
