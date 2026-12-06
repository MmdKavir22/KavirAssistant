package com.kavir.assistant.commands

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.kavir.assistant.Loc
import com.kavir.assistant.Text

data class PhoneEntry(val contactId: Long, val name: String, val number: String, val type: String)
data class ContactMatch(val contactId: Long, val name: String, val score: Double, val numbers: List<PhoneEntry>)

class ContactResolver(private val ctx: Context) {
    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun load(): List<PhoneEntry> {
        val out = ArrayList<PhoneEntry>()
        val seen = HashSet<String>()
        val proj = arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL)
        ctx.contentResolver.query(Phone.CONTENT_URI, proj, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                val num = c.getString(2) ?: continue
                val digits = num.filter { it.isDigit() }
                if (!seen.add("$id:$digits")) continue
                val label = Phone.getTypeLabel(ctx.resources, c.getInt(3), c.getString(4)).toString()
                out.add(PhoneEntry(id, name, num, label))
            }
        }
        return out
    }

    /** Distinct contacts matching [query], best first. Exact = 1.0, all-words = 0.9, fuzzy <= 0.85. */
    fun match(query: String): List<ContactMatch> {
        val q = Text.normalize(query)
        if (q.isEmpty()) return emptyList()
        val qTokens = q.split(" ")
        val res = ArrayList<ContactMatch>()
        for ((id, list) in load().groupBy { it.contactId }) {
            val n = Text.normalize(list[0].name)
            val nTokens = n.split(" ")
            val score = when {
                n == q -> 1.0
                qTokens.all { it in nTokens } -> 0.9
                else -> {
                    val sim = maxOf(Text.similarity(n, q), (nTokens.maxOfOrNull { Text.similarity(it, q) } ?: 0.0) * 0.9)
                    if (sim >= 0.72) sim * 0.85 else 0.0
                }
            }
            if (score > 0) res.add(ContactMatch(id, list[0].name, score, list))
        }
        return res.sortedByDescending { it.score }
    }
}

/** Contact flow: never acts on a guessed contact silently. Asks when ambiguous or not an exact match. */
class CallHandler(private val ctx: Context, private val resolver: ContactResolver) {

    /** [action] runs once a contact and number are chosen; the default places a call. */
    fun start(query: String, loc: Loc, action: ((PhoneEntry, Loc) -> Response)? = null): Response {
        val act: (PhoneEntry, Loc) -> Response = action ?: { e, l -> dial(e, l) }
        if (!resolver.hasPermission()) {
            return Response(
                loc.t(
                    "I need permission to read your contacts. Please allow it in the app.",
                    "برای پیدا کردن مخاطب به اجازه دسترسی به مخاطب‌ها نیاز دارم. لطفاً در برنامه اجازه بدهید."
                )
            )
        }
        val matches = resolver.match(query)
        if (matches.isEmpty()) {
            return Response(loc.t("I couldn't find $query in your contacts.", "$query را در مخاطب‌ها پیدا نکردم."))
        }
        val best = matches[0].score
        val top = matches.filter { it.score >= best - 0.02 }.take(4)
        if (top.size > 1) return chooseContact(top, loc, 0, act)
        val m = top[0]
        if (m.numbers.size > 1) return chooseNumber(m, loc, 0, act)
        return if (m.score >= 0.999) act(m.numbers[0], loc) else confirm(m, loc, act)
    }

    private fun ordinal(i: Int, loc: Loc): String =
        listOf(loc.t("first", "اول"), loc.t("second", "دوم"), loc.t("third", "سوم"), loc.t("fourth", "چهارم"))[i]

    private fun chooseContact(top: List<ContactMatch>, loc: Loc, attempt: Int, act: (PhoneEntry, Loc) -> Response): Response {
        val list = top.withIndex().joinToString(". ") { (i, m) -> "${ordinal(i, loc)}, ${m.name}" }
        val prompt = if (attempt == 0) {
            loc.t("I found several contacts. $list. Which one?", "چند مخاطب پیدا کردم. $list. کدام؟")
        } else {
            loc.t("Sorry, which one? $list.", "متأسفم، کدام؟ $list.")
        }
        return Response(prompt, Pending { ans ->
            val idx = Choice.pick(ans, top.map { it.name })
            when {
                idx != null -> {
                    val m = top[idx]
                    if (m.numbers.size > 1) chooseNumber(m, loc, 0, act) else act(m.numbers[0], loc)
                }
                attempt < 1 -> chooseContact(top, loc, attempt + 1, act)
                else -> Response(loc.t("Okay, cancelled.", "باشه، لغو شد."))
            }
        })
    }

    private fun chooseNumber(m: ContactMatch, loc: Loc, attempt: Int, act: (PhoneEntry, Loc) -> Response): Response {
        val labels = m.numbers.map { it.type }
        val list = m.numbers.withIndex().joinToString(". ") { (i, e) -> "${ordinal(i.coerceAtMost(3), loc)}, ${e.type}" }
        val prompt = if (attempt == 0) {
            loc.t("${m.name} has several numbers. $list. Which one?", "${m.name} چند شماره دارد. $list. کدام؟")
        } else {
            loc.t("Sorry, which number? $list.", "متأسفم، کدام شماره؟ $list.")
        }
        return Response(prompt, Pending { ans ->
            val idx = Choice.pick(ans, labels)
            when {
                idx != null -> act(m.numbers[idx], loc)
                attempt < 1 -> chooseNumber(m, loc, attempt + 1, act)
                else -> Response(loc.t("Okay, cancelled.", "باشه، لغو شد."))
            }
        })
    }

    private fun confirm(m: ContactMatch, loc: Loc, act: (PhoneEntry, Loc) -> Response): Response =
        Response(loc.t("Did you mean ${m.name}?", "منظورتان ${m.name} بود؟"), Pending { ans ->
            if (Choice.isYes(ans)) act(m.numbers[0], loc) else Response(loc.t("Okay, cancelled.", "باشه، لغو شد."))
        })

    fun dial(e: PhoneEntry, loc: Loc): Response {
        val uri = Uri.fromParts("tel", e.number, null)
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            try {
                val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                tm.placeCall(uri, Bundle())
                return Response(loc.t("Calling ${e.name}.", "در حال تماس با ${e.name}."))
            } catch (_: Exception) {
                // fall through to the dialer
            }
        }
        val direct = ActivityLauncher.launch(ctx, Intent(Intent.ACTION_DIAL, uri), loc.t("Dialer", "شماره‌گیر"))
        return Response(
            if (direct) loc.t("I opened the dialer for ${e.name}. Press call to confirm.", "شماره‌گیر را برای ${e.name} باز کردم. برای تماس دکمه تماس را بزنید.")
            else loc.t("Tap the notification to dial ${e.name}.", "برای شماره‌گیری ${e.name} روی اعلان بزنید.")
        )
    }
}
