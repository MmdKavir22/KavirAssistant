package com.kavir.assistant

/**
 * Decides what may be said about a new chat message. The default is the sender's name only;
 * the text is read only for people on the approved list. Pure logic, no Android classes.
 */
object MessagePolicy {
    const val ANY_APP = "*"

    /** One approved person: [app] is a package name, or [ANY_APP]. */
    data class Approved(val app: String, val name: String)

    /** Stored as one "package<TAB>name" per line. */
    fun parse(raw: String): List<Approved> = raw.lines().mapNotNull { line ->
        val p = line.split("\t", limit = 2)
        if (p.size == 2 && p[1].isNotBlank()) Approved(p[0], p[1].trim()) else null
    }

    fun write(list: List<Approved>): String = list.distinct().joinToString("\n") { "${it.app}\t${it.name}" }

    /** Exact name match (after normalising), so approving "علی" never opens "علی رضایی" or a group. */
    fun isApproved(list: List<Approved>, app: String, sender: String): Boolean {
        val who = Text.normalize(sender)
        return who.isNotEmpty() && list.any { (it.app == ANY_APP || it.app == app) && Text.normalize(it.name) == who }
    }

    private val summary = Regex("^\\d+ (new messages?|messages?|chats?|پیام( جدید)?)( .*)?$")

    fun isUnknown(sender: String, appLabel: String): Boolean {
        val who = Text.normalize(sender)
        return who.isEmpty() || who == Text.normalize(appLabel) || summary.matches(who)
    }

    /** The sentence to speak. */
    fun announcement(
        fa: Boolean, sender: String, text: String, appLabel: String, group: Boolean,
        approved: Boolean, readContent: Boolean
    ): String {
        if (isUnknown(sender, appLabel)) return if (fa) "یه پیام جدید داری." else "You have a new message."
        val read = approved && readContent && text.isNotBlank()
        return when {
            read && fa -> "${if (group) "تو گروه $sender" else "$sender بهت"} پیام داده و نوشته: ${text.take(300)}"
            read -> "${if (group) "In the group $sender" else sender} wrote: ${text.take(300)}"
            group -> if (fa) "از گروه $sender پیام جدید داری." else "New message in the group $sender."
            else -> if (fa) "از طرف $sender پیام جدید داری." else "New message from $sender."
        }
    }
}
