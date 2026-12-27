package com.kavir.assistant.ui

import android.content.Intent
import android.os.Bundle
import android.provider.ContactsContract
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.kavir.assistant.MessagePolicy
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
    private lateinit var approvedBox: LinearLayout

    // The system contact picker hands over only the chosen contact, so no permission is needed.
    private val contactPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@registerForActivityResult
        try {
            contentResolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) approve(MessagePolicy.ANY_APP, c.getString(0) ?: "")
            }
        } catch (_: Exception) {
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        title = getString(R.string.filters_title)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        box.addView(text(getString(R.string.smart_intro), 14f, R.color.kavir_muted))
        box.addView(toggle(R.string.smart_announce, prefs.announceMessages) { prefs.announceMessages = it }, lp(12))
        box.addView(toggle(R.string.smart_read, prefs.readAloud) { prefs.readAloud = it }, lp(4))
        box.addView(outlined(R.string.smart_snooze) {
            prefs.announceSnoozeUntil = System.currentTimeMillis() + 3600_000L
            Toast.makeText(this, R.string.smart_snoozed, Toast.LENGTH_SHORT).show()
        }, lp(4))
        box.addView(outlined(R.string.smart_unsnooze) {
            prefs.announceSnoozeUntil = 0
            Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        }, lp(4))
        box.addView(outlined(R.string.smart_access) {
            startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }, lp(4))

        box.addView(text(getString(R.string.smart_approved), 14f, R.color.kavir_accent, bold = true), lp(20))
        approvedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(approvedBox, lp(4))
        box.addView(outlined(R.string.smart_add_recent) { addFromRecent() }, lp(4))
        box.addView(outlined(R.string.smart_add_contact) {
            contactPicker.launch(Intent(Intent.ACTION_PICK, ContactsContract.Contacts.CONTENT_URI))
        }, lp(4))
        box.addView(outlined(R.string.smart_add_name) { addByName() }, lp(4))
        refreshApproved()

        box.addView(text(getString(R.string.filters_intro), 14f, R.color.kavir_muted), lp(24))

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

    private fun toggle(label: Int, value: Boolean, save: (Boolean) -> Unit) = MaterialSwitch(this).apply {
        setText(label)
        setTextColor(ContextCompat.getColor(this@MessageFilterActivity, R.color.kavir_on_bg))
        isChecked = value
        setOnCheckedChangeListener { _, c -> save(c) }
    }

    private fun approve(app: String, name: String) {
        if (name.isBlank()) return
        val list = MessagePolicy.parse(prefs.approvedReaders) + MessagePolicy.Approved(app, name.trim().replace('\t', ' ').replace('\n', ' '))
        prefs.approvedReaders = MessagePolicy.write(list)
        refreshApproved()
    }

    private fun appName(pkg: String): String = if (pkg == MessagePolicy.ANY_APP) getString(R.string.smart_all_apps) else try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    private fun refreshApproved() {
        approvedBox.removeAllViews()
        val list = MessagePolicy.parse(prefs.approvedReaders)
        if (list.isEmpty()) approvedBox.addView(text(getString(R.string.smart_none), 13f, R.color.kavir_muted))
        for (item in list) {
            approvedBox.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                this.text = "✕  ${item.name} · ${appName(item.app)}"
                setOnClickListener {
                    prefs.approvedReaders = MessagePolicy.write(list - item)
                    refreshApproved()
                }
            }, lp(2))
        }
    }

    private fun addFromRecent() {
        val recent = MessageStore.all(this).filter { it.sender.isNotBlank() }.reversed().distinctBy { it.app to it.sender }
        if (recent.isEmpty()) {
            Toast.makeText(this, R.string.filters_no_recent, Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.smart_add_recent)
            .setItems(recent.map { "${it.sender} · ${appName(it.app)}" }.toTypedArray()) { _, i -> approve(recent[i].app, recent[i].sender) }
            .show()
    }

    private fun addByName() {
        val input = EditText(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.smart_add_name)
            .setView(input)
            .setPositiveButton(R.string.btn_save) { _, _ -> approve(MessagePolicy.ANY_APP, input.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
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
