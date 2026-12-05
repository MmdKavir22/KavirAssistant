package com.kavir.assistant.commands

/** A follow-up question: the next thing the user says is routed to [handler]. */
class Pending(val handler: (String) -> Response)

/** What the assistant says, plus an optional follow-up dialog. */
data class Response(val speech: String, val pending: Pending? = null)
