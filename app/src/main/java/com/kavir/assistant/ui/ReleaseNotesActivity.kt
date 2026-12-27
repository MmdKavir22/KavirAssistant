package com.kavir.assistant.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.Changelog
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.Updater

/**
 * Release history. The first list picks a version; the second one, "compare with", also shows
 * everything that changed between an older version and the picked one.
 */
class ReleaseNotesActivity : AppCompatActivity() {
    private var entries: List<Changelog.Entry> = emptyList()
    private lateinit var spVersion: Spinner
    private lateinit var spSince: Spinner
    private lateinit var cards: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.notes_title)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(ReleaseCards.text(this, getString(R.string.notes_title), 20f, R.color.kavir_on_bg, bold = true))
        root.addView(ReleaseCards.text(this, getString(R.string.notes_version_pick), 12f, R.color.kavir_muted), ReleaseCards.wide(this, 10))
        spVersion = Spinner(this)
        root.addView(spVersion, ReleaseCards.wide(this, 0))
        root.addView(ReleaseCards.text(this, getString(R.string.notes_compare), 12f, R.color.kavir_muted), ReleaseCards.wide(this, 8))
        spSince = Spinner(this)
        root.addView(spSince, ReleaseCards.wide(this, 0))
        cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(cards, ReleaseCards.wide(this, 8))
        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.notes_open_github)
            setOnClickListener { openOnGitHub() }
        }, ReleaseCards.wide(this, 14))
        val scroll = ScrollView(this)
        scroll.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)

        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = show()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        spVersion.onItemSelectedListener = listener
        spSince.onItemSelectedListener = listener
        reload()

        // Refresh the saved history when there is internet; the screen works without it.
        val app = applicationContext
        Thread {
            Updater.check(app)
            runOnUiThread { if (!isDestroyed && Changelog.load(app) != entries) reload() }
        }.start()
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
    }

    override fun onStop() {
        ServiceBus.visibleActivities--
        super.onStop()
    }

    private fun reload() {
        entries = Changelog.load(this)
        val installed = Updater.installedCode(this)
        val names = entries.map {
            if (it.code == installed) getString(R.string.notes_installed, it.version) else it.version
        }
        spVersion.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        spVersion.setSelection(entries.indexOfFirst { it.code == installed }.coerceAtLeast(0))
        spSince.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf(getString(R.string.notes_only_this)) + entries.map { it.version }
        )
        show()
    }

    private fun picked(): Changelog.Entry? = entries.getOrNull(spVersion.selectedItemPosition)

    private fun show() {
        cards.removeAllViews()
        val version = picked()
        if (version == null) {
            cards.addView(ReleaseCards.text(this, getString(R.string.notes_empty), 14f, R.color.kavir_muted))
            return
        }
        val since = entries.getOrNull(spSince.selectedItemPosition - 1)
        val list = if (since == null || since.code >= version.code) {
            listOf(version)
        } else {
            entries.filter { it.code > since.code && it.code <= version.code }
        }
        for (entry in list) cards.addView(ReleaseCards.release(this, entry), ReleaseCards.wide(this, 12))
        ReleaseCards.appear(cards)
    }

    private fun openOnGitHub() {
        val url = picked()?.url.orEmpty()
        if (!url.startsWith("https://github.com/")) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        }
    }
}
