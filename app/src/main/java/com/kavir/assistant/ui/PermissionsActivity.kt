package com.kavir.assistant.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.R

/** Lists every permission the assistant needs, why, and lets the user grant each one. */
class PermissionsActivity : AppCompatActivity() {
    private class Item(
        val title: Int,
        val desc: Int,
        val required: Boolean,
        val granted: () -> Boolean,
        val action: () -> Unit
    )

    private lateinit var container: LinearLayout
    private val asked = HashSet<String>()
    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { render() }
    private val roleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { render() }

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

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun request(p: String) {
        if (asked.contains(p) && !has(p)) {
            // Already refused once: Android will not show the dialog again, so open the app page.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            asked.add(p)
            permLauncher.launch(arrayOf(p))
        }
    }

    private fun items(): List<Item> {
        val list = mutableListOf<Item>()
        list += Item(R.string.perm_mic, R.string.perm_mic_d, true, { has(Manifest.permission.RECORD_AUDIO) }, { request(Manifest.permission.RECORD_AUDIO) })
        list += Item(R.string.perm_contacts, R.string.perm_contacts_d, true, { has(Manifest.permission.READ_CONTACTS) }, { request(Manifest.permission.READ_CONTACTS) })
        list += Item(R.string.perm_phone, R.string.perm_phone_d, true, { has(Manifest.permission.CALL_PHONE) }, { request(Manifest.permission.CALL_PHONE) })
        if (Build.VERSION.SDK_INT >= 33) {
            list += Item(R.string.perm_notif, R.string.perm_notif_d, true, { has(Manifest.permission.POST_NOTIFICATIONS) }, { request(Manifest.permission.POST_NOTIFICATIONS) })
        }
        list += Item(
            R.string.perm_battery, R.string.perm_battery_d, true,
            { getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) },
            {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        )
        list += Item(
            R.string.perm_overlay, R.string.perm_overlay_d, true,
            { Settings.canDrawOverlays(this) },
            { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        )
        list += Item(
            R.string.perm_assistant, R.string.perm_assistant_d, false,
            {
                Build.VERSION.SDK_INT >= 29 && try {
                    getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
                } catch (_: Exception) {
                    false
                }
            },
            {
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        roleLauncher.launch(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                    } else {
                        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                    }
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                }
            }
        )
        return list
    }

    private fun render() {
        container.removeAllViews()
        val all = items()
        val ok = all.count { it.granted() }
        container.addView(text(getString(R.string.perm_summary, ok, all.size), 20f, R.color.kavir_on_bg, bold = true))

        for (it in all) {
            val done = it.granted()
            val tag = getString(if (it.required) R.string.perm_required else R.string.perm_optional)
            val mark = if (done) "✔" else "✘"
            container.addView(text("$mark ${getString(it.title)}  ·  $tag", 17f, if (done) R.color.kavir_accent else R.color.kavir_on_bg, bold = true, top = 20))
            container.addView(text(getString(it.desc), 14f, R.color.kavir_muted, top = 4))
            if (!done) {
                container.addView(MaterialButton(this).apply {
                    setText(R.string.btn_allow)
                    setOnClickListener { _ -> it.action() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            }
        }

        val missingRuntime = mutableListOf<String>()
        for (p in listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)) {
            if (!has(p)) missingRuntime.add(p)
        }
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) missingRuntime.add(Manifest.permission.POST_NOTIFICATIONS)
        if (missingRuntime.isNotEmpty()) {
            container.addView(MaterialButton(this).apply {
                setText(R.string.btn_allow_all)
                setOnClickListener { _ ->
                    asked.addAll(missingRuntime)
                    permLauncher.launch(missingRuntime.toTypedArray())
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(28) })
        }
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, top: Int = 0): TextView =
        TextView(this).apply {
            this.text = s
            textSize = size
            setTextColor(ContextCompat.getColor(this@PermissionsActivity, color))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
        }
}
