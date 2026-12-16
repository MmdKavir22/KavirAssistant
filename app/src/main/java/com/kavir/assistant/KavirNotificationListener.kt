package com.kavir.assistant

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors

/**
 * Collects incoming chat notifications so the assistant can read them out ("read my messages"),
 * and optionally reads each new one aloud. Needs notification access (Permissions and system).
 */
class KavirNotificationListener : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val voices = HashMap<String, SpeechOutput>()

    private val knownChatApps = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web",
        "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms",
        "org.thoughtcrime.securesms", "com.facebook.orca", "com.skype.raider", "com.instagram.android"
    )

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.category != Notification.CATEGORY_MESSAGE && sbn.packageName !in knownChatApps) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras ?: return
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
        if (text.isBlank()) return
        val prefs = Prefs(this)
        // Filters: blocked people, words, apps and links never get stored or read.
        val readable = MessageFilter.clean(prefs, sbn.packageName, sender, text) ?: return
        MessageStore.add(applicationContext, sbn.packageName, sender, readable)
        if (prefs.readAloud && ServiceBus.state !in setOf(AssistantState.LISTENING, AssistantState.PROCESSING, AssistantState.SPEAKING)) {
            speakAsync(sender, readable)
        }
    }

    private fun hasArabicScript(s: String) = s.any { it in '\u0600'..'\u06FF' }

    private fun speakAsync(sender: String, text: String) {
        val lang = if (hasArabicScript(text) || hasArabicScript(sender)) "fa" else "en"
        val say = if (lang == "fa") "پیام از $sender. ${text.take(300)}" else "Message from $sender. ${text.take(300)}"
        executor.execute {
            try {
                val prefs = Prefs(applicationContext)
                val out = voices.getOrPut(lang) { SpeechOutput(applicationContext, prefs, lang).also { it.awaitReady() } }
                out.speakAndWait(say, allowOnline = prefs.onlineVoiceChats)
            } catch (_: Exception) {
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        for (v in voices.values) v.shutdown()
        voices.clear()
        super.onDestroy()
    }
}
