package com.kavir.assistant.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.icu.text.DateFormat
import android.icu.util.ULocale
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.kavir.assistant.Changelog
import com.kavir.assistant.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The cards that show release notes, shared by the update and history screens. */
object ReleaseCards {
    fun lang(ctx: Context) = if (ctx.resources.configuration.locales[0].language == "fa") "fa" else "en"

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    /** "2026-12-27T17:00:00Z" as a readable date; the Persian calendar for Persian. */
    fun date(ctx: Context, iso: String): String {
        val parsed: Date = try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(iso) ?: return iso
        } catch (_: Exception) {
            return iso
        }
        val locale = if (lang(ctx) == "fa") ULocale("fa_IR@calendar=persian") else ULocale.US
        return DateFormat.getDateInstance(DateFormat.LONG, locale).format(parsed)
    }

    fun text(ctx: Context, value: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = value
        textSize = size
        setTextColor(ContextCompat.getColor(ctx, color))
        setLineSpacing(0f, 1.15f)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    fun wide(ctx: Context, top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(ctx, top) }

    private fun card(ctx: Context, glow: Int) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR, intArrayOf(0xF2171A29.toInt(), 0xF20E1019.toInt())
        ).apply {
            cornerRadius = dp(ctx, 16).toFloat()
            setStroke(dp(ctx, 1), (glow and 0x00FFFFFF) or 0x80000000.toInt())
        }
    }

    /** A row with an emoji in a soft glowing circle, then the title. */
    private fun heading(ctx: Context, emoji: String, title: String, glow: Int) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val icon = TextView(ctx).apply {
            text = emoji
            textSize = 17f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(ctx, 19).toFloat()
                colors = intArrayOf((glow and 0x00FFFFFF) or 0x80000000.toInt(), glow and 0x00FFFFFF)
            }
        }
        addView(icon, LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38)))
        addView(
            text(ctx, title, 15f, R.color.kavir_on_bg, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(ctx, 8) }
        )
    }

    /** One version: a header card and one card for each kind of change. */
    fun release(ctx: Context, entry: Changelog.Entry): View {
        val lang = lang(ctx)
        val purple = ContextCompat.getColor(ctx, R.color.kavir_primary)
        val cyan = ContextCompat.getColor(ctx, R.color.kavir_accent)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val head = card(ctx, purple)
        head.addView(heading(ctx, "🚀", ctx.getString(R.string.notes_version, entry.version), purple))
        head.addView(text(ctx, "📅 " + ctx.getString(R.string.notes_released, date(ctx, entry.date)), 12f, R.color.kavir_accent), wide(ctx, 4))
        if (entry.summaryFor(lang).isNotBlank()) {
            head.addView(text(ctx, entry.summaryFor(lang), 13f, R.color.kavir_muted), wide(ctx, 6))
        }
        box.addView(head, wide(ctx, 0))

        val styles = mapOf(
            "new" to Triple("✨", R.string.notes_new, purple),
            "improved" to Triple("⚡", R.string.notes_improved, cyan),
            "fixed" to Triple("🐛", R.string.notes_fixed, 0xFF4DFFA6.toInt()),
            "ui" to Triple("🎨", R.string.notes_ui, 0xFFFF6BD6.toInt()),
            "removed" to Triple("🗑️", R.string.notes_removed, ContextCompat.getColor(ctx, R.color.kavir_muted)),
        )
        for (name in Changelog.SECTIONS) {
            val items = entry.items(name, lang)
            if (items.isEmpty()) continue
            val (emoji, title, glow) = styles.getValue(name)
            val section = card(ctx, glow)
            section.addView(heading(ctx, emoji, ctx.getString(title), glow))
            for (item in items) section.addView(text(ctx, "•  $item", 13f, R.color.kavir_on_bg), wide(ctx, 5))
            box.addView(section, wide(ctx, 8))
        }
        return box
    }

    /** Cards slide up and fade in, one after another. */
    fun appear(views: ViewGroup) {
        for (i in 0 until views.childCount) {
            val v = views.getChildAt(i)
            v.alpha = 0f
            v.translationY = dp(views.context, 18).toFloat()
            v.animate().alpha(1f).translationY(0f)
                .setStartDelay(minOf(i, 6) * 60L).setDuration(260)
                .setInterpolator(DecelerateInterpolator()).start()
        }
    }
}
