package com.kavir.assistant.admin

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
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
import com.kavir.assistant.R
import com.kavir.assistant.ai.Assistant
import com.kavir.assistant.ai.Knowledge
import java.util.concurrent.Executors

/** Owner's panel: log in with a GitHub token, then publish and remove shared answers. */
class AdminActivity : AppCompatActivity() {
    private var assistant: Assistant? = null
    private lateinit var state: AdminHooks.State
    private lateinit var box: LinearLayout
    private lateinit var status: TextView
    private val work = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keeps the token out of screenshots and the recent-apps preview.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        title = getString(R.string.admin_title)
        assistant = Assistant.get(this)
        val a = assistant
        if (a == null) {
            Toast.makeText(this, R.string.memory_unavailable, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        state = AdminHooks.State(this, a)
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        val scroll = ScrollView(this)
        scroll.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        if (state.token.isEmpty()) showLogin() else showPanel(a)
    }

    override fun onDestroy() {
        work.shutdown()
        super.onDestroy()
    }

    private fun showLogin() {
        box.removeAllViews()
        box.addView(text(getString(R.string.admin_intro), R.color.kavir_muted))
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            textDirection = View.TEXT_DIRECTION_LTR
            setHint(R.string.admin_token)
        }
        box.addView(input)
        status = text("", R.color.kavir_accent)
        box.addView(button(R.string.admin_login) {
            val token = input.text.toString().trim()
            if (token.isNotEmpty()) run({ GitHubPublisher(token).login() }) {
                state.token = token
                assistant?.let { showPanel(it) }
            }
        })
        box.addView(status)
    }

    private fun showPanel(a: Assistant) {
        box.removeAllViews()
        box.addView(text(getString(R.string.admin_logged_in, GitHubPublisher.OWNER), R.color.kavir_accent))
        status = text(state.last, R.color.kavir_accent)
        box.addView(status)
        box.addView(MaterialSwitch(this).apply {
            setText(R.string.admin_auto)
            setTextColor(ContextCompat.getColor(this@AdminActivity, R.color.kavir_on_bg))
            isChecked = state.auto
            setOnCheckedChangeListener { toggle, on ->
                if (on && !state.auto) {
                    AlertDialog.Builder(this@AdminActivity)
                        .setMessage(R.string.admin_auto_warning)
                        .setPositiveButton(android.R.string.ok) { _, _ -> state.auto = true }
                        .setNegativeButton(android.R.string.cancel) { _, _ -> toggle.isChecked = false }
                        .setOnCancelListener { toggle.isChecked = false }
                        .show()
                } else if (!on) state.auto = false
            }
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(button(R.string.share_choose) { chooseNew(a, list) })
        box.addView(button(R.string.admin_published) { showPublished(list) })
        box.addView(button(R.string.admin_logout) {
            state.token = ""
            showLogin()
        })
        box.addView(list)
    }

    private fun chooseNew(a: Assistant, list: LinearLayout) {
        val facts = a.store.facts(200)
        val entries = Knowledge.merge(emptyList(), a.store.answered(200).asReversed()).asReversed()
        choose(list, entries, facts, R.string.admin_publish) { chosen ->
            var total = 0
            run({ total = GitHubPublisher(state.token).publish(chosen) }) {
                list.removeAllViews()
                status.text = getString(R.string.admin_done, total)
            }
        }
    }

    private fun showPublished(list: LinearLayout) {
        var entries: List<Knowledge.Entry> = emptyList()
        run({ entries = GitHubPublisher(state.token).published() }) {
            status.text = getString(R.string.admin_done, entries.size)
            choose(list, entries.asReversed(), emptyList(), R.string.admin_delete) { chosen ->
                var total = 0
                run({ total = GitHubPublisher(state.token).delete(chosen.map { it.question }.toSet()) }) {
                    list.removeAllViews()
                    status.text = getString(R.string.admin_done, total)
                }
            }
        }
    }

    /** Nothing is ticked in advance. */
    private fun choose(list: LinearLayout, entries: List<Knowledge.Entry>, facts: List<String>, action: Int, run: (List<Knowledge.Entry>) -> Unit) {
        list.removeAllViews()
        if (entries.isEmpty()) {
            list.addView(text(getString(R.string.admin_empty), R.color.kavir_muted))
            return
        }
        val boxes = entries.map { e ->
            val mark = if (Knowledge.looksPersonal(e, facts)) "⚠ " + getString(R.string.share_personal) + "\n" else ""
            val check = CheckBox(this).apply {
                text = "$mark❓ ${e.question}\n\n${e.answer}"
                setTextColor(ContextCompat.getColor(this@AdminActivity, R.color.kavir_on_bg))
                setPadding(dp(8), dp(12), 0, dp(12))
            }
            list.addView(check)
            check to e
        }
        list.addView(button(action) {
            val chosen = boxes.filter { it.first.isChecked }.map { it.second }
            if (chosen.isEmpty()) Toast.makeText(this, R.string.share_pick, Toast.LENGTH_SHORT).show() else run(chosen)
        })
    }

    private var busy = false

    /** Network work off the main thread; errors are shown in the status line. */
    private fun run(job: () -> Unit, done: () -> Unit) {
        if (busy) return
        busy = true
        status.setText(R.string.admin_working)
        work.execute {
            val problem = try {
                job()
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                if (problem == null) {
                    status.text = ""
                    done()
                } else status.text = problem
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, color: Int) = TextView(this).apply {
        text = s
        textSize = 14f
        setPadding(0, dp(12), 0, dp(4))
        setTextColor(ContextCompat.getColor(this@AdminActivity, color))
    }

    private fun button(label: Int, action: () -> Unit) = MaterialButton(this).apply {
        setText(label)
        setOnClickListener { action() }
    }
}
