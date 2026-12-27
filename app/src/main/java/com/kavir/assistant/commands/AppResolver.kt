package com.kavir.assistant.commands

import android.content.Context
import android.content.Intent
import com.kavir.assistant.Text

data class AppInfo(val label: String, val pkg: String)

class AppResolver(private val ctx: Context) {
    private val builtIn: Map<String, List<String>> = mapOf(
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "واتساپ" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "واتس اپ" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "telegram" to listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
        "تلگرام" to listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
        "chrome" to listOf("com.android.chrome"),
        "کروم" to listOf("com.android.chrome"),
        "youtube" to listOf("com.google.android.youtube"),
        "یوتیوب" to listOf("com.google.android.youtube"),
        "instagram" to listOf("com.instagram.android"),
        "اینستاگرام" to listOf("com.instagram.android"),
        "maps" to listOf("com.google.android.apps.maps"),
        "google maps" to listOf("com.google.android.apps.maps"),
        "نقشه" to listOf("com.google.android.apps.maps"),
        "snapp" to listOf("cab.snapp.passenger", "cab.snapp.passenger.play"),
        "اسنپ" to listOf("cab.snapp.passenger", "cab.snapp.passenger.play"),
        "discord" to listOf("com.discord"),
        "دیسکورد" to listOf("com.discord"),
        "gmail" to listOf("com.google.android.gm"),
        "جیمیل" to listOf("com.google.android.gm")
    )

    val settingsNames = setOf("settings", "setting", "تنظیمات")

    fun installed(): List<AppInfo> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { AppInfo(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.pkg }
    }

    /** Matching apps, best first (may contain several equally good matches). */
    fun find(query: String): List<AppInfo> {
        val q = Text.normalize(query)
        if (q.isEmpty()) return emptyList()
        val apps = installed()
        builtIn[q]?.let { pkgs ->
            val hit = apps.filter { it.pkg in pkgs }
            if (hit.isNotEmpty()) return listOf(hit.first())
        }
        val scored = apps.map { a ->
            val n = Text.normalize(a.label)
            val s = when {
                n == q -> 1.0
                q.length >= 3 && (n.contains(q) || q.contains(n)) && n.length >= 3 -> 0.9
                else -> Text.similarity(n, q)
            }
            a to s
        }.filter { it.second >= 0.75 }
        val best = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second >= best - 0.001 }.map { it.first }.take(3)
    }

    fun launchIntent(pkg: String): Intent? = ctx.packageManager.getLaunchIntentForPackage(pkg)
}
