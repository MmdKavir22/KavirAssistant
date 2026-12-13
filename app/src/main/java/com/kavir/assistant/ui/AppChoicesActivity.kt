package com.kavir.assistant.ui

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.commands.AppResolver

/** Choose which installed app handles maps, messages, music and the camera. */
class AppChoicesActivity : AppCompatActivity() {
    private class Role(val key: String, val title: Int, val desc: Int)

    private val roles = listOf(
        Role("maps", R.string.role_maps, R.string.role_maps_d),
        Role("messages", R.string.role_messages, R.string.role_messages_d),
        Role("music", R.string.role_music, R.string.role_music_d),
        Role("camera", R.string.role_camera, R.string.role_camera_d)
    )

    private lateinit var prefs: Prefs
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        title = getString(R.string.app_choices_title)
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
        setTextColor(ContextCompat.getColor(this@AppChoicesActivity, color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun labelOf(pkg: String): String {
        if (pkg.isBlank()) return getString(R.string.role_auto)
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    private fun render() {
        container.removeAllViews()
        for (role in roles) {
            container.addView(text(getString(role.title), 18f, R.color.kavir_accent, bold = true), lp(24))
            container.addView(text(getString(role.desc), 13f, R.color.kavir_muted), lp(4))
            container.addView(text(labelOf(prefs.roleApp(role.key)), 16f, R.color.kavir_on_bg, bold = true), lp(8))
            container.addView(
                MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    setText(R.string.btn_choose)
                    setOnClickListener { choose(role) }
                },
                lp(6)
            )
        }
        container.addView(MaterialSwitch(this).apply {
            setText(R.string.sms_confirm)
            setTextColor(ContextCompat.getColor(this@AppChoicesActivity, R.color.kavir_on_bg))
            isChecked = prefs.smsConfirm
            setOnCheckedChangeListener { _, c -> prefs.smsConfirm = c }
        }, lp(32))
        container.addView(MaterialSwitch(this).apply {
            setText(R.string.read_aloud)
            setTextColor(ContextCompat.getColor(this@AppChoicesActivity, R.color.kavir_on_bg))
            isChecked = prefs.readAloud
            setOnCheckedChangeListener { _, c -> prefs.readAloud = c }
        }, lp(16))
        container.addView(
            MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.btn_msg_filters)
                setOnClickListener { startActivity(android.content.Intent(this@AppChoicesActivity, MessageFilterActivity::class.java)) }
            },
            lp(8)
        )
        container.addView(MaterialSwitch(this).apply {
            setText(R.string.use_bluetooth)
            setTextColor(ContextCompat.getColor(this@AppChoicesActivity, R.color.kavir_on_bg))
            isChecked = prefs.useBluetooth
            setOnCheckedChangeListener { _, c ->
                prefs.useBluetooth = c
                android.widget.Toast.makeText(this@AppChoicesActivity, R.string.model_restart, android.widget.Toast.LENGTH_LONG).show()
            }
        }, lp(16))
    }

    private fun choose(role: Role) {
        val apps = AppResolver(this).installed().sortedBy { it.label.lowercase() }
        val items = listOf(getString(R.string.role_auto)) + apps.map { it.label }
        AlertDialog.Builder(this)
            .setTitle(role.title)
            .setItems(items.toTypedArray()) { _, i ->
                prefs.setRoleApp(role.key, if (i == 0) "" else apps[i - 1].pkg)
                render()
            }
            .show()
    }
}
