package com.kavir.assistant.commands

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.kavir.assistant.KavirAccessibilityService
import com.kavir.assistant.Loc
import com.kavir.assistant.NotesStore

/** SMS, reminders, navigation, music, sound modes, camera, screenshot and voice notes. */
class ExtraCommands(
    private val ctx: Context,
    private val sys: SystemActions,
    private val contacts: ContactResolver,
    private val calls: CallHandler,
    private val shortcutFor: (String) -> Triple<String, String, String>?
) {
    fun handle(t: String, loc: Loc): Response? {
        val p = " $t "
        val words = t.split(" ")
        fun any(vararg k: String) = k.any { p.contains(" $it ") }

        // ---- screenshot / camera ----
        if (any("screenshot", "screen shot", "اسکرین شات", "اسکرینشات", "عکس از صفحه")) return screenshot(loc)
        if (any("record video", "record a video", "video camera", "فیلم بگیر", "ضبط ویدیو")) return camera(true, loc)
        if (any("take a photo", "take a picture", "take photo", "take picture", "selfie", "open camera", "camera", "دوربین", "عکس بگیر", "عکس بگیرید")) {
            return camera(false, loc)
        }

        // ---- notes ----
        if (any("read my notes", "read notes", "read my note", "read my last note", "last note", "my notes") ||
            (any("یادداشت") && any("بخوان", "بخون"))
        ) return readNotes(loc)
        if (any("delete notes", "clear notes", "delete my notes", "clear my notes", "delete all notes") ||
            (any("یادداشت") && any("پاک", "حذف"))
        ) return clearNotes(loc)
        noteText(t, loc)?.let { return it }

        // ---- reminders / navigation ----
        reminder(t, loc)?.let { return it }
        navigation(t, loc)?.let { return it }

        // ---- music ----
        val musicWord = any("music", "song", "songs", "track", "موزیک", "آهنگ", "موسیقی")
        val short = words.size <= 2
        val key: Int? = when {
            (musicWord || short) && any("pause", "مکث") -> KeyEvent.KEYCODE_MEDIA_PAUSE
            (musicWord || short) && any("resume", "continue") -> KeyEvent.KEYCODE_MEDIA_PLAY
            musicWord && any("next", "skip", "بعدی") -> KeyEvent.KEYCODE_MEDIA_NEXT
            musicWord && any("previous", "back", "last", "قبلی") -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            musicWord && any("stop", "توقف") -> KeyEvent.KEYCODE_MEDIA_STOP
            musicWord && any("play", "start", "پخش") -> KeyEvent.KEYCODE_MEDIA_PLAY
            else -> null
        }
        if (key != null) {
            sys.mediaKey(key)
            return Response(loc.t("Okay.", "باشه."))
        }

        // ---- sound modes ----
        if (any("do not disturb", "dnd", "مزاحم نشوید", "مزاحم نشید")) {
            val on = !any("off", "خاموش")
            if (sys.setDnd(on)) {
                return Response(if (on) loc.t("Do not disturb is on.", "حالت مزاحم نشوید روشن شد.") else loc.t("Do not disturb is off.", "حالت مزاحم نشوید خاموش شد."))
            }
            return needPolicyAccess(loc)
        }
        if (any("silent", "silence", "بی صدا", "سکوت")) return ringer(AudioManager.RINGER_MODE_SILENT, loc.t("Silent", "بی‌صدا"), loc)
        if (any("vibrate", "vibration", "لرزش", "ویبره")) return ringer(AudioManager.RINGER_MODE_VIBRATE, loc.t("Vibrate", "لرزش"), loc)
        if (any("normal mode", "ring mode", "ringer on", "sound on", "حالت عادی")) return ringer(AudioManager.RINGER_MODE_NORMAL, loc.t("Normal", "عادی"), loc)

        // ---- SMS ----
        return sms(t, words, loc)
    }

    // ---------- screenshot / camera ----------

    private fun screenshot(loc: Loc): Response {
        val svc = KavirAccessibilityService.instance
        if (svc == null) {
            ActivityLauncher.launch(ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), loc.t("Accessibility", "دسترسی‌پذیری"))
            return Response(
                loc.t(
                    "Screenshots need the Kavir accessibility service. Turn it on in the settings page.",
                    "برای اسکرین‌شات باید سرویس دسترسی‌پذیری کویر روشن باشد. آن را در صفحه تنظیمات روشن کنید."
                )
            )
        }
        val ok = Build.VERSION.SDK_INT >= 28 && svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
        return Response(if (ok) loc.t("Screenshot taken.", "اسکرین‌شات گرفته شد.") else loc.t("I couldn't take a screenshot.", "نتوانستم اسکرین‌شات بگیرم."))
    }

    private fun camera(video: Boolean, loc: Loc): Response {
        val intent = Intent(if (video) MediaStore.INTENT_ACTION_VIDEO_CAMERA else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        val fallback = Intent(if (video) MediaStore.ACTION_VIDEO_CAPTURE else MediaStore.ACTION_IMAGE_CAPTURE)
        val direct = ActivityLauncher.launch(ctx, intent, loc.t("Camera", "دوربین"), fallback)
        return Response(
            if (direct) loc.t("Opening the camera. Press the shutter yourself, Android does not let me do it.", "دوربین را باز می‌کنم. دکمه عکس را خودتان بزنید، اندروید اجازه نمی‌دهد من بزنم.")
            else loc.t("Tap the notification to open the camera.", "برای باز کردن دوربین روی اعلان بزنید.")
        )
    }

    // ---------- notes ----------

    private fun saveNote(text: String, loc: Loc): Response {
        if (text.isBlank()) return Response(loc.t("I didn't catch the note.", "یادداشت را متوجه نشدم."))
        NotesStore.add(ctx, text)
        return Response(loc.t("Saved your note.", "یادداشت ذخیره شد."))
    }

    private fun askNote(loc: Loc) =
        Response(loc.t("What should I write?", "چه چیزی بنویسم؟"), Pending { ans -> saveNote(ans, loc) })

    private fun noteText(t: String, loc: Loc): Response? {
        val tokens = t.split(" ")
        if (tokens.contains("یادداشت") && tokens.contains("کن")) {
            val drop = setOf("یادداشت", "کن", "کنید", "لطفا", "این", "رو", "را")
            val text = tokens.filter { it !in drop }.joinToString(" ")
            return if (text.isBlank()) askNote(loc) else saveNote(text, loc)
        }
        for (trig in listOf("take a note", "make a note", "add a note", "write down", "note that", "note")) {
            if (t == trig || t.startsWith("$trig ")) {
                val text = t.removePrefix(trig).trim().removePrefix("that ").trim()
                return if (text.isBlank()) askNote(loc) else saveNote(text, loc)
            }
        }
        return null
    }

    private fun readNotes(loc: Loc): Response {
        val notes = NotesStore.all(ctx).takeLast(3)
        if (notes.isEmpty()) return Response(loc.t("You have no notes.", "یادداشتی ندارید."))
        val text = notes.joinToString(". ") { it.substringAfter('\t') }
        return Response(loc.t("Your last notes. $text", "آخرین یادداشت‌ها. $text"))
    }

    private fun clearNotes(loc: Loc): Response =
        Response(loc.t("Delete all notes? Say yes.", "همه یادداشت‌ها پاک شود؟ بگویید بله."), Pending { ans ->
            if (Choice.isYes(ans)) {
                NotesStore.clear(ctx)
                Response(loc.t("Notes deleted.", "یادداشت‌ها پاک شد."))
            } else {
                Response(loc.t("Okay, cancelled.", "باشه، لغو شد."))
            }
        })

    // ---------- reminders ----------

    private fun reminder(t: String, loc: Loc): Response? {
        val padded = " $t "
        if (padded.contains(" یادم بنداز ") || padded.contains(" یادآوری ") || padded.contains(" یادم باشه ")) return faReminder(t, loc)
        val prefix = listOf("remind me", "set a reminder", "set reminder", "reminder")
            .firstOrNull { t == it || t.startsWith("$it ") } ?: return null
        val body = t.removePrefix(prefix).trim()
        val m1 = Regex("^to (.+?) ((?:at|in|on) .+)$").find(body)
        val m2 = Regex("^((?:at|in) .+?) to (.+)$").find(body)
        return when {
            m1 != null -> setReminder(m1.groupValues[1], m1.groupValues[2], loc)
            m2 != null -> setReminder(m2.groupValues[2], m2.groupValues[1], loc)
            else -> Response(
                loc.t(
                    "Say it like: remind me to call mom at five, or remind me in ten minutes to cook.",
                    "اینطور بگویید: remind me to call mom at five"
                )
            )
        }
    }

    private fun faReminder(t: String, loc: Loc): Response {
        val tokens = t.split(" ")
        val skip = HashSet<Int>()
        for (n in Numbers.find(tokens)) for (i in n.start..n.end) skip.add(i)
        val stop = setOf("یادم", "بنداز", "یادآوری", "باشه", "ساعت", "دقیقه", "ثانیه", "دیگه", "بعد", "که", "و", "نیم", "ربع", "لطفا")
        val msg = tokens.filterIndexed { i, w -> i !in skip && w !in stop }.joinToString(" ")
        val duration = tokens.any { it == "دقیقه" || it == "ثانیه" } ||
            (tokens.contains("ساعت") && (tokens.contains("دیگه") || tokens.contains("بعد")))
        return setReminder(msg.ifBlank { "یادآوری" }, (if (duration) "in " else "at ") + t, loc)
    }

    private fun setReminder(msg: String, timePart: String, loc: Loc): Response {
        val label = msg.trim()
        val label2 = loc.t("Reminder", "یادآوری")
        if (timePart.startsWith("in ")) {
            val sec = TimeParser.parseDurationSeconds(timePart)
                ?: return Response(loc.t("I didn't get when.", "زمان را متوجه نشدم."))
            val direct = ActivityLauncher.launch(ctx, sys.timerIntent(sec, label), label2)
            return Response(
                if (direct) loc.t("Reminder set: $label.", "یادآوری ثبت شد: $label.")
                else loc.t("Tap the notification to set the reminder.", "برای ثبت یادآوری روی اعلان بزنید.")
            )
        }
        val hm = TimeParser.parseClock(timePart) ?: return Response(loc.t("I didn't get the time.", "ساعت را متوجه نشدم."))
        val direct = ActivityLauncher.launch(ctx, sys.alarmIntent(hm.hour, hm.minute, label), label2)
        val clock = "%d:%02d".format(hm.hour, hm.minute)
        return Response(
            if (direct) loc.t("Reminder set for $clock: $label.", "یادآوری برای $clock ثبت شد: $label.")
            else loc.t("Tap the notification to set the reminder.", "برای ثبت یادآوری روی اعلان بزنید.")
        )
    }

    // ---------- navigation ----------

    private fun navigation(t: String, loc: Loc): Response? {
        var dest = Regex("^(?:navigate|directions|route|drive|take me|guide me|get me)(?: me)? (?:to )?(.+)$")
            .find(t)?.groupValues?.get(1)
        if (dest == null && (" $t ").let { it.contains(" مسیریابی ") || it.contains(" مسیر ") }) {
            val drop = setOf("مسیریابی", "مسیر", "به", "تا", "بزن", "کن", "لطفا", "برو", "من", "را", "رو", "یاب")
            dest = t.split(" ").filter { it !in drop }.joinToString(" ")
        }
        val d = dest?.trim() ?: return null
        if (d.isEmpty()) return null
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(d)))
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(d)))
        val direct = ActivityLauncher.launch(ctx, nav, loc.t("Navigation", "مسیریابی"), geo)
        return Response(
            if (direct) loc.t("Starting navigation to $d.", "مسیریابی به $d شروع شد.")
            else loc.t("Tap the notification to start navigation.", "برای شروع مسیریابی روی اعلان بزنید.")
        )
    }

    // ---------- sound modes ----------

    private fun needPolicyAccess(loc: Loc): Response {
        ActivityLauncher.launch(
            ctx, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), loc.t("Do not disturb access", "دسترسی مزاحم نشوید")
        )
        return Response(
            loc.t(
                "I need Do Not Disturb access for that. Allow Kavir in the settings page.",
                "برای این کار به دسترسی «مزاحم نشوید» نیاز دارم. در صفحه تنظیمات کویر را فعال کنید."
            )
        )
    }

    private fun ringer(mode: Int, label: String, loc: Loc): Response {
        if (sys.setRinger(mode)) return Response(loc.t("$label mode on.", "حالت $label فعال شد."))
        return needPolicyAccess(loc)
    }

    // ---------- SMS ----------

    private fun sms(t: String, words: List<String>, loc: Loc): Response? {
        val padded = " $t "
        var name: String
        var body: String
        if (padded.contains(" پیام ") || padded.contains(" پیامک ")) {
            val fill = setOf("پیام", "پیامک", "بده", "بفرست", "بفرستید", "به", "یه", "یک", "برای", "ارسال", "کن", "لطفا", "اس", "ام")
            val che = words.indexOf("که")
            val nameWords = if (che >= 0) words.take(che) else words
            name = nameWords.filter { it !in fill }.joinToString(" ")
            body = if (che >= 0) words.drop(che + 1).joinToString(" ") else ""
        } else {
            val verbs = setOf("text", "message", "sms", "send", "write")
            if (words[0] !in verbs) return null
            val kinds = setOf("text", "message", "sms")
            if ((words[0] == "send" || words[0] == "write") && words.drop(1).take(3).none { it in kinds }) return null
            val fill = setOf("a", "an", "text", "message", "sms", "to", "the")
            var i = 1
            while (i < words.size && words[i] in fill) i++
            val rest = words.drop(i)
            val sep = rest.indexOfFirst { it in setOf("saying", "says", "say", "that", "colon") }
            if (sep >= 0) {
                name = rest.take(sep).joinToString(" ")
                body = rest.drop(sep + 1).dropWhile { it == "that" }.joinToString(" ")
            } else {
                // No separator word: find the longest start of the sentence that is a known contact.
                name = rest.take(1).joinToString(" ")
                body = rest.drop(1).joinToString(" ")
                for (k in rest.size downTo 1) {
                    val cand = rest.take(k).joinToString(" ")
                    val known = shortcutFor(cand) != null ||
                        (contacts.hasPermission() && (contacts.match(cand).firstOrNull()?.score ?: 0.0) >= 0.85)
                    if (known) {
                        name = cand
                        body = rest.drop(k).joinToString(" ")
                        break
                    }
                }
            }
        }
        name = name.trim()
        body = body.trim()
        if (name.isEmpty()) {
            return Response(loc.t("Who should I message?", "برای چه کسی پیام بفرستم؟"), Pending { ans -> startSms(ans, body, loc) })
        }
        return startSms(name, body, loc)
    }

    private fun startSms(name: String, body: String, loc: Loc): Response {
        val sc = shortcutFor(name)
        if (sc != null) return compose(PhoneEntry(0, sc.second, sc.third, ""), body, loc)
        return calls.start(name, loc) { entry, l -> compose(entry, body, l) }
    }

    private fun compose(e: PhoneEntry, body: String, loc: Loc): Response {
        if (body.isBlank()) {
            return Response(loc.t("What should the message say?", "پیام چه بگوید؟"), Pending { ans -> confirmSms(e, ans, loc) })
        }
        return confirmSms(e, body, loc)
    }

    private fun confirmSms(e: PhoneEntry, body: String, loc: Loc): Response =
        Response(
            loc.t("Send to ${e.name}: $body. Say yes to send.", "ارسال به ${e.name}: $body. برای ارسال بگویید بله."),
            Pending { ans ->
                if (Choice.isYes(ans)) sendSms(e, body, loc) else Response(loc.t("Okay, not sent.", "باشه، ارسال نشد."))
            }
        )

    private fun sendSms(e: PhoneEntry, body: String, loc: Loc): Response {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            try {
                @Suppress("DEPRECATION")
                val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
                sm.sendMultipartTextMessage(e.number, null, sm.divideMessage(body), null, null)
                return Response(loc.t("Message sent to ${e.name}.", "پیام برای ${e.name} ارسال شد."))
            } catch (_: Exception) {
                // fall through to the messaging app
            }
        }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(e.number))).putExtra("sms_body", body)
        val direct = ActivityLauncher.launch(ctx, intent, loc.t("Messages", "پیام‌ها"))
        return Response(
            if (direct) loc.t("I opened the messages app. Press send.", "برنامه پیام را باز کردم. ارسال را بزنید.")
            else loc.t("Tap the notification to finish the message.", "برای تکمیل پیام روی اعلان بزنید.")
        )
    }
}
