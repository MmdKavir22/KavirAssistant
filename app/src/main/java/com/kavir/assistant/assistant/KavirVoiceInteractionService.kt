package com.kavir.assistant.assistant

import android.service.voice.VoiceInteractionService
import com.kavir.assistant.AssistantState
import com.kavir.assistant.KavirService
import com.kavir.assistant.Prefs
import com.kavir.assistant.ServiceBus

/**
 * Registers Kavir as a selectable digital assistant. While it is the chosen assistant the system keeps
 * this service bound, so it also tries to bring the listener back if it was stopped by the system.
 * Android may still refuse to start a microphone service from the background; that is harmless.
 */
class KavirVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        if (Prefs(this).serviceEnabled && ServiceBus.state == AssistantState.STOPPED) {
            try {
                KavirService.start(this, KavirService.ACTION_START)
            } catch (_: Exception) {
            }
        }
    }
}
