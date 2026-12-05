package com.kavir.assistant

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

enum class AssistantState { STOPPED, SLEEPING, LISTENING, PROCESSING, SPEAKING, ERROR }

/** Minimal in-process bus between the service and the UI. Listeners are called on the main thread. */
object ServiceBus {
    @Volatile var state: AssistantState = AssistantState.STOPPED
        private set
    @Volatile var detail: String = ""
        private set
    @Volatile var visibleActivities: Int = 0

    val appVisible: Boolean get() = visibleActivities > 0

    private val listeners = CopyOnWriteArraySet<(AssistantState, String) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun add(l: (AssistantState, String) -> Unit) { listeners.add(l) }
    fun remove(l: (AssistantState, String) -> Unit) { listeners.remove(l) }

    fun post(s: AssistantState, d: String = "") {
        state = s
        detail = d
        main.post { for (l in listeners) l(s, d) }
    }
}
