package com.kavir.assistant.commands

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.kavir.assistant.Loc
import com.kavir.assistant.Prefs
import com.kavir.assistant.Text
import com.kavir.assistant.WakeWord
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Turns recognised text into an action plus a spoken response. Works for English and Persian. */
class CommandRouter(private val ctx: Context, private val prefs: Prefs) {
    private val contacts = ContactResolver(ctx)
    private val calls = CallHandler(ctx, contacts)
    // The offline recogniser often mishears "call"; accept the usual look-alikes.
    private val callVerbs = setOf("call", "calls", "called", "calling", "cool", "coal", "cole", "cull", "col", "gall", "phone", "dial", "ring")
    private val apps = AppResolver(ctx)
    private val sys = SystemActions(ctx)
    private val extras = ExtraCommands(ctx, sys, contacts, calls, { shortcutFor(it) }, { prefs.shortcuts() }, { prefs.roleApp(it) }, { prefs.smsConfirm }, {
        QuickSwitches.all(prefs).map { sw ->
            val (on, off) = prefs.switchRule(sw.key)
            Triple(sw, WakeWord.variants(on), WakeWord.variants(off))
        }.filter { it.second.isNotEmpty() || it.third.isNotEmpty() }
    })

    private val fillers = setOf(
        "hey", "hello", "hi", "ok", "okay", "please", "kavir", "can", "could", "would", "you",
        "سلام", "هی", "لطفا", "کویر"
    )
    private val faCallWords = setOf("تماس", "بگیر", "بگیرید", "با", "زنگ", "بزن", "بزنید", "به", "لطفا", "تلفن", "کن")
    private val faOpenWords = setOf("باز", "کن", "کنید", "را", "رو", "برنامه", "اپلیکیشن", "اپ", "لطفا", "اجرا")

    private val timeRegex = Regex("what time|time is it|the time|current time|time now|ساعت چند|ساعت چنده|چه ساعتی")
    private val dateRegex = Regex("the date|what date|what day|today s date|date today|today|تاریخ|امروز چندم|چندمه")

    private var lastSpeech = ""
    private val repeatPhrases = setOf(
        "repeat", "repeat that", "say that again", "say again", "what did you say", "تکرار کن", "دوباره بگو", "چی گفتی"
    )

    /** Lets "repeat that" repeat an answer that did not come from this router. */
    fun remember(speech: String) {
        lastSpeech = speech
    }

    fun handle(raw: String, pending: Pending?): Response {
        val n = Text.normalize(raw)
        if (pending == null && n in repeatPhrases) {
            return Response(lastSpeech.ifEmpty { Loc(prefs.speakLang()).t("There is nothing to repeat.", "چیزی برای تکرار نیست.") })
        }
        val r = route(raw, pending)
        if (r.speech.isNotBlank()) lastSpeech = r.speech
        return r
    }

