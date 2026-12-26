package com.kavir.assistant.commands

/** A follow-up question: the next thing the user says is routed to [handler]. */
class Pending(val handler: (String) -> Response)

/** What the assistant says, plus an optional follow-up dialog. */
data class Response(
    val speech: String,
    val pending: Pending? = null,
    /** No phone command understood this: it can be answered by Gemini or from memory. */
    val unmatched: Boolean = false,
    /** Small talk matched by a single word; a long sentence is probably a real question. */
    val soft: Boolean = false
)
