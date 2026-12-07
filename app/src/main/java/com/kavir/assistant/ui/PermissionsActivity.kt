package com.kavir.assistant.ui

import android.Manifest
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.AssistantState
import com.kavir.assistant.KavirAccessibilityService
import com.kavir.assistant.ModelManager
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus

/**
 * One screen for everything Android must approve: permissions, special access, optional items and
 * system tasks (speech model, Samsung battery guide). "Allow everything" walks through them in turn.
 */
class PermissionsActivity : AppCompatActivity() {
    private class Item(
        val key: String,
        val title: Int,
        val desc: Int,
        val granted: () -> Boolean,
        val launch: () -> Unit
    )

    private lateinit var container: LinearLayout
    private var modelView: TextView? = null
    private var wizard = false
    private var busy = false
    private val tried = HashSet<String>()
    private val asked = HashSet<String>()

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onStepDone() }
    private val screenLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { onStepDone() }
    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) importModel(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.perm_screen_title)
        val scroll = ScrollView(this)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        scroll.addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
    }

    override fun onStop() {
        ServiceBus.visibleActivities--
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!wizard) render()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    // ---------- the items ----------

    private fun runtimePerms(): List<String> {
        val list = mutableListOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        return list
    }

    private fun request(p: String) {
        if (asked.contains(p) && !has(p)) {
            // Refused before: Android will not show the dialog again, so open the app page.
            screenLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            asked.add(p)
            permLauncher.launch(arrayOf(p))
        }
    }

    private fun runtimeItems(): List<Item> {
        val list = mutableListOf(
            Item("mic", R.string.perm_mic, R.string.perm_mic_d, { has(Manifest.permission.RECORD_AUDIO) }, { request(Manifest.permission.RECORD_AUDIO) }),
            Item("contacts", R.string.perm_contacts, R.string.perm_contacts_d, { has(Manifest.permission.READ_CONTACTS) }, { request(Manifest.permission.READ_CONTACTS) }),
            Item("phone", R.string.perm_phone, R.string.perm_phone_d, { has(Manifest.permission.CALL_PHONE) }, { request(Manifest.permission.CALL_PHONE) })
        )
        if (Build.VERSION.SDK_INT >= 33) {
            list.add(Item("notif", R.string.perm_notif, R.string.perm_notif_d, { has(Manifest.permission.POST_NOTIFICATIONS) }, { request(Manifest.permission.POST_NOTIFICATIONS) }))
        }
        return list
    }

    private fun screen(intent: Intent, fallback: Intent? = null) {
        try {
            screenLauncher.launch(intent)
        } catch (_: Exception) {
            try {
                if (fallback != null) screenLauncher.launch(fallback) else onStepDone()
            } catch (_: Exception) {
                onStepDone()
            }
        }
    }

    private fun specialItems(): List<Item> = listOf(
        Item(
            "battery", R.string.perm_battery, R.string.perm_battery_d,
            { getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) },
            {
                screen(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                )
            }
        ),
        Item(
            "overlay", R.string.perm_overlay, R.string.perm_overlay_d,
            { Settings.canDrawOverlays(this) },
            { screen(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        ),
        Item(
            "dnd", R.string.perm_dnd, R.string.perm_dnd_d,
            { getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted },
            { screen(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        ),
        Item(
            "access", R.string.perm_access, R.string.perm_access_d,
            { KavirAccessibilityService.isEnabled(this) },
            { screen(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        ),
        Item(
            "notifaccess", R.string.perm_notifaccess, R.string.perm_notifaccess_d,
            { NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName) },
            { screen(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        )
    )

    private fun assistantItem() = Item(
        "assistant", R.string.perm_assistant, R.string.perm_assistant_d,
        {
            Build.VERSION.SDK_INT >= 29 && try {
                getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
            } catch (_: Exception) {
                false
            }
        },
        {
            val fallback = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    screen(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), fallback)
                } else {
                    screen(fallback)
                }
            } catch (_: Exception) {
                screen(fallback)
            }
        }
    )

    // ---------- "Allow everything" ----------

    private fun allowAll() {
        wizard = true
        tried.clear()
        val missing = runtimePerms().filter { !has(it) }
        if (missing.isNotEmpty()) {
            asked.addAll(missing)
            permLauncher.launch(missing.toTypedArray())
        } else {
            nextSpecial()
        }
    }

    private fun onStepDone() {
        if (wizard) nextSpecial() else render()
    }

    private fun nextSpecial() {
        val next = specialItems().firstOrNull { !it.granted() && it.key !in tried }
        if (next == null) {
            wizard = false
            render()
            return
        }
        tried.add(next.key)
        next.launch()
    }

    // ---------- speech model ----------

    private fun downloadModel(key: String = Prefs(this).language) {
        if (busy) return
        busy = true
        render()
        val app = applicationContext
        Thread {
            val err = ModelManager.download(app, key) { p ->
                runOnUiThread { if (!isDestroyed) modelView?.text = getString(R.string.downloading, p) }
            }
            finishModelJob(err, key)
        }.start()
    }

    private fun importModel(uri: Uri) {
        if (busy) return
        busy = true
        render()
        val lang = Prefs(this).language
        val app = applicationContext
        Thread {
            val err = try {
                val input = contentResolver.openInputStream(uri) ?: throw IllegalStateException("Cannot open file")
                input.use { ModelManager.extract(app, lang, it) }
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            finishModelJob(err)
        }.start()
    }

    private fun finishModelJob(err: String?, key: String = "") {
        runOnUiThread {
            busy = false
            if (err == null && key == "en-large") Prefs(this).betterModel = true
            if (isDestroyed) return@runOnUiThread
            Toast.makeText(
                this,
                if (err == null) getString(R.string.download_done) else getString(R.string.download_failed, err),
                Toast.LENGTH_LONG
            ).show()
            render()
        }
    }

    // ---------- drawing ----------

    private fun render() {
        container.removeAllViews()
        val runtime = runtimeItems()
        val special = specialItems()
        val required = runtime + special
        val okCount = required.count { it.granted() }
        container.addView(text(getString(R.string.perm_summary, okCount, required.size), 20f, R.color.kavir_on_bg, bold = true))

        if (okCount < required.size) {
            container.addView(text(getString(R.string.perm_all_note), 13f, R.color.kavir_muted, top = 8))
            container.addView(MaterialButton(this).apply {
                setText(R.string.btn_allow_everything)
                setOnClickListener { allowAll() }
            }, lp(top = 12))
        }

        section(R.string.sec_runtime, runtime)
        section(R.string.sec_special, special)
        section(R.string.sec_optional, listOf(assistantItem()))

        // ----- system -----
        container.addView(text(getString(R.string.sec_system), 18f, R.color.kavir_accent, bold = true, top = 28))
        val running = ServiceBus.state != AssistantState.STOPPED
        container.addView(
            text(getString(R.string.service_status, getString(if (running) R.string.running else R.string.not_running)), 14f, R.color.kavir_on_bg, top = 8)
        )
        val installed = ModelManager.isInstalled(this, Prefs(this).language)
        val modelLine = text(getString(if (installed) R.string.model_ready else R.string.model_missing), 14f, R.color.kavir_on_bg, top = 8)
        modelView = modelLine
        container.addView(modelLine)
        if (!installed) {
            container.addView(outlined(R.string.btn_download_model) { downloadModel() }.apply { isEnabled = !busy }, lp(top = 8))
        }
        container.addView(outlined(R.string.btn_import) {
            importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }.apply { isEnabled = !busy }, lp(top = 8))
        val p = Prefs(this)
        if (p.language == "en") {
            if (!ModelManager.hasLargeEnglish(this)) {
                container.addView(outlined(R.string.btn_model_better) { downloadModel("en-large") }.apply { isEnabled = !busy }, lp(top = 8))
            } else {
                container.addView(text(getString(if (p.betterModel) R.string.model_better_on else R.string.model_small_on), 14f, R.color.kavir_on_bg, top = 8))
                container.addView(outlined(if (p.betterModel) R.string.btn_model_small else R.string.btn_model_big) {
                    p.betterModel = !p.betterModel
                    Toast.makeText(this, R.string.model_restart, Toast.LENGTH_LONG).show()
                    render()
                }, lp(top = 8))
            }
        }
        container.addView(outlined(R.string.btn_samsung) {
            AlertDialog.Builder(this)
                .setTitle(R.string.samsung_title)
                .setMessage(R.string.samsung_body)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }, lp(top = 8))
    }

    private fun section(title: Int, items: List<Item>) {
        container.addView(text(getString(title), 18f, R.color.kavir_accent, bold = true, top = 28))
        for (item in items) {
            val done = item.granted()
            val mark = if (done) "✔" else "✘"
            container.addView(text("$mark ${getString(item.title)}", 16f, if (done) R.color.kavir_accent else R.color.kavir_on_bg, bold = true, top = 16))
            container.addView(text(getString(item.desc), 13f, R.color.kavir_muted, top = 4))
            if (!done) {
                container.addView(outlined(R.string.btn_allow) { item.launch() }, lp(top = 6))
            }
        }
    }

    private fun outlined(label: Int, onClick: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(label)
            setOnClickListener { onClick() }
        }

    private fun lp(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, top: Int = 0): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(ContextCompat.getColor(this@PermissionsActivity, color))
            if (bold) setTypeface(typeface, Typeface.BOLD)
            layoutParams = lp(top)
        }
}
