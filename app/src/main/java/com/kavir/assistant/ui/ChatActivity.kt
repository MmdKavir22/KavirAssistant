package com.kavir.assistant.ui

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.kavir.assistant.HistoryStore
import com.kavir.assistant.Prefs
import com.kavir.assistant.R
import com.kavir.assistant.ServiceBus
import com.kavir.assistant.ai.Assistant
import com.kavir.assistant.ai.Msg
import com.kavir.assistant.ai.Source
import com.kavir.assistant.commands.CommandRouter
import com.kavir.assistant.commands.Pending
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

/** Typed chat and the whole saved history (spoken and typed share it), with search. */
class ChatActivity : AppCompatActivity() {
    private var assistant: Assistant? = null
    private lateinit var router: CommandRouter
    private var pending: Pending? = null

    private lateinit var search: EditText
    private lateinit var input: EditText
    private lateinit var send: MaterialButton
    private lateinit var list: ListView

    private var rows: List<Msg> = emptyList()
    private var sending: String? = null
    private val work = Executors.newSingleThreadExecutor()
    private val onChange: () -> Unit = { refresh(false) }
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.chat_title)
        assistant = Assistant.get(this)
        val a = assistant
        if (a == null) {
            Toast.makeText(this, R.string.memory_unavailable, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        router = CommandRouter(applicationContext, Prefs(this))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        search = EditText(this).apply {
            setHint(R.string.chat_search)
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = refresh(true)
            })
        }
        root.addView(search)

        list = ListView(this).apply {
            divider = null
            adapter = Messages()
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = row()
        input = EditText(this).apply {
            setHint(R.string.chat_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 4
        }
        bottom.addView(input, weighted())
        send = MaterialButton(this).apply {
            setText(R.string.btn_send)
            setOnClickListener { submit() }
        }
        bottom.addView(send)
        root.addView(bottom)
        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        ServiceBus.visibleActivities++
        assistant?.add(onChange)
        refresh(true)
    }

    override fun onStop() {
        assistant?.remove(onChange)
        ServiceBus.visibleActivities--
        super.onStop()
    }

    override fun onDestroy() {
        work.shutdown() // a message being sent still finishes and is saved
        super.onDestroy()
    }

    private fun submit() {
        val a = assistant ?: return
        val said = input.text.toString().trim()
        if (said.isEmpty() || sending != null) return
        input.setText("")
        search.setText("")
        sending = said
        send.isEnabled = false
        val app = applicationContext
        work.execute {
            val answer = a.converse(said, pending, router)
            pending = answer.pending
            try { HistoryStore.add(app, said, answer.text) } catch (_: Exception) {}
            runOnUiThread {
                sending = null
                if (isDestroyed) return@runOnUiThread
                send.isEnabled = true
                refresh(true)
            }
        }
    }

    /** Reads and decrypts off the main thread. */
    private fun refresh(scroll: Boolean) {
        val a = assistant ?: return
        val query = search.text.toString()
        val mine = ++generation
        Thread {
            val found = if (query.isBlank()) a.store.recent(300) else a.store.search(query).asReversed()
            runOnUiThread {
                if (isDestroyed || mine != generation) return@runOnUiThread
                val atEnd = list.lastVisiblePosition >= rows.size - 2
                rows = found
                (list.adapter as BaseAdapter).notifyDataSetChanged()
                if ((scroll || atEnd) && rows.isNotEmpty()) list.setSelection(rows.size - 1)
            }
        }.start()
    }

    private inner class Messages : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = rows[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val m = rows[position]
            val box = convertView as LinearLayout? ?: LinearLayout(this@ChatActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(4))
                addView(text(11f, R.color.kavir_muted))
                addView(text(15f, R.color.kavir_on_bg).apply {
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    setTextIsSelectable(true)
                    maxWidth = resources.displayMetrics.widthPixels * 85 / 100
                })
            }
            val mine = m.source == Source.USER
            box.gravity = if (mine) Gravity.END else Gravity.START
            val who = getString(
                when (m.source) {
                    Source.USER -> R.string.who_you
                    Source.SAVED -> R.string.who_saved
                    Source.MEMORY -> R.string.who_memory
                    Source.LOCAL -> R.string.who_local
                    Source.DEVICE -> R.string.who_device
                    Source.SHARED -> R.string.who_shared
                }
            )
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(m.time))
            (box.getChildAt(0) as TextView).text = "$who · $time"
            (box.getChildAt(1) as TextView).apply {
                text = m.text
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(ContextCompat.getColor(this@ChatActivity, if (mine) R.color.kavir_bubble else R.color.kavir_surface))
                }
            }
            return box
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun weighted() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    private fun text(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        setTextColor(ContextCompat.getColor(this@ChatActivity, color))
    }
}
