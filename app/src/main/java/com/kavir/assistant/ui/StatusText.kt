package com.kavir.assistant.ui

import android.content.Context
import com.kavir.assistant.R
import com.kavir.assistant.ai.Assistant
import com.kavir.assistant.ai.Link

/** The online / offline, Gemini, error and synchronisation indicator. */
object StatusText {
    fun of(ctx: Context, a: Assistant, waiting: Int): String {
        val link = when (a.connection.link()) {
            Link.CONNECTED -> ctx.getString(R.string.link_connected)
            Link.UNTESTED -> ctx.getString(R.string.link_untested)
            Link.FORCED_OFFLINE -> ctx.getString(R.string.link_forced_offline)
            Link.NO_NETWORK -> ctx.getString(R.string.link_no_network)
            Link.NOT_CONFIGURED -> ctx.getString(R.string.link_not_configured)
            Link.ERROR -> ctx.getString(R.string.link_error, a.connection.lastError?.message?.take(160) ?: "")
        }
        val sync = when {
            a.syncing -> "\n" + ctx.getString(R.string.sync_running)
            waiting > 0 -> "\n" + ctx.getString(R.string.sync_waiting, waiting)
            else -> ""
        }
        return link + sync
    }
}