    private fun route(raw: String, pending: Pending?): Response {
        val loc = Loc(prefs.speakLang())
        var t = Text.normalize(raw)
        if (pending != null) {
            return if (Choice.isCancel(t)) Response(loc.t("Okay, cancelled.", "باشه، لغو شد.")) else pending.handler(t)
        }
        t = applyAliases(t)
        t = stripFillers(t)
        if (t.isBlank()) {
            return Response(loc.t("Yes?", "بله؟"), Pending { ans -> handle(ans, null) })
        }
        t = IntentNormalizer.normalize(t)
        prefs.learnedCommand(t)?.let { t = it } // phrasing you confirmed before
        val p = " $t "
        val sleepList = WakeWord.variants(prefs.sleepPhrasesFor(prefs.language))
        if (sleepList.any { p.contains(" $it ") }) {
            return Response(loc.t("Going to sleep. Say Hey Kavir when you need me.", "می‌خوابم. هر وقت لازم داشتید بگویید هی کویر."))
        }
        fun any(vararg k: String) = k.any { p.contains(" $it ") }
        messageControls(t, loc)?.let { return it }
        if (RideRequest.mentionsRide(t) && !any("پیام", "پیامک", "یادداشت", "یادآوری", "message", "note", "remind")) return ride(t, loc)
        (RideRequest.impliedDestination(t) ?: RideRequest.takeMe(t))?.let { dest ->
            return Response(loc.t("Shall I open Snapp for $dest?", "برای $dest اسنپ رو باز کنم؟"), Pending { ans ->
                if (Choice.isYes(ans)) openSnapp(RideRequest.Ride(dest, ""), loc) else Response(loc.t("Okay, cancelled.", "باشه، لغو شد."))
            })
        }
        extras.handle(t, loc)?.let { return it }

        // ---- system ----
        if (any("flashlight", "torch", "flash light", "چراغ قوه")) {
            val on = !any("off", "خاموش")
            return if (sys.torch(on)) {
                Response(if (on) loc.t("Flashlight on.", "چراغ قوه روشن شد.") else loc.t("Flashlight off.", "چراغ قوه خاموش شد."))
            } else {
                Response(loc.t("I couldn't access the flashlight.", "به چراغ قوه دسترسی پیدا نکردم."))
            }
        }
        if (any("timer", "تایمر")) return setTimer(t, loc)
        if (any("alarm", "آلارم", "زنگ ساعت")) return setAlarm(t, loc, 0)

        // ---- calls ----
        val words = t.split(" ")
        if (words[0] in callVerbs) return callName(words.drop(1).joinToString(" "), loc)
        if (any("تماس", "زنگ")) {
            return callName(t.split(" ").filter { it !in faCallWords }.joinToString(" "), loc)
        }

        // ---- settings pages (Android does not allow apps to toggle these directly) ----
        if (any("bluetooth", "بلوتوث")) {
            return openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), loc.t("Bluetooth settings", "تنظیمات بلوتوث"), loc)
        }
        if (any("wifi", "wi fi", "وای فای", "وایفای")) {
            return openSettings(Intent(Settings.ACTION_WIFI_SETTINGS), loc.t("Wi-Fi settings", "تنظیمات وای‌فای"), loc)
        }
        if (any("battery", "باتری")) {
            return openSettings(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), loc.t("Battery settings", "تنظیمات باتری"), loc)
        }

        // ---- volume ----
        if (any("volume", "louder", "quieter", "صدا")) {
            val up = any("up", "increase", "raise", "louder", "higher", "more", "بیشتر", "زیاد", "بالا")
            val down = any("down", "decrease", "lower", "quieter", "reduce", "less", "کمتر", "کم", "پایین")
            if (up || down) {
                sys.changeVolume(up && !down)
                return Response(if (up && !down) loc.t("Volume up.", "صدا بالا رفت.") else loc.t("Volume down.", "صدا پایین آمد."))
            }
        }

        // ---- time / date ----
        if (timeRegex.containsMatchIn(t)) {
            val s = DateFormat.getTimeInstance(DateFormat.SHORT, Locale.forLanguageTag(prefs.speakLang())).format(Date())
            return Response(loc.t("It's $s.", "ساعت $s است."))
        }
        if (dateRegex.containsMatchIn(t) && !any("weather", "news", "آب و هوا", "خبر")) {
            val s = DateFormat.getDateInstance(DateFormat.FULL, Locale.forLanguageTag(prefs.speakLang())).format(Date())
            return Response(loc.t("Today is $s.", "امروز $s است."))
        }

        // ---- open an app ----
        val openMatch = Regex("^(open|launch|start|run|go to)\\s+(.+)$").find(t)
        if (openMatch != null) return openApp(openMatch.groupValues[2], loc)
        if (any("باز", "بازکن", "اجرا")) {
            return openApp(t.split(" ").filter { it !in faOpenWords }.joinToString(" "), loc)
        }

        // ---- conversation ----
        if (any("goodbye", "bye", "see you", "خداحافظ")) return Response(loc.t("Goodbye!", "خداحافظ!"))
        if (any("go to sleep", "sleep", "بخواب", "بخوابید")) {
            return Response(loc.t("Going to sleep. Say Hey Kavir when you need me.", "می‌خوابم. هر وقت لازم داشتید بگویید هی کویر."))
        }
        if (any("what can you do", "help", "who are you", "what are you", "چه کاری", "کمک")) {
            return Response(
                loc.t(
                    "I can call your contacts, open apps, control the flashlight and volume, set alarms and timers, tell the time and date, and open Wi-Fi, Bluetooth and battery settings. I work offline.",
                    "می‌توانم با مخاطب‌ها تماس بگیرم، برنامه‌ها را باز کنم، چراغ قوه و صدا را کنترل کنم، آلارم و تایمر بگذارم، ساعت و تاریخ را بگویم و تنظیمات وای‌فای، بلوتوث و باتری را باز کنم. من آفلاین کار می‌کنم."
                )
            )
        }
        SmallTalk.reply(t, loc.isFa)?.let { return chat(it, loc) }
        if (any("weather", "news", "search", "google", "internet", "آب و هوا", "خبر", "جستجو")) {
            return Response(loc.t("I'm working offline, so I can't look that up.", "من آفلاین کار می‌کنم و نمی‌توانم این را جستجو کنم."), unmatched = true)
        }
        // Free wording: match the sentence to the closest known command, and ask when unsure.
        IntentClassifier.classify(t)?.let { r ->
            if (r.command != t) {
                val heard = t
                if (r.score >= 0.92) return route(r.command, null)
                return Response(
                    loc.t("Do you mean: ${r.command}? Say yes.", "منظورتان این است: ${r.command}؟ بگویید بله."),
                    Pending { ans ->
                        if (Choice.isYes(ans)) {
                            prefs.saveLearned(heard, r.command)
                            route(r.command, null)
                        } else {
                            Response(loc.t("Okay, cancelled.", "باشه، لغو شد."))
                        }
                    }
                )
            }
        }

        // No command matched: if it sounds like one of the saved contact shortcuts, offer to call it.
        if (words.size <= 3) {
            val sc = shortcutFor(t)
            if (sc != null) {
                return Response(loc.t("Call ${sc.second}?", "با ${sc.second} تماس بگیرم؟"), Pending { ans ->
                    if (Choice.isYes(ans)) calls.dial(PhoneEntry(0, sc.second, sc.third, ""), loc)
                    else Response(loc.t("Okay, cancelled.", "باشه، لغو شد."))
                })
            }
        }
        return Response(
            loc.t(
                "I heard $raw, but I didn't understand. Say what can you do to hear my commands.",
                "شنیدم: $raw. ولی متوجه نشدم. بپرسید چه کاری می‌توانی انجام بدهی."
            ),
            unmatched = true
        )
    }

    // ---------- chat ----------

    private fun chat(reply: SmallTalk.Reply, loc: Loc): Response {
        val next = reply.followUp ?: return Response(reply.text)
        return Response(reply.text, Pending { ans ->
            val answer = next(ans)
            if (answer != null) chat(answer, loc) else route(ans, null) // a command instead of an answer
        })
    }

    // ---------- message announcements ----------

    private fun messageControls(t: String, loc: Loc): Response? {
        val p = " $t "
        if (!(p.contains(" پیام ") || p.contains(" پیام ها ") || p.contains(" messages ") || p.contains(" announcements "))) return null
        fun any(vararg k: String) = k.any { p.contains(" $it ") }
        if (any("اعلام نکن", "نگو", "خبر نده", "mute", "stop announcing")) {
            prefs.announceSnoozeUntil = System.currentTimeMillis() + 3600_000L
            return Response(loc.t("Okay, no message announcements for one hour.", "باشه، تا یک ساعت پیام‌ها رو اعلام نمی‌کنم."))
        }
        if (any("اعلام کن", "خبر بده", "خبرم کن", "unmute", "resume announcing")) {
            prefs.announceSnoozeUntil = 0
            prefs.announceMessages = true
            return Response(loc.t("I'll announce new messages.", "باشه، پیام‌های جدید رو اعلام می‌کنم."))
        }
        return null
    }

    // ---------- Snapp ----------

    private fun ride(t: String, loc: Loc): Response {
        val parsed = RideRequest.parse(t)
        if (listOf("باز", "بازکن", "اجرا", "open", "launch").any { " $t ".contains(" $it ") }) {
            return openSnapp(RideRequest.Ride("", ""), loc)
        }
        if (parsed.destination.isNotEmpty()) return openSnapp(parsed, loc)
        return Response(loc.t("Where do you want to go?", "کجا می‌خوای بری؟"), Pending { ans ->
            val dest = RideRequest.impliedDestination(ans) ?: RideRequest.parse("اسنپ $ans").destination.ifEmpty { ans }
            openSnapp(parsed.copy(destination = dest), loc)
        })
    }

    /**
     * Snapp publishes no link for passing a trip to it, so this only opens the app and puts the
     * destination on the clipboard. It never taps anything inside Snapp.
     */
    private fun openSnapp(ride: RideRequest.Ride, loc: Loc): Response {
        val dest = ride.destination
        val origin = ride.origin
        val intent = listOf("cab.snapp.passenger", "cab.snapp.passenger.play").firstNotNullOfOrNull { apps.launchIntent(it) }
            ?: apps.find("اسنپ").firstOrNull()?.let { apps.launchIntent(it.pkg) }
            ?: return Response(loc.t("Snapp is not installed.", "برنامه اسنپ روی گوشی نصب نیست."))
        var copied = false
        if (dest.isNotEmpty()) {
            try {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("destination", dest))
                copied = true
            } catch (_: Exception) {
            }
        }
        if (!ActivityLauncher.launch(ctx, intent, "Snapp")) {
            return Response(loc.t("Tap the notification to open Snapp.", "برای باز کردن اسنپ روی اعلان بزن."))
        }
        var say = loc.t("Opening Snapp.", "اسنپ رو باز می‌کنم.")
        if (copied) say += loc.t(" I copied $dest: paste it in the destination field.", " «$dest» رو کپی کردم؛ تو قسمت مقصد جای‌گذاریش کن.")
        if (origin.isNotEmpty()) say += loc.t(" Set the pickup to $origin yourself.", " مبدأ رو هم خودت روی $origin بذار.")
        when (ride.service) {
            "car" -> say += loc.t(" Choose the car service.", " سرویس ماشین رو انتخاب کن.")
            "bike" -> say += loc.t(" Choose the bike service.", " سرویس موتور رو انتخاب کن.")
            "box" -> say += loc.t(" Choose the box service.", " سرویس باکس رو انتخاب کن.")
        }
        if (dest.isNotEmpty()) say += loc.t(" Check the trip and confirm it yourself.", " قیمت رو ببین و خودت تأیید کن.")
        return Response(say)
    }

    // ---------- helpers ----------

    private fun applyAliases(text: String): String {
        var t = text
        for (line in prefs.aliases.lines()) {
            val parts = line.split("=>", "=", limit = 2)
            if (parts.size < 2) continue
            val key = Text.normalize(parts[0])
            val value = Text.normalize(parts[1])
            if (key.isEmpty() || value.isEmpty()) continue
            if (" $t ".contains(" $key ")) {
                t = " $t ".replace(" $key ", " $value ").trim()
            }
        }
        return t
    }

    /** Removes leading greetings / wake words / politeness, but keeps a lone "hello". */
    private fun stripFillers(text: String): String {
        val wake = WakeWord.variants(prefs.wakeWordsFor(prefs.language)).toSet()
        val tokens = text.split(" ").toMutableList()
        while (tokens.size > 1 && (tokens.first() in fillers || tokens.first() in wake)) tokens.removeAt(0)
        if (tokens.size == 1 && tokens[0] in wake) return ""
        return tokens.joinToString(" ")
    }

    /** Best saved shortcut for what was heard (spaces ignored, fuzzy). Null when unclear. */
    private fun shortcutFor(spoken: String): Triple<String, String, String>? {
        val s = Text.normalize(spoken).replace(" ", "")
        if (s.isEmpty()) return null
        val scored = prefs.shortcuts().map { sc ->
            val k = sc.first.replace(" ", "")
            val score = when {
                k == s -> 1.0
                s.length >= 3 && k.length >= 3 && (k.contains(s) || s.contains(k)) -> 0.9
                else -> Text.similarity(k, s)
            }
            sc to score
        }
        val best = scored.maxByOrNull { it.second } ?: return null
        if (best.second < 0.6) return null
        val rival = scored.filter { it.first.third != best.first.third }.maxOfOrNull { it.second } ?: 0.0
        return if (best.second - rival >= 0.05) best.first else null
    }

    private fun dialShortcut(sc: Triple<String, String, String>, loc: Loc): Response =
        calls.dial(PhoneEntry(0, sc.second, sc.third, ""), loc)

    private fun callName(name: String, loc: Loc): Response {
        val n = name.trim()
        if (n.isEmpty()) {
            return Response(loc.t("Who should I call?", "با چه کسی تماس بگیرم؟"), Pending { ans -> callName(ans, loc) })
        }
        shortcutFor(n)?.let { return dialShortcut(it, loc) }
        val saved = prefs.shortcuts().distinctBy { it.third }.take(4)
        if (saved.isNotEmpty() && contacts.hasPermission() && contacts.match(n).isEmpty()) {
            val names = saved.map { it.second }
            val list = names.withIndex().joinToString(". ") { (i, x) -> "${i + 1}, $x" }
            return Response(
                loc.t("I heard $n, but found no match. Who should I call? $list.", "شنیدم $n ولی مخاطبی پیدا نشد. با کدام تماس بگیرم؟ $list."),
                Pending { ans ->
                    val idx = Choice.pick(ans, names)
                    if (idx == null) Response(loc.t("Okay, cancelled.", "باشه، لغو شد.")) else dialShortcut(saved[idx], loc)
                }
            )
        }
        return calls.start(n, loc)
    }

    private fun openSettings(intent: Intent, label: String, loc: Loc): Response {
        val direct = ActivityLauncher.launch(ctx, intent, label, Intent(Settings.ACTION_SETTINGS))
        return Response(
            if (direct) loc.t("Opening $label. Android doesn't let me switch it directly.", "$label را باز می‌کنم. اندروید اجازه تغییر مستقیم نمی‌دهد.")
            else loc.t("Tap the notification to open $label.", "برای باز کردن $label روی اعلان بزنید.")
        )
    }

    /** Best saved app shortcut for the spoken name (spaces ignored, fuzzy). */
    private fun appShortcutFor(spoken: String): Triple<String, String, String>? {
        val s = Text.normalize(spoken).replace(" ", "")
        if (s.isEmpty()) return null
        val best = prefs.appShortcuts().map { sc -> sc to Text.similarity(sc.first.replace(" ", ""), s) }
            .maxByOrNull { it.second } ?: return null
        return if (best.second >= 0.7) best.first else null
    }

    private fun openApp(name: String, loc: Loc): Response {
        val n = name.trim()
        if (n.isEmpty()) {
            return Response(loc.t("Which app?", "کدام برنامه؟"), Pending { ans -> openApp(ans, loc) })
        }
        appShortcutFor(n)?.let { sc ->
            if (apps.launchIntent(sc.third) != null) return launchApp(AppInfo(sc.second, sc.third), loc)
        }
        if (Text.normalize(n) in apps.settingsNames) {
            val direct = ActivityLauncher.launch(ctx, Intent(Settings.ACTION_SETTINGS), loc.t("Settings", "تنظیمات"))
            return Response(if (direct) loc.t("Opening Settings.", "تنظیمات را باز می‌کنم.") else loc.t("Tap the notification to open Settings.", "برای باز کردن تنظیمات روی اعلان بزنید."))
        }
        val found = apps.find(n)
        if (found.isEmpty()) {
            return Response(loc.t("I couldn't find an app called $n.", "برنامه‌ای به نام $n پیدا نکردم."))
        }
        if (found.size > 1) {
            val labels = found.map { it.label }
            val list = labels.withIndex().joinToString(". ") { (i, l) -> "${i + 1}, $l" }
            return Response(loc.t("Which one? $list.", "کدام یک؟ $list."), Pending { ans ->
                val idx = Choice.pick(ans, labels)
                if (idx == null) Response(loc.t("Okay, cancelled.", "باشه، لغو شد.")) else launchApp(found[idx], loc)
            })
        }
        return launchApp(found[0], loc)
    }

    private fun launchApp(app: AppInfo, loc: Loc): Response {
        val intent = apps.launchIntent(app.pkg)
            ?: return Response(loc.t("I can't open ${app.label}.", "نمی‌توانم ${app.label} را باز کنم."))
        val direct = ActivityLauncher.launch(ctx, intent, app.label)
        return Response(
            if (direct) loc.t("Opening ${app.label}.", "${app.label} را باز می‌کنم.")
            else loc.t("Tap the notification to open ${app.label}.", "برای باز کردن ${app.label} روی اعلان بزنید.")
        )
    }

    private fun setTimer(t: String, loc: Loc): Response {
        val sec = TimeParser.parseTimerSeconds(t)
            ?: return Response(loc.t("For how long?", "برای چه مدت؟"), Pending { ans ->
                val s = TimeParser.parseTimerSeconds(ans)
                if (s == null) Response(loc.t("Sorry, I didn't get the duration.", "متأسفم، مدت را متوجه نشدم.")) else startTimer(s, loc)
            })
        return startTimer(sec, loc)
    }

    private fun startTimer(sec: Int, loc: Loc): Response {
        val direct = ActivityLauncher.launch(ctx, sys.timerIntent(sec), loc.t("Timer", "تایمر"))
        val m = sec / 60
        val s = sec % 60
        val dur = when {
            m > 0 && s > 0 -> loc.t("$m minutes $s seconds", "$m دقیقه و $s ثانیه")
            m > 0 -> loc.t("$m minutes", "$m دقیقه")
            else -> loc.t("$s seconds", "$s ثانیه")
        }
        return Response(
            if (direct) loc.t("Timer set for $dur.", "تایمر برای $dur تنظیم شد.")
            else loc.t("Tap the notification to start the $dur timer.", "برای شروع تایمر $dur روی اعلان بزنید.")
        )
    }

    private fun setAlarm(t: String, loc: Loc, attempt: Int): Response {
        val hm = TimeParser.parseClock(t)
        if (hm == null) {
            if (attempt > 0) return Response(loc.t("Sorry, I didn't get the time.", "متأسفم، ساعت را متوجه نشدم."))
            return Response(loc.t("What time should I set the alarm for?", "آلارم را برای چه ساعتی تنظیم کنم؟"), Pending { ans ->
                setAlarm(ans, loc, 1)
            })
        }
        val direct = ActivityLauncher.launch(ctx, sys.alarmIntent(hm.hour, hm.minute), loc.t("Alarm", "آلارم"))
        val clock = "%d:%02d".format(hm.hour, hm.minute)
        return Response(
            if (direct) loc.t("Alarm set for $clock.", "آلارم برای $clock تنظیم شد.")
            else loc.t("Tap the notification to set the alarm for $clock.", "برای تنظیم آلارم $clock روی اعلان بزنید.")
        )
    }
}
