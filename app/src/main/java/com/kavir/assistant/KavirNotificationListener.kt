package com.kavir.assistant

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors

/**
 * Collects incoming chat notifications so the assistant can read them out ("read my messages"),
 * and announces each new one (see MessagePolicy). Needs notification access (Permissions and system).
 */
class KavirNotificationListener : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val voices = HashMap<String, SpeechOutput>()
    private val spoken = HashMap<String, Long>()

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
        if (!prefs.announceMessages || System.currentTimeMillis() < prefs.announceSnoozeUntil) return
        if (ServiceBus.state in setOf(AssistantState.LISTENING, AssistantState.PROCESSING, AssistantState.SPEAKING)) return
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) {
            ""
        }
        val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val name = (if (group) extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString() else null) ?: sender
        val approved = MessagePolicy.isApproved(MessagePolicy.parse(prefs.approvedReaders), sbn.packageName, name)
        val lang = prefs.speakLang()
        val say = MessagePolicy.announcement(lang == "fa", name, readable, label, group, approved, prefs.readAloud)
        // A notification is posted again when it updates: do not repeat the same sentence.
        val now = System.currentTimeMillis()
        val key = sbn.packageName + "|" + name + "|" + readable
        if (now - (spoken[key] ?: 0L) < 60_000L) return
        if (spoken.size > 100) spoken.clear()
        spoken[key] = now
        speakAsync(lang, say)
    }

    private fun speakAsync(lang: String, say: String) {
        executor.execute {
            try {
                val prefs = Prefs(applicationContext)
                val out = voices.getOrPut(lang) { SpeechOutput(applicationContext, prefs, lang).also { it.awaitReady() } }
                out.speakAndWait(say)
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
