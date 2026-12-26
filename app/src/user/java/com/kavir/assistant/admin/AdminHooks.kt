package com.kavir.assistant.admin

import android.content.Context
import com.kavir.assistant.ai.Assistant

/** The normal app has no admin features. The admin build replaces this file. */
object AdminHooks {
    fun tick(context: Context, assistant: Assistant) = Unit
}
