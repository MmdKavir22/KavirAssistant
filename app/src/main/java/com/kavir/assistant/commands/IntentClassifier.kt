package com.kavir.assistant.commands

import com.kavir.assistant.Text
import kotlin.math.sqrt

/**
 * Free-wording understanding without any model download: it compares what you said with many example
 * phrasings (English and Persian) using character similarity, and rewrites the closest one into a
 * command the router already knows. It is a fallback: it only runs when no exact rule matched.
 */
object IntentClassifier {
    class Result(val command: String, val score: Double)

    private class Static(val example: String, val command: String)
    private class Frame(val text: String, val template: String, val slotAtEnd: Boolean)

    private val statics = ArrayList<Static>()
    private val frames = ArrayList<Frame>()

    private fun s(command: String, vararg examples: String) {
        for (e in examples) statics.add(Static(Text.normalize(e), command))
    }

    /** [trailing] true: the frame comes first and the slot follows ("call ali"). False: slot first ("ali zang bezan"). */
    private fun f(template: String, trailing: Boolean, vararg texts: String) {
        for (t in texts) frames.add(Frame(Text.normalize(t), template, trailing))
    }

    init {
        // ---------- English whole-sentence intents ----------
        s("what time is it", "tell me the time", "got the time", "current time", "time please", "how late is it", "do you know what time it is")
        s("what is the date", "today s date", "what day is today", "which day is it", "what is today s date")
        s("how much battery", "battery level", "how much battery do i have", "is my phone charged", "how charged am i", "battery percentage")
        s("turn on flashlight", "flashlight on", "torch on", "turn on my flashlight", "light up", "i need some light", "it is dark")
        s("turn off flashlight", "flashlight off", "torch off", "turn off my flashlight", "lights out")
        s("volume up", "make it louder", "i cannot hear", "speak up", "more volume", "turn it up", "louder please")
        s("volume down", "too loud", "make it quieter", "less volume", "turn it down", "quieter please")
        s("play music", "play some music", "put on a song", "i want to listen to music", "music please", "start the music")
        s("pause music", "stop the song", "pause the song", "be quiet music", "stop playing")
        s("next song", "next one", "skip this", "change the song", "skip this song")
        s("previous song", "go back a song", "play the last song", "previous track")
        s("turn on wifi", "wifi on", "connect to wifi", "enable wi fi", "switch on the wifi")
        s("turn off wifi", "wifi off", "disconnect wifi", "disable wi fi", "switch off the wifi")
        s("turn on bluetooth", "bluetooth on", "enable bluetooth", "switch on bluetooth")
        s("turn off bluetooth", "bluetooth off", "disable bluetooth", "switch off bluetooth")
        s("turn on mobile data", "mobile data on", "data on", "internet on", "enable the internet")
        s("turn off mobile data", "mobile data off", "data off", "internet off", "disable the internet")
        s("turn on airplane mode", "flight mode on", "airplane mode on")
        s("turn off airplane mode", "flight mode off", "airplane mode off")
        s("silent mode", "mute my phone", "be quiet", "no sound", "silence the phone")
        s("vibrate mode", "vibration mode", "set to vibrate", "just vibrate")
        s("normal mode", "sound on", "ring again", "turn the ringer on")
        s("take a screenshot", "capture the screen", "screen capture", "save the screen", "screenshot please")
        s("take a photo", "i want to take a picture", "open the camera", "take a picture", "photo please")
        s("read my messages", "any new messages", "do i have messages", "check my messages", "what did they text me", "read my chats")
        s("read my notes", "what did i write", "show my notes", "read my notes please")
        s("hello", "good morning", "good evening", "good afternoon", "what s up")
        s("thank you", "thanks a lot", "thank you so much", "i appreciate it", "cheers")
        s("goodbye", "see you", "talk later", "bye bye", "see you later")
        s("what can you do", "what can i ask you", "help me", "what are your commands", "show me what you can do")
        s("how are you", "how is it going", "how do you do", "are you okay")
        s("go to sleep", "that is all", "nothing else", "you can rest", "that will be all")
        s("flip a coin", "toss a coin", "heads or tails")
        s("roll a dice", "roll the dice", "throw a dice")

        // ---------- Persian whole-sentence intents ----------
        s("ساعت چنده", "ساعت رو بگو", "الان چه ساعتیه", "وقت رو بگو", "ساعت چند شده")
        s("تاریخ امروز", "امروز چندمه", "امروز چه روزیه", "تاریخ رو بگو")
        s("باتری چنده", "شارژم چقدره", "باتری چقدر مونده", "گوشی چقدر شارژ داره", "شارژ گوشی")
        s("چراغ قوه روشن کن", "چراغ قوه رو روشن کن", "نور بزن", "تاریکه", "چراغ قوه بزن")
        s("چراغ قوه خاموش کن", "چراغ قوه رو خاموش کن", "نور رو خاموش کن")
        s("صدا را زیاد کن", "صدا رو زیاد کن", "بلندتر", "صدا کمه", "صدا رو بالا ببر")
        s("صدا را کم کن", "صدا رو کم کن", "آروم تر", "صدا زیاده", "صدا رو پایین بیار")
        s("آهنگ پخش کن", "یه آهنگ پخش کن", "موزیک بذار", "آهنگ بزن", "موسیقی پخش کن")
        s("آهنگ مکث کن", "آهنگ رو نگه دار", "آهنگ رو متوقف کن")
        s("آهنگ بعدی", "بعدی", "آهنگ رو عوض کن")
        s("آهنگ قبلی", "قبلی", "برگرد به آهنگ قبل")
        s("وای فای روشن کن", "وای فای رو روشن کن", "وای فای بزن", "وصل کن به وای فای")
        s("وای فای خاموش کن", "وای فای رو خاموش کن", "وای فای رو قطع کن", "قطع کن وای فای")
        s("بلوتوث روشن کن", "بلوتوث رو روشن کن", "بلوتوث بزن")
        s("بلوتوث خاموش کن", "بلوتوث رو خاموش کن", "بلوتوث رو قطع کن")
        s("اینترنت روشن کن", "اینترنت رو روشن کن", "نت رو وصل کن", "نت بزن", "دیتا رو روشن کن")
        s("اینترنت خاموش کن", "اینترنت رو خاموش کن", "نت رو قطع کن", "دیتا رو خاموش کن")
        s("حالت بی صدا", "گوشی رو بی صدا کن", "سکوت", "ساکتش کن")
        s("حالت لرزش", "ویبره بزن", "فقط لرزش")
        s("حالت عادی", "صدا رو برگردون", "زنگ دار کن")
        s("اسکرین شات بگیر", "از صفحه عکس بگیر", "اسکرین بگیر")
        s("عکس بگیر", "دوربین رو باز کن", "میخوام عکس بگیرم")
        s("پیام ها را بخوان", "پیام جدید دارم", "پیامام چیه", "چت ها رو بخون", "کسی پیام داده")
        s("سلام", "صبح بخیر", "درود", "های", "وقت بخیر")
        s("ممنون", "مرسی از تو", "دمت گرم", "سپاس", "خیلی ممنون")
        s("خداحافظ", "بدرود", "فعلا", "تا بعد")
        s("چه کاری می توانی انجام بدهی", "چیکار میتونی بکنی", "دستورات چیه", "کمکم کن")
        s("حالت چطوره", "چطوری", "احوالت")
        s("بخواب", "بسه", "دیگه کاری نیست", "برو استراحت کن")

        // ---------- English frames: a verb phrase followed by what it applies to ----------
        f("call {x}", true, "call", "ring", "phone", "dial", "give a call to", "make a call to", "get on the phone with", "i want to call", "contact", "cool", "coal")
        f("send message to {x}", true, "text", "message", "send a message to", "send a text to", "write to", "drop a message to", "sms")
        f("open {x}", true, "open", "launch", "start", "run", "go into", "bring up", "pull up")
        f("navigate to {x}", true, "navigate to", "directions to", "route to", "take me to", "how do i get to", "drive to", "guide me to", "where is")
        f("set an alarm for {x}", true, "set an alarm for", "alarm at", "wake me up at", "wake me at", "alarm for", "set alarm")
        f("set a timer for {x}", true, "set a timer for", "timer for", "countdown", "count down", "time me for")
        f("remind me to {x}", true, "remind me to", "reminder to", "do not let me forget to", "remember to")
        f("take a note {x}", true, "note", "take a note", "write down", "note that", "remember that", "make a note")
        f("play {x}", true, "play", "put on", "listen to", "i want to hear")

        // ---------- Persian frames ----------
        f("با {x} تماس بگیر", false, "زنگ بزن", "تماس بگیر", "تلفن کن", "زنگ بزن به", "تماس بگیر با")
        f("{x} را باز کن", false, "رو باز کن", "را باز کن", "باز کن", "اجرا کن", "بیار بالا")
        f("مسیریابی به {x}", true, "مسیریابی", "مسیر", "ببر منو به", "برو به", "آدرس")
        f("آلارم {x}", true, "آلارم", "زنگ بذار برای", "بیدارم کن", "ساعت بیدارباش")
        f("تایمر {x}", true, "تایمر", "شمارنده", "زمان سنج")
        f("یادداشت کن {x}", true, "یادداشت کن", "یادداشت", "بنویس")
    }

