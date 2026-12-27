package com.kavir.assistant.commands

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.BatteryManager
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.kavir.assistant.KavirAccessibilityService
import com.kavir.assistant.Loc
import com.kavir.assistant.MessageStore
import com.kavir.assistant.NotesStore
import androidx.core.app.NotificationManagerCompat
import com.kavir.assistant.Text
import com.kavir.assistant.TileResult

/** SMS, reminders, maps, music, switches, sound modes, camera, screenshot and voice notes. */
class ExtraCommands(
    private val ctx: Context,
    private val sys: SystemActions,
    private val contacts: ContactResolver,
    private val calls: CallHandler,
    private val shortcutFor: (String) -> Triple<String, String, String>?,
    private val savedContacts: () -> List<Triple<String, String, String>>,
    private val appFor: (String) -> String,
    private val needsConfirm: () -> Boolean,
    private val rulesFor: () -> List<Triple<QuickSwitch, List<String>, List<String>>>
) {
    private val switches = QuickSwitches.builtIn

    fun handle(t: String, loc: Loc): Response? {
        val p = " $t "
        val words = t.split(" ")
        fun any(vararg k: String) = k.any { p.contains(" $it ") }

        // ---- your own phrases for quick settings buttons ----
        for ((sw, onPhrases, offPhrases) in rulesFor()) {
            if (heardPhrase(t, onPhrases)) return flip(sw.labels, sw.settings, true, sw.title, loc)
            if (heardPhrase(t, offPhrases)) return flip(sw.labels, sw.settings, false, sw.title, loc)
        }

        // ---- read chat messages ----
        if (any("read my messages", "read messages", "read my chat", "read my chats", "read new messages", "read my notifications", "read last message", "read my last message") ||
            (any("پیام", "پیام ها", "چت", "چت ها", "پیامک") && any("بخوان", "بخون") && !any("یادداشت"))
        ) return readMessages(any("last message", "read my last message", "آخرین پیام"), loc)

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
        noteText(words, t, loc)?.let { return it }
        utilities(words, p, loc)?.let { return it }

        // ---- reminders / maps ----
        reminder(t, loc)?.let { return it }
        navigation(words, t, loc)?.let { return it }

        // ---- music ----
        music(words, t, loc)?.let { return it }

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

        // ---- Wi-Fi / Bluetooth / data ... on and off ----
        toggle(p, t, loc)?.let { return it }

        // ---- SMS ----
        return sms(t, words, loc)
    }

    // ---------- chat messages ----------

    private fun readMessages(lastOnly: Boolean, loc: Loc): Response {
        if (!NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)) {
            ActivityLauncher.launch(ctx, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), loc.t("Notification access", "دسترسی اعلان‌ها"))
            return Response(
                loc.t(
                    "To read your chats I need notification access. Allow Kavir Assistant in the settings page.",
                    "برای خواندن چت‌ها به دسترسی اعلان‌ها نیاز دارم. در صفحه تنظیمات کویر را فعال کنید."
                )
            )
        }
        val filters = com.kavir.assistant.Prefs(ctx)
        val all = MessageStore.all(ctx).mapNotNull { m ->
            com.kavir.assistant.MessageFilter.clean(filters, m.app, m.sender, m.text)?.let { m.copy(text = it) }
        }
        val list = if (lastOnly) all.takeLast(1) else all.filter { !it.read }.takeLast(5)
        if (list.isEmpty()) return Response(loc.t("You have no new messages.", "پیام جدیدی ندارید."))
        MessageStore.markAllRead(ctx)
        val body = list.joinToString(". ") { "${it.sender}: ${it.text.take(250)}" }
        return Response(
            if (lastOnly) body
            else loc.t("You have ${list.size} new messages. $body", "${list.size} پیام جدید دارید. $body")
        )
    }

    private fun heardPhrase(t: String, phrases: List<String>): Boolean =
        phrases.any { ph ->
            val alt = IntentNormalizer.normalize(ph)
            t == ph || t == alt || " $t ".contains(" $ph ") || Text.similarity(t, ph) >= 0.85
        }

    // ---------- switches (quick settings tiles) ----------

    private fun toggle(p: String, t: String, loc: Loc): Response? {
        fun any(vararg k: String) = k.any { p.contains(" $it ") }
        val off = any("off", "disable", "deactivate", "خاموش", "غیرفعال", "قطع")
        val on = any("on", "enable", "activate", "روشن", "فعال")
        if (on == off) return null // neither or both: leave it to "open settings" commands
        for (sw in switches) {
            if (sw.spoken.any { p.contains(" $it ") }) return flip(sw.labels, sw.settings, !off, sw.labels[0], loc)
        }
        // Any other quick settings button by name: "turn on dark mode"
        val m = Regex("^(?:turn|switch) (?:on|off) (?:the )?(.+)$").find(t) ?: Regex("^(?:turn|switch) (?:the )?(.+) (?:on|off)$").find(t)
        val name = m?.groupValues?.get(1)?.trim() ?: return null
        val skip = setOf("flashlight", "torch", "light", "lights", "volume", "music", "sound", "silent", "vibrate", "speaker", "alarm", "timer")
        if (name.isEmpty() || name.split(" ").any { it in skip }) return null
        return flip(listOf(name), Settings.ACTION_SETTINGS, !off, name, loc)
    }

    private fun flip(labels: List<String>, settings: String, wantOn: Boolean, shown: String, loc: Loc): Response {
        val svc = KavirAccessibilityService.instance
        if (svc == null) {
            ActivityLauncher.launch(ctx, Intent(settings), shown, Intent(Settings.ACTION_SETTINGS))
            return Response(
                loc.t(
                    "To switch $shown by voice I need the Kavir accessibility service. Turn it on under Permissions and system. I opened the settings page for now.",
                    "برای تغییر $shown با صدا به سرویس دسترسی‌پذیری کویر نیاز دارم. آن را در بخش دسترسی‌ها و سیستم روشن کنید. فعلاً صفحه تنظیمات را باز کردم."
                )
            )
        }
        return when (svc.setTile(labels, wantOn)) {
            TileResult.DONE -> Response(
                if (wantOn) loc.t("$shown switched on.", "$shown روشن شد.") else loc.t("$shown switched off.", "$shown خاموش شد.")
            )
            TileResult.ALREADY -> Response(
                if (wantOn) loc.t("$shown is already on.", "$shown از قبل روشن است.") else loc.t("$shown is already off.", "$shown از قبل خاموش است.")
            )
            TileResult.NOT_FOUND -> Response(
                loc.t(
                    "I couldn't find $shown in quick settings. Unlock the phone and try again.",
                    "$shown را در تنظیمات سریع پیدا نکردم. قفل گوشی را باز کنید و دوباره امتحان کنید."
                )
            )
        }
    }

    // ---------- battery, coin, dice, calculator ----------

    private fun utilities(words: List<String>, p: String, loc: Loc): Response? {
        fun any(vararg k: String) = k.any { p.contains(" $it ") }
        if (any("battery level", "battery percentage", "how much battery", "battery left", "battery status") ||
            (any("باتری", "شارژ") && any("چنده", "چقدر", "چند"))
        ) {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val charging = bm.isCharging
            return Response(
                loc.t(
                    "Battery is at $pct percent" + (if (charging) " and charging." else "."),
                    "شارژ باتری $pct درصد است" + (if (charging) " و در حال شارژ." else ".")
                )
            )
        }
        if (any("flip a coin", "toss a coin", "flip coin", "سکه")) {
            val heads = kotlin.random.Random.nextBoolean()
            return Response(if (heads) loc.t("Heads.", "رو.") else loc.t("Tails.", "پشت."))
        }
        if (any("roll a dice", "roll the dice", "roll a die", "roll dice", "تاس")) {
            return Response(loc.t("You rolled a ${kotlin.random.Random.nextInt(1, 7)}.", "تاس ${kotlin.random.Random.nextInt(1, 7)} آمد."))
        }
        val nums = Numbers.find(words)
        if (nums.size >= 2) {
            val a = nums[0].value.toDouble()
            val b = nums[1].value.toDouble()
            val r: Double? = when {
                any("plus", "به علاوه", "بعلاوه", "جمع") -> a + b
                any("minus", "منهای", "تفریق") -> a - b
                any("times", "multiplied by", "ضرب", "ضربدر") -> a * b
                any("divided by", "تقسیم") -> if (b == 0.0) null else a / b
                else -> return null
            }
            if (r == null) return Response(loc.t("I cannot divide by zero.", "تقسیم بر صفر ممکن نیست."))
            val shown = if (r == Math.floor(r)) r.toLong().toString() else "%.2f".format(r)
            return Response(loc.t("The answer is $shown.", "جواب $shown است."))
        }
        return null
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
        val chosen = appFor("camera").takeIf { it.isNotBlank() }?.let { ctx.packageManager.getLaunchIntentForPackage(it) }
        val intent = chosen ?: Intent(if (video) MediaStore.INTENT_ACTION_VIDEO_CAMERA else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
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

    private fun noteText(tokens: List<String>, t: String, loc: Loc): Response? {
        if (tokens.contains("یادداشت")) {
            val drop = setOf(
                "یادداشت", "کن", "کنید", "بنویس", "بنویسید", "بنویسم", "بگیر", "ثبت", "بذار", "بزار",
                "لطفا", "این", "رو", "را", "یه", "یک", "برام", "برایم", "من", "که"
            )
            val text = tokens.filter { it !in drop }.joinToString(" ")
            return if (text.isBlank()) askNote(loc) else saveNote(text, loc)
        }
        val triggers = listOf(
            "take a note", "take note", "make a note", "make note", "add a note", "write a note",
            "write note", "write down", "note down", "note that", "note"
        )
        for (trig in triggers) {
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
        val title = loc.t("Reminder", "یادآوری")
        if (timePart.startsWith("in ")) {
            val sec = TimeParser.parseDurationSeconds(timePart)
                ?: return Response(loc.t("I didn't get when.", "زمان را متوجه نشدم."))
            val direct = ActivityLauncher.launch(ctx, sys.timerIntent(sec, label), title)
            return Response(
                if (direct) loc.t("Reminder set: $label.", "یادآوری ثبت شد: $label.")
                else loc.t("Tap the notification to set the reminder.", "برای ثبت یادآوری روی اعلان بزنید.")
            )
        }
        val hm = TimeParser.parseClock(timePart) ?: return Response(loc.t("I didn't get the time.", "ساعت را متوجه نشدم."))
        val direct = ActivityLauncher.launch(ctx, sys.alarmIntent(hm.hour, hm.minute, label), title)
        val clock = "%d:%02d".format(hm.hour, hm.minute)
        return Response(
            if (direct) loc.t("Reminder set for $clock: $label.", "یادآوری برای $clock ثبت شد: $label.")
            else loc.t("Tap the notification to set the reminder.", "برای ثبت یادآوری روی اعلان بزنید.")
        )
    }

    // ---------- maps ----------

    private val locationWords = setOf("لوکیشن", "لوکیشنم", "لوکیشنمو", "لوکیشنو")

    private val navVerbs = setOf("navigate", "navigation", "directions", "direction", "route", "drive")
    private val toWords = setOf("to", "too", "two")
    private val hereWords = listOf(
        "my location", "my current location", "current location", "my position", "here", "where i am", "my place",
        "موقعیت من", "لوکیشن من", "موقعیت فعلی", "اینجا", "جای من", "مکان من"
    )

    private fun isHere(origin: String): Boolean {
        val o = " ${origin.trim()} "
        return origin.isBlank() || hereWords.any { o.contains(" $it ") }
    }

    private fun navigation(tokens: List<String>, t: String, loc: Loc): Response? {
        if (t == "my location" || t == "show my location" || t == "where am i" || t == "لوکیشن من" || t == "موقعیت من") {
            val maps = ctx.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))
            val direct = ActivityLauncher.launch(ctx, maps, loc.t("Maps", "نقشه"))
            return Response(if (direct) loc.t("Opening the map. Your location is the blue dot.", "نقشه را باز می‌کنم. موقعیت شما نقطه آبی است.") else loc.t("Tap the notification to open the map.", "برای باز کردن نقشه روی اعلان بزنید."))
        }
        // Also the spoken forms "لوکیشنمو", "لوکیشنم".
        val faNav = tokens.contains("مسیریابی") || tokens.contains("مسیر") ||
            (tokens.any { it in locationWords } && (tokens.contains("از") || tokens.contains("تا")))
        val enNav = tokens[0] in navVerbs || t.startsWith("take me to") || t.startsWith("guide me") || t.startsWith("get me to")
        if (!faNav && !enNav) return null

        var origin = ""
        var dest = ""
        if (faNav && !enNav) {
            val az = tokens.indexOf("از")
            val stop = locationWords + setOf("مسیریابی", "مسیر", "بزن", "بزنش", "بزنید", "کن", "لطفا", "برو", "را", "رو", "یاب", "بده", "منو")
            if (az >= 0) {
                val after = tokens.drop(az + 1)
                val k = after.indexOfFirst { it == "تا" || it == "به" }
                if (k >= 0) {
                    origin = after.take(k).filter { it !in stop }.joinToString(" ")
                    dest = after.drop(k + 1).filter { it !in stop }.joinToString(" ")
                } else {
                    dest = after.filter { it !in stop }.joinToString(" ")
                }
            } else {
                dest = tokens.filter { it !in stop && it != "به" && it != "تا" }.joinToString(" ")
            }
        } else {
            val skipStart = if (tokens[0] in navVerbs) 1 else 2
            val rest = tokens.drop(skipStart)
            val fromAt = rest.indexOf("from")
            if (fromAt >= 0) {
                val after = rest.drop(fromAt + 1)
                val k = after.indexOfFirst { it in toWords }
                if (k >= 0) {
                    origin = after.take(k).joinToString(" ")
                    dest = after.drop(k + 1).joinToString(" ")
                } else {
                    // "navigate to B from A"
                    origin = after.joinToString(" ")
                    dest = rest.take(fromAt).dropWhile { it in toWords || it == "me" || it == "the" }.joinToString(" ")
                }
            } else {
                dest = rest.dropWhile { it in toWords || it == "me" || it == "the" || it == "way" }.joinToString(" ")
            }
        }
        origin = origin.trim()
        dest = dest.trim()
        if (dest.isEmpty()) {
            return Response(loc.t("Where to?", "به کجا؟"), Pending { ans -> openRoute(origin, ans.trim(), loc) })
        }
        return openRoute(origin, dest, loc)
    }

    private fun openRoute(origin: String, dest: String, loc: Loc): Response {
        if (dest.isBlank()) return Response(loc.t("I didn't catch the place.", "مکان را متوجه نشدم."))
        val here = isHere(origin)
        var url = "https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(dest) + "&travelmode=driving"
        url += if (here) "&dir_action=navigate" else "&origin=" + Uri.encode(origin)
        val mapsPkg = appFor("maps").ifBlank { "com.google.android.apps.maps" }
        val intent = if (mapsPkg == "com.google.android.apps.maps") {
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(mapsPkg)
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(dest))).setPackage(mapsPkg)
        }
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val direct = ActivityLauncher.launch(ctx, intent, loc.t("Maps", "نقشه"), fallback)
        val from = if (here) loc.t("your location", "موقعیت شما") else origin
        return Response(
            if (direct) loc.t("Route from $from to $dest.", "مسیر از $from به $dest.")
            else loc.t("Tap the notification to open the route.", "برای باز کردن مسیر روی اعلان بزنید.")
        )
    }

    // ---------- music ----------

    private val musicWords = setOf("music", "song", "songs", "track", "tracks", "موزیک", "آهنگ", "موسیقی")
    private val playFiller = setOf("some", "the", "a", "my", "something", "anything", "please", "کن", "کنید", "را", "رو", "لطفا", "پخش")

    private fun isMusicToken(w: String) = w in musicWords || (w.length >= 4 && Text.similarity(w, "music") >= 0.7)

    private fun music(words: List<String>, t: String, loc: Loc): Response? {
        val p = " $t "
        fun any(vararg k: String) = k.any { p.contains(" $it ") }
        val musicWord = words.any { isMusicToken(it) }
        val short = words.size <= 2

        // "play shape of you": search and play that track
        val wantsPlay = words[0] == "play" || words.contains("پخش")
        if (wantsPlay) {
            val rest = words.filter { it != "play" && it !in playFiller && !isMusicToken(it) }.joinToString(" ")
            if (rest.isNotBlank()) return playQuery(rest, loc)
        }
        return when {
            any("pause", "مکث", "متوقف") && (musicWord || short) -> key(KeyEvent.KEYCODE_MEDIA_PAUSE, loc)
            any("next", "skip", "بعدی") && (musicWord || short) -> key(KeyEvent.KEYCODE_MEDIA_NEXT, loc)
            any("previous", "قبلی") && (musicWord || short) -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS, loc)
            any("back", "last") && musicWord -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS, loc)
            any("stop", "توقف") && musicWord -> key(KeyEvent.KEYCODE_MEDIA_STOP, loc)
            any("play", "resume", "continue", "start", "پخش") && (musicWord || short) -> playAny(loc)
            else -> null
        }
    }

    private fun key(code: Int, loc: Loc): Response {
        sys.mediaKey(code)
        return Response(loc.t("Okay.", "باشه."))
    }

    /** Resume the active player; if nothing starts, open the default music app. */
    private fun playAny(loc: Loc): Response {
        sys.mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        try { Thread.sleep(1200) } catch (e: InterruptedException) { throw e }
        if (sys.isMusicActive()) return Response(loc.t("Playing.", "پخش شد."))
        val chosenMusic = appFor("music").takeIf { it.isNotBlank() }?.let { ctx.packageManager.getLaunchIntentForPackage(it) }
        val music = chosenMusic ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
        val direct = ActivityLauncher.launch(ctx, music, loc.t("Music", "موزیک"), Intent(MediaStore.INTENT_ACTION_MUSIC_PLAYER))
        return Response(
            if (direct) loc.t("Nothing was playing, so I opened the music app.", "چیزی پخش نمی‌شد، برنامه موزیک را باز کردم.")
            else loc.t("Tap the notification to open the music app.", "برای باز کردن برنامه موزیک روی اعلان بزنید.")
        )
    }

    private fun playQuery(q: String, loc: Loc): Response {
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(SearchManager.QUERY, q)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .apply { appFor("music").takeIf { it.isNotBlank() }?.let { setPackage(it) } }
        val fallback = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
        val direct = ActivityLauncher.launch(ctx, intent, loc.t("Music", "موزیک"), fallback)
        return Response(
            if (direct) loc.t("Playing $q.", "پخش $q.")
            else loc.t("Tap the notification to play $q.", "برای پخش $q روی اعلان بزنید.")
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
        val saved = savedContacts().distinctBy { it.third }.take(4)
        if (saved.isNotEmpty() && contacts.hasPermission() && contacts.match(name).isEmpty()) {
            val names = saved.map { it.second }
            val list = names.withIndex().joinToString(". ") { (i, x) -> "${i + 1}, $x" }
            return Response(
                loc.t("I heard $name, but found no contact. Who should I message? $list.", "شنیدم $name ولی مخاطبی پیدا نشد. برای کدام پیام بفرستم؟ $list."),
                Pending { ans ->
                    val idx = Choice.pick(ans, names)
                    if (idx == null) Response(loc.t("Okay, cancelled.", "باشه، لغو شد."))
                    else compose(PhoneEntry(0, saved[idx].second, saved[idx].third, ""), body, loc)
                }
            )
        }
        return calls.start(name, loc) { entry, l -> compose(entry, body, l) }
    }

    private fun compose(e: PhoneEntry, body: String, loc: Loc): Response {
        if (body.isBlank()) {
            return Response(loc.t("What should the message say?", "پیام چه بگوید؟"), Pending { ans -> if (needsConfirm()) confirmSms(e, ans, loc) else sendSms(e, ans, loc) })
        }
        return if (needsConfirm()) confirmSms(e, body, loc) else sendSms(e, body, loc)
    }

    private fun confirmSms(e: PhoneEntry, body: String, loc: Loc): Response =
        Response(
            loc.t("Send to ${e.name}: $body. Say yes to send.", "ارسال به ${e.name}: $body. برای ارسال بگویید بله."),
            Pending { ans ->
                if (Choice.isYes(ans)) sendSms(e, body, loc) else Response(loc.t("Okay, not sent.", "باشه، ارسال نشد."))
            }
        )

    /** Opens the chosen messaging app with the contact and text filled in, then presses Send when it can. */
    private fun sendSms(e: PhoneEntry, body: String, loc: Loc): Response {
        val pkg = appFor("messages")
        val whatsapp = pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b"
        val plain = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(e.number))).putExtra("sms_body", body)
        val intent: Intent
        var fallback: Intent? = null
        if (whatsapp) {
            val digits = e.number.filter { it.isDigit() }
            intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits?text=" + Uri.encode(body))).setPackage(pkg)
        } else if (pkg.isNotBlank()) {
            intent = Intent(plain).setPackage(pkg)
            fallback = plain
        } else {
            intent = plain
        }
        val direct = ActivityLauncher.launch(ctx, intent, loc.t("Messages", "پیام‌ها"), fallback)
        if (!direct) {
            return Response(loc.t("Tap the notification to open Messages for ${e.name}.", "برای باز کردن پیام‌ها برای ${e.name} روی اعلان بزنید."))
        }
        val svc = KavirAccessibilityService.instance
        val labels = listOf("Send", "Send SMS", "Send message", "Send MMS", "ارسال", "ارسال پیامک")
        if (svc != null && svc.clickExact(labels, 6000)) {
            return Response(loc.t("Message sent to ${e.name}.", "پیام برای ${e.name} ارسال شد."))
        }
        return Response(
            loc.t(
                "The messaging app is open with your text for ${e.name}. Press send.",
                "برنامه پیام با متن شما برای ${e.name} باز است. ارسال را بزنید."
            )
        )
    }
}
