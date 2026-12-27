package com.kavir.assistant.ai

import com.kavir.assistant.Loc
import com.kavir.assistant.Text
import com.kavir.assistant.commands.Pending
import com.kavir.assistant.commands.Response
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What to say or show, and where it came from. */
class Answer(
    val text: String, val source: Source, val pending: Pending? = null,
    /** Neither a command, chat nor anything in memory: probably not meant for the assistant. */
    val unmatched: Boolean = false
)

/**
 * One path for spoken and typed input: save it, let the command engine act, and only for things
 * that are not phone commands answer from the memory. Everything happens on the phone.
 */
class ChatEngine(
    private val store: ChatStore,
    private val lang: () -> String,
    private val shared: (String) -> Knowledge.Entry? = { null }
) {
    /**
     * [device] is the offline command engine. [inDialog] is true when the input answers a
     * follow-up question such as "What should the message say?".
     */
    fun converse(input: String, inDialog: Boolean, device: (String) -> Response): Answer {
        val user = store.add("user", Source.USER, input) // saved before anything can fail
        val r = device(input)
        if (!inDialog) {
            // "remember that ..." also saves a note; keep it as something known about the user.
            val fact = Facts.extract(input)
            if (fact != null && (r.unmatched || fact.key.startsWith("remember "))) store.saveFact(fact)
        }
        val (text, source) = if (r.unmatched) fromMemory(user, input, r.speech) else r.speech to Source.DEVICE
        store.add("assistant", source, text, replyTo = user.uid)
        return Answer(text, source, r.pending, r.unmatched && source == Source.DEVICE)
    }

    /** No language model runs on the phone: this repeats what was saved, and says so. */
    private fun fromMemory(user: Msg, question: String, otherwise: String): Pair<String, Source> {
        val l = lang()
        val loc = Loc(l)
        if (Facts.extract(question) != null) return loc.t("I saved that on the phone.", "در گوشی ذخیره کردم.") to Source.LOCAL
        aboutMe(question)?.let { return loc.t("From memory, you told me: $it", "از حافظه، خودتان گفتید: $it") to Source.MEMORY }
        val hit = store.recall(question, limit = 1, exclude = setOf(user.id)).firstOrNull()
        if (hit != null) {
            val day = SimpleDateFormat("MMM d", Locale.forLanguageTag(l)).format(Date(hit.answer.time))
            val same = Terms.of(hit.question.text) == Terms.of(question)
            val about = if (same) "" else loc.t(" to \"${hit.question.text}\"", " به «${hit.question.text}»")
            return loc.t(
                "From memory, an answer saved $day$about: ${hit.answer.text}",
                "از حافظه، پاسخی که $day ذخیره شده$about: ${hit.answer.text}"
            ) to Source.MEMORY
        }
        shared(question)?.let {
            return loc.t("From the shared knowledge file, about \"${it.question}\": ${it.answer}", "از دانش مشترک، دربارهٔ «${it.question}»: ${it.answer}") to Source.SHARED
        }
        return otherwise to Source.DEVICE
    }

    private fun aboutMe(question: String): String? {
        val t = " ${Text.normalize(question)} "
        val asks = listOf(" my ", " do i ", " am i ", " من ", " اسمم ").any { t.contains(it) }
        if (!asks) return null
        val wanted = Terms.of(question).toMutableSet()
        if (t.contains(" who am i ")) wanted.add("name")
        if (t.contains(" اسمم ")) wanted.add("اسم")
        if (wanted.isEmpty()) return null
        return store.facts(100).map { it to Terms.of(it).intersect(wanted).size }
            .filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }
}