    private fun grams(s: String): Map<String, Int> {
        val p = "  $s  "
        val m = HashMap<String, Int>()
        for (i in 0..p.length - 3) m.merge(p.substring(i, i + 3), 1) { a, b -> a + b }
        return m
    }

    private fun cosine(a: String, b: String): Double {
        val x = grams(a)
        val y = grams(b)
        var dot = 0.0
        for ((k, v) in x) dot += v * (y[k] ?: 0)
        val nx = sqrt(x.values.sumOf { it * it }.toDouble())
        val ny = sqrt(y.values.sumOf { it * it }.toDouble())
        return if (nx == 0.0 || ny == 0.0) 0.0 else dot / (nx * ny)
    }

    private fun similarity(a: String, b: String): Double = maxOf(Text.similarity(a, b), cosine(a, b))

    /** Closest known command for [t], or null when nothing is close enough. */
    fun classify(t: String): Result? {
        val tokens = t.split(" ").filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null

        var best: Result? = null
        // Whole sentence against the example sentences.
        for (st in statics) {
            val score = similarity(t, st.example)
            if (score >= 0.78 && (best == null || score > best.score)) best = Result(st.command, score)
        }
        // A verb phrase plus a slot ("ring ali", "ali zang bezan").
        for (fr in frames) {
            for (k in 1..minOf(4, tokens.size - 1)) {
                val head = if (fr.slotAtEnd) tokens.take(k) else tokens.takeLast(k)
                val rest = if (fr.slotAtEnd) tokens.drop(k) else tokens.dropLast(k)
                val score = similarity(head.joinToString(" "), fr.text)
                if (score >= 0.82 && rest.isNotEmpty() && (best == null || score > best.score)) {
                    best = Result(fr.template.replace("{x}", rest.joinToString(" ")), score)
                }
            }
        }
        return best
    }
}
