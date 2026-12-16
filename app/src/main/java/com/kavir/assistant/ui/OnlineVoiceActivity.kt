package com.kavir.assistant.ui

import android.os.Bundle
import android.text.format.Formatter
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.kavir.assistant.OnlineVoice
import com.kavir.assistant.PersianPhrases
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus

/** Online Persian voice whose sentences are saved on the phone and then play offline. */
class OnlineVoiceActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var cacheInfo: TextView
    private lateinit var btnPrefetch: MaterialButton
    @Volatile private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        title = getString(R.string.online_title)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        box.addView(text(getString(R.string.online_intro), 14f, R.color.kavir_muted))
        box.addView(MaterialSwitch(this).apply {
            setText(R.string.online_use)
            setTextColor(ContextCompat.getColor(this@OnlineVoiceActivity, R.color.kavir_on_bg))
            isChecked = prefs.onlineVoice
            setOnCheckedChangeListener { _, c -> prefs.onlineVoice = c }
        }, lp(20))
        box.addView(MaterialSwitch(this).apply {
            setText(R.string.online_chats)
            setTextColor(ContextCompat.getColor(this@OnlineVoiceActivity, R.color.kavir_on_bg))
            isChecked = prefs.onlineVoiceChats
            setOnCheckedChangeListener { _, c -> prefs.onlineVoiceChats = c }
        }, lp(12))
        btnPrefetch = MaterialButton(this).apply {
            setText(R.string.online_prefetch)
            setOnClickListener { prefetch() }
        }
        box.addView(btnPrefetch, lp(24))
        status = text("", 15f, R.color.kavir_accent, bold = true)
        box.addView(status, lp(8))
        cacheInfo = text("", 14f, R.color.kavir_on_bg)
        box.addView(cacheInfo, lp(16))
        box.addView(
            MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.online_clear)
                setOnClickListener {
                    OnlineVoice.clear(this@OnlineVoiceActivity)
                    refresh()
                }
            },
            lp(8)
        )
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

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = s
        textSize = size
        setTextColor(ContextCompat.getColor(this@OnlineVoiceActivity, color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun refresh() {
        val size = Formatter.formatShortFileSize(this, OnlineVoice.cacheSize(this))
        val saved = PersianPhrases.common.count { OnlineVoice.isCached(this, "fa", it) }
        cacheInfo.text = getString(R.string.online_cache_info, size, saved, PersianPhrases.common.size)
    }

    /** Save the common sentences now (needs internet once); afterwards they play with no internet. */
    private fun prefetch() {
        if (busy) return
        if (!OnlineVoice.online(this)) {
            Toast.makeText(this, R.string.online_no_net, Toast.LENGTH_LONG).show()
            return
        }
        busy = true
        btnPrefetch.isEnabled = false
        val app = applicationContext
        Thread {
            val list = PersianPhrases.common
            var failed = 0
            for ((i, p) in list.withIndex()) {
                runOnUiThread { if (!isDestroyed) status.text = getString(R.string.online_progress, i + 1, list.size) }
                if (OnlineVoice.prepare(app, "fa", p) == null) failed++
                try { Thread.sleep(250) } catch (_: InterruptedException) { break }
            }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                btnPrefetch.isEnabled = true
                status.text = if (failed == 0) getString(R.string.online_done) else getString(R.string.online_partial, failed)
                refresh()
            }
        }.start()
    }
}
